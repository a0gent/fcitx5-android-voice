/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
// TODO(TEMP-MIGRATION): Remove after Albert completes on-device SD card migration
//
// One-off bridge that moves models already downloaded into the legacy private directory
// (`files/models/<dir>`) to the shared SD card store (`/sdcard/LocalAIModels/<dir>`), so a
// slow network does not force a multi-hundred-MB re-download after switching to
// local-model-kit. Everything lives in this file; removal checklist:
//   1. delete this file and TempSdCardModelMigrationTest.kt
//   2. grep -rn "TEMP-MIGRATION" app/ and delete the statement right below each marker plus
//      the TempSdCardModelMigration imports (FcitxApplication, VoiceInputSettingsFragment)
package org.fcitx.fcitx5.android.input.voice

import android.Manifest
import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.text.format.Formatter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.model.LocalModel
import app.localmodel.kit.model.LocalModelCatalog
import app.localmodel.kit.storage.ModelStoragePermission
import app.localmodel.kit.storage.StorageMode
import app.localmodel.kit.ui.HeaderAction
import app.localmodel.kit.ui.HeaderActionProvider
import app.localmodel.kit.ui.LocalModelSettingsActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * File-level core of the migration: plain [File]s and an injectable free-space probe so the
 * scan/copy/verify/cleanup logic runs in JVM unit tests.
 *
 * Per model: every complete legacy file is copied to `<name>.migrating` on the SD card while
 * hashing the source, fsynced, re-read and checked against the pinned catalog SHA-256, then
 * renamed into place. Interrupted downloads (`<name>.part`) are carried over so the kit
 * downloader resumes them. The legacy directory is deleted only after every file of that
 * model succeeded; any failure leaves the legacy copy untouched.
 */
internal class LegacyModelMigrator(
    private val legacyRoot: File,
    private val sharedRoot: File,
    private val models: List<LocalModel>,
    private val freeBytes: (File) -> Long = { dir -> StatFs(dir.path).availableBytes }
) {
    data class Candidate(val model: LocalModel, val legacyDir: File, val bytesToCopy: Long, val legacyBytes: Long)

    data class Result(val migrated: List<LocalModel>, val failures: Map<LocalModel, String>) {
        val success get() = failures.isEmpty()
    }

    fun interface Progress {
        fun report(model: LocalModel, copiedBytes: Long, totalBytes: Long)
    }

    /** Models with complete or partially downloaded files left in the legacy directory. */
    fun scan(): List<Candidate> {
        if (legacyRoot.canonicalPath == sharedRoot.canonicalPath) return emptyList()
        return models.mapNotNull { model ->
            val legacyDir = File(legacyRoot, model.directoryName)
            if (!legacyDir.isDirectory) return@mapNotNull null
            val legacyFiles = model.files.flatMap { listOf(File(legacyDir, it.name), File(legacyDir, it.name + PART)) }
                .filter { it.isFile }
            if (legacyFiles.isEmpty()) return@mapNotNull null
            Candidate(
                model = model,
                legacyDir = legacyDir,
                bytesToCopy = model.files.sumOf { copyBytes(legacyDir, File(sharedRoot, model.directoryName), it.name, it.bytes) },
                legacyBytes = legacyFiles.sumOf { it.length() }
            )
        }
    }

    fun migrate(progress: Progress = Progress { _, _, _ -> }): Result {
        val candidates = scan()
        if (candidates.isEmpty()) return Result(emptyList(), emptyMap())
        if (!sharedRoot.isDirectory && !sharedRoot.mkdirs()) {
            return Result(emptyList(), candidates.associate { it.model to "无法创建 ${sharedRoot.path}" })
        }
        val needed = candidates.sumOf { it.bytesToCopy }
        val available = freeBytes(sharedRoot)
        if (needed + SPACE_MARGIN_BYTES > available) {
            return Result(emptyList(), candidates.associate {
                it.model to "SD 卡空间不足：需要 ${needed / MIB} MiB，可用 ${available / MIB} MiB"
            })
        }
        val migrated = mutableListOf<LocalModel>()
        val failures = linkedMapOf<LocalModel, String>()
        for (candidate in candidates) {
            try {
                migrateModel(candidate, progress)
                migrated += candidate.model
            } catch (e: Exception) {
                failures[candidate.model] = e.message ?: e.javaClass.simpleName
            }
        }
        return Result(migrated, failures)
    }

    private fun migrateModel(candidate: Candidate, progress: Progress) {
        val model = candidate.model
        val targetDir = File(sharedRoot, model.directoryName)
        if (!targetDir.isDirectory && !targetDir.mkdirs()) throw IOException("无法创建 ${targetDir.path}")
        var copied = 0L
        for (file in model.files) {
            val source = File(candidate.legacyDir, file.name)
            val target = File(targetDir, file.name)
            if (source.isFile && source.length() == file.bytes) {
                if (target.isFile && target.length() == file.bytes && sha256(target) == file.sha256) {
                    continue // Already present on the SD card (e.g. downloaded by Flash Translate).
                }
                val staging = File(targetDir, file.name + STAGING)
                try {
                    val sourceHash = copy(source, staging) { n -> progress.report(model, copied + n, candidate.bytesToCopy) }
                    if (sourceHash != file.sha256) throw IOException("旧文件 ${file.name} 校验失败（文件已损坏），保留原文件")
                    if (sha256(staging) != file.sha256) throw IOException("${file.name} 写入 SD 卡后校验失败")
                    if (target.exists() && !target.delete()) throw IOException("无法替换 ${target.path}")
                    if (!staging.renameTo(target)) throw IOException("无法安装 ${target.path}")
                } finally {
                    staging.delete()
                }
                copied += file.bytes
            } else {
                // Carry an interrupted download over so the kit resumes it instead of restarting.
                val sourcePart = File(candidate.legacyDir, file.name + PART)
                val targetPart = File(targetDir, file.name + PART)
                val targetComplete = target.isFile && target.length() == file.bytes
                if (!sourcePart.isFile || targetComplete || targetPart.length() >= sourcePart.length()) continue
                val staging = File(targetDir, file.name + PART + STAGING)
                try {
                    copy(sourcePart, staging) { n -> progress.report(model, copied + n, candidate.bytesToCopy) }
                    if (staging.length() != sourcePart.length()) throw IOException("${file.name} 未完成部分复制不完整")
                    if (targetPart.exists() && !targetPart.delete()) throw IOException("无法替换 ${targetPart.path}")
                    if (!staging.renameTo(targetPart)) throw IOException("无法安装 ${targetPart.path}")
                } finally {
                    staging.delete()
                }
                copied += sourcePart.length()
            }
        }
        progress.report(model, candidate.bytesToCopy, candidate.bytesToCopy)
        if (!candidate.legacyDir.deleteRecursively()) throw IOException("已迁移，但无法删除旧目录 ${candidate.legacyDir.path}")
    }

    private fun copyBytes(legacyDir: File, targetDir: File, name: String, bytes: Long): Long {
        val source = File(legacyDir, name)
        val target = File(targetDir, name)
        if (source.isFile && source.length() == bytes) {
            return if (target.isFile && target.length() == bytes) 0L else bytes
        }
        val part = File(legacyDir, name + PART)
        return if (part.isFile && !(target.isFile && target.length() == bytes)) part.length() else 0L
    }

    /** Copies [source] to [target] with fsync and returns the SHA-256 of the bytes read. */
    private fun copy(source: File, target: File, onBytes: (Long) -> Unit): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        source.inputStream().use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    output.write(buffer, 0, n)
                    total += n
                    onBytes(total)
                }
                output.fd.sync()
            }
        }
        return digest.digest().toHex()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    companion object {
        const val PART = ".part"
        const val STAGING = ".migrating"
        private const val BUFFER = 1 shl 20
        private const val MIB = 1024L * 1024L
        private const val SPACE_MARGIN_BYTES = 64L * MIB
    }
}

