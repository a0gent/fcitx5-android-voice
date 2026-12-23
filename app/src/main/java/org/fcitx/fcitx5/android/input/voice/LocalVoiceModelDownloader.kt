/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.download.DownloadProgress
import app.localmodel.kit.download.DownloadState
import app.localmodel.kit.download.SharedModelDownloader
import app.localmodel.kit.model.LocalModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.OverlappingFileLockException
import java.util.concurrent.ConcurrentHashMap

/** A download belongs to the app, so finishing setup or rotating does not cancel it. */
internal object LocalVoiceModelDownloader {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloader get() = LocalModelKit.downloader()
    private val operations = ModelOperations { LocalModelCatalog.all.any { downloader.isDownloading(it.id) } }
    // The kit retains the last progress even after its files are removed.
    private val cleared = ConcurrentHashMap<String, DownloadProgress>()
    private val removals = MutableStateFlow(0)

    val changes get() = downloader.progress.map { progress ->
        progress.mapValues { (_, value) -> value.state to value.percent }
    }.distinctUntilChanged().combine(removals) { _, _ -> Unit }

    fun isUpdating() = operations.busy()

    fun isUpdating(model: DownloadableVoiceModel) = downloader.isDownloading(model.id)

    fun status(model: DownloadableVoiceModel): VoiceModelStatus {
        val progress = downloader.progressOf(model.id)?.takeUnless { cleared[model.id] === it }
        val catalog = model.catalogModel
        val partial = if (isUpdating(model)) null else partialBytes(LocalModelKit.store().root.resolve(catalog.directoryName))
        return VoiceModelStatus.resolve(model.isReady(), progress, partial, catalog.totalBytes)
    }

    fun download(model: DownloadableVoiceModel) {
        if (isUpdating(model) || model.isReady() || !operations.beginDownload(model.id)) return
        scope.launch {
            try {
                downloader.download(model.id)
                if (model is LocalVoiceModelOption && model.isReady()) ModelKeepAliveService.start(appContext)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.w(failure, "Model download failed: %s", model.id)
            } finally {
                operations.endDownload(model.id)
            }
        }
    }

    fun pause(model: DownloadableVoiceModel) = downloader.pause(model.id)

    suspend fun remove(model: DownloadableVoiceModel, partialOnly: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!operations.beginRemoval()) return@withContext false
        try {
            val directory = model.directory()
            val removed = ModelKeepAliveService.withoutModelEngines(model) {
                removeModelFiles(directory, model, partialOnly)
            }
            if (removed) {
                downloader.progressOf(model.id)?.let { cleared[model.id] = it }
                if (!partialOnly && model is LocalVoiceModelOption) ModelKeepAliveService.stop(appContext)
            }
            removed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Timber.w(failure, "Cannot remove model files: %s", model.id)
            false
        } finally {
            operations.endRemoval()
            removals.value++
        }
    }
}

/** Reserve before launching a coroutine, including the gap before the kit starts its transfer. */
internal class ModelOperations(private val kitUpdating: () -> Boolean) {
    private val downloads = mutableSetOf<String>()
    private var removing = false

    @Synchronized fun busy() = removing || downloads.isNotEmpty() || kitUpdating()
    @Synchronized fun beginDownload(id: String) = !removing && downloads.add(id)
    @Synchronized fun endDownload(id: String) = downloads.remove(id)
    @Synchronized fun beginRemoval(): Boolean {
        if (busy()) return false
        removing = true
        return true
    }
    @Synchronized fun endRemoval() { removing = false }
}

internal fun partialBytes(directory: File): Long? =
    directory.listFiles { file -> file.name.endsWith(".part") && file.isFile }
        ?.takeIf { it.isNotEmpty() }?.sumOf { it.length() }

internal fun removeModelFiles(directory: File, model: DownloadableVoiceModel, partialOnly: Boolean): Boolean {
    if (!directory.exists()) return true
    // Use the kit's cross-app lock and leave its inode in place for concurrent peers.
    RandomAccessFile(directory.resolve(SharedModelDownloader.LOCK_FILE_NAME), "rw").use { file ->
        val lock = try {
            file.channel.tryLock() ?: return false
        } catch (_: OverlappingFileLockException) {
            return false
        }
        try {
            val files = directory.listFiles() ?: return false
            val expected = model.catalogModel.expectedContent()
            val installed = expected.all { directory.resolve(it.name).run { isFile && length() == it.bytes } }
            val removeContent = !partialOnly || !installed
            return files.filter { candidate ->
                candidate.name.endsWith(".part") || (removeContent && expected.any { it.name == candidate.name })
            }.all { it.delete() }
        } finally {
            lock.release()
        }
    }
}

private val DownloadProgress.percent get() = (fraction * 100).toInt().coerceIn(0, 100)

internal data class VoiceModelStatus(val state: DownloadState, val percent: Int = 0, val hasPartial: Boolean = false) {
    val ready get() = state == DownloadState.DONE
    val canCleanUp get() = state == DownloadState.PAUSED || state == DownloadState.ERROR || (ready && hasPartial)

    companion object {
        fun resolve(
            installed: Boolean,
            progress: DownloadProgress?,
            partialBytes: Long? = null,
            totalBytes: Long = 0
        ): VoiceModelStatus {
            val phase = progress?.state ?: DownloadState.IDLE
            val state = when (phase) {
                DownloadState.DOWNLOADING, DownloadState.VERIFYING, DownloadState.EXTRACTING -> phase
                else -> when {
                    installed -> DownloadState.DONE
                    phase == DownloadState.ERROR || phase == DownloadState.PAUSED -> phase
                    partialBytes != null -> DownloadState.PAUSED
                    else -> DownloadState.IDLE
                }
            }
            val percent = if (state == DownloadState.PAUSED && phase != DownloadState.PAUSED && totalBytes > 0) {
                ((partialBytes ?: 0) * 100 / totalBytes).coerceIn(0, 100).toInt()
            } else progress?.percent ?: 0
            return VoiceModelStatus(state, percent, partialBytes != null)
        }
    }
}
