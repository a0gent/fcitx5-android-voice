/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

internal object LocalVoiceModelDownloader {
    private val inProgress = AtomicBoolean()

    suspend fun download(model: LocalVoiceModelOption, onProgress: suspend (downloaded: Long, total: Long) -> Unit) {
        check(inProgress.compareAndSet(false, true)) { "A voice model download is already active" }
        val restoreKeepAlive = VoiceInputPreferences.preferLocal() &&
            model == VoiceInputPreferences.localModel() &&
            VoiceInputPreferences.keepModelReady()
        try {
            if (restoreKeepAlive) ModelKeepAliveService.suspendForModelUpdate(appContext)
            val directory = model.directory()
            val download = model.download
            var completed = 0L
            download.files.forEach { item ->
                currentCoroutineContext().ensureActive()
                val target = directory.resolve(item.name)
                if (!target.isFile || target.length() != item.size) {
                    val pending = item.pending(directory)
                    pending.parentFile?.mkdirs()
                    // Keep partially downloaded files from previous Qwen builds resumable.
                    if (!pending.exists() && target.isFile && target.length() < item.size) {
                        check(target.renameTo(pending)) { "Could not resume ${item.name}" }
                    }
                    if (pending.length() > item.size) pending.delete()
                    if (pending.length() < item.size) {
                        fetch("${download.baseUrl}/${item.name}", pending, item.size) { bytes ->
                            onProgress(completed + bytes, download.size)
                        }
                    }
                    check(pending.length() == item.size) { "Incomplete model file ${item.name}" }
                    if (item.sha256 != null && sha256(pending) != item.sha256) {
                        pending.delete()
                        error("SHA-256 mismatch for ${item.name}")
                    }
                    check(pending.renameTo(target)) { "Could not install ${item.name}" }
                }
                completed += item.size
                onProgress(completed, download.size)
            }
        } finally {
            if (restoreKeepAlive && VoiceInputPreferences.keepModelReady()) {
                runCatching { ModelKeepAliveService.start(appContext) }
                    .onFailure { Timber.w(it, "Cannot restart Qwen keep-ready service") }
            }
            inProgress.set(false)
        }
    }

    private suspend fun fetch(url: String, pending: File, size: Long, onBytes: suspend (Long) -> Unit) {
        val existing = pending.length()
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val status = connection.responseCode
            val resume = status == HttpURLConnection.HTTP_PARTIAL
            check(status == HttpURLConnection.HTTP_OK || resume) { "Model download HTTP $status" }
            if (resume) {
                val expected = "bytes $existing-${size - 1}/$size"
                check(connection.getHeaderField("Content-Range") == expected) { "Unexpected model download range" }
            }
            var downloaded = if (resume) existing else 0L
            connection.inputStream.use { input ->
                FileOutputStream(pending, resume).buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        check(downloaded <= size) { "Model download exceeds the expected size" }
                        output.write(buffer, 0, count)
                        onBytes(downloaded)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