/**
 * Android glue: the banner in [LocalModelSettingsActivity] via
 * [LocalModelKit.extraHeaderActionProvider], shown only while legacy files remain.
 */
internal object TempSdCardModelMigration {
    /** Models the IME used to keep privately: SenseVoiceSmall and PLaMo first, then the rest. */
    private val voiceModels: List<LocalModel>
        get() = (listOf(LocalVoiceModelOption.SenseVoiceSmall, VoicePostProcessingModel.Plamo) +
            LocalVoiceModelOption.entries + VoicePostProcessingModel.entries)
            .distinct()
            .map { it.catalogModel }

    private val running = AtomicBoolean(false)
    private val awaitingPermission = AtomicBoolean(false)
    private var settingsActivity = WeakReference<Activity>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun migrator(): LegacyModelMigrator {
        val store = LocalModelKit.store()
        return LegacyModelMigrator(store.privateRoot, store.sharedRoot, voiceModels)
    }

    private fun sharedAccess() = LocalModelKit.store().mode == StorageMode.SHARED_SD

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity !is LocalModelSettingsActivity) return
                settingsActivity = WeakReference(activity)
                // The kit builds the banner once in onCreate; rebuild it after the grant.
                if (sharedAccess() && awaitingPermission.compareAndSet(true, false)) activity.recreate()
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (settingsActivity.get() === activity) settingsActivity = WeakReference(null)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
        LocalModelKit.extraHeaderActionProvider = HeaderActionProvider { headerAction() }
    }

    /** Whether [modelId] still has legacy files waiting to move (the voice settings page links here). */
    fun hasLegacyFiles(modelId: String): Boolean =
        runCatching { sharedAccess() && migrator().scan().any { it.model.id == modelId } }.getOrDefault(false)

    private fun headerAction(): HeaderAction? {
        val candidates = runCatching { migrator().scan() }.getOrElse { return null }
        if (candidates.isEmpty()) return null
        val context = LocalModelKit.context()
        val names = candidates.joinToString("、") { it.model.displayName }
        val size = Formatter.formatFileSize(context, candidates.sumOf { it.legacyBytes })
        val target = LocalModelKit.store().sharedRoot.path
        return if (!sharedAccess()) {
            HeaderAction(
                title = "一次性迁移旧模型到 SD 卡",
                description = "旧私有目录中有已下载的模型：$names（$size）。授予“所有文件访问权限”后，可一键移动到 $target，无需重新下载。",
                buttonText = "先授予存储权限",
                onClick = {
                    settingsActivity.get()?.let { if (sharedAccess()) it.recreate() else requestStorage(it) }
                }
            )
        } else {
            HeaderAction(
                title = "一次性迁移旧模型到 SD 卡",
                description = "检测到旧私有目录中的模型：$names（$size）。迁移会复制到 $target、逐个校验 SHA-256，成功后删除旧文件；失败时保留旧文件。",
                buttonText = if (running.get()) "迁移进行中…" else "开始迁移",
                onClick = { settingsActivity.get()?.let(::confirmAndMigrate) }
            )
        }
    }

    private fun requestStorage(activity: Activity) {
        awaitingPermission.set(true)
        if (Build.VERSION.SDK_INT >= 30) {
            activity.startActivity(ModelStoragePermission.createManageStorageIntent(activity))
        } else {
            ActivityCompat.requestPermissions(
                activity,
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                ModelStoragePermission.LEGACY_STORAGE_REQUEST_CODE
            )
        }
    }

    private fun confirmAndMigrate(activity: Activity) {
        if (running.get()) {
            Toast.makeText(activity, "迁移正在进行中", Toast.LENGTH_SHORT).show()
            return
        }
        val downloading = voiceModels.filter { LocalModelKit.downloader().isDownloading(it.id) }
        if (downloading.isNotEmpty()) {
            Toast.makeText(activity, "请先等待或取消下载：${downloading.joinToString("、") { it.displayName }}", Toast.LENGTH_LONG).show()
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("迁移旧模型到 SD 卡")
            .setMessage("迁移期间请勿关闭应用。正在使用的语音模型会先被释放。")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("开始迁移") { _, _ -> migrate(activity) }
            .show()
    }

    private fun migrate(activity: Activity) {
        if (!running.compareAndSet(false, true)) return
        val status = TextView(activity).apply { text = "正在准备…" }
        val bar = LinearProgressIndicator(activity).apply { max = 100 }
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("正在迁移模型")
            .setView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad * 3 / 2, pad, pad * 3 / 2, 0)
                addView(status)
                addView(bar)
            })
            .setCancelable(false)
            .show()
        val appContext = activity.applicationContext
        scope.launch {
            var error: String? = null
            val result = try {
                withContext(Dispatchers.IO) {
                    // Release engines that may hold the legacy files before deleting them.
                    ModelKeepAliveService.suspendForModelUpdate(appContext, LocalVoiceModelOption.SenseVoiceSmall)
                    ModelKeepAliveService.suspendForModelUpdate(appContext, LocalVoiceModelOption.Zipformer)
                    VoiceLocalEngineProvider.releaseForMemoryPressure()
                    LocalModelKit.store().ensureRoot()
                    var lastShown = ""
                    migrator().migrate { model, copied, total ->
                        val percent = if (total <= 0) 100 else (copied * 100 / total).toInt()
                        val shown = "${model.id}:$percent"
                        if (shown != lastShown) {
                            lastShown = shown
                            scope.launch {
                                status.text = "${model.displayName}：$percent%"
                                bar.setProgressCompat(percent, true)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Timber.e(e, "Legacy model migration failed")
                error = e.message ?: e.javaClass.simpleName
                LegacyModelMigrator.Result(emptyList(), emptyMap())
            } finally {
                running.set(false)
                ModelKeepAliveService.updateSelection(appContext)
            }
            // The activity may have been recreated (e.g. rotation) while copying.
            runCatching { dialog.dismiss() }
            val message = buildString {
                if (result.migrated.isNotEmpty()) {
                    append("已迁移并校验：").append(result.migrated.joinToString("、") { it.displayName }).append('\n')
                }
                result.failures.forEach { (model, reason) -> append("失败：${model.displayName}（$reason）\n") }
                error?.let { append("迁移中断：$it\n旧文件已保留，可稍后重试。") }
                if (isEmpty()) append("没有需要迁移的模型。")
            }.trim()
            Timber.i("Legacy model migration: %s", message)
            val host = settingsActivity.get()
            if (host == null || host.isFinishing) {
                Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                return@launch
            }
            MaterialAlertDialogBuilder(host)
                .setTitle(if (result.success && error == null) "迁移完成" else "迁移未全部完成")
                .setMessage(message)
                .setPositiveButton(android.R.string.ok) { _, _ -> host.recreate() }
                .setOnCancelListener { host.recreate() }
                .show()
        }
    }
}
