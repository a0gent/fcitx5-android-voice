/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.download.DownloadState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.utils.appContext

/**
 * Voice-settings facade over local-model-kit's [app.localmodel.kit.download.SharedModelDownloader].
 * The kit owns resumable `.part` files, the hf-mirror.com fallback, SHA-256 checks, the
 * cross-process lock and the storage root, so the IME and Flash Translate share one copy.
 */
internal object LocalVoiceModelDownloader {
    fun isUpdating(model: DownloadableVoiceModel) = LocalModelKit.downloader().isDownloading(model.id)

    suspend fun download(
        model: DownloadableVoiceModel,
        onProgress: suspend (downloaded: Long, total: Long) -> Unit
    ) = coroutineScope {
        val downloader = LocalModelKit.downloader()
        check(!downloader.isDownloading(model.id)) { "A voice model download is already active" }
        try {
            if (model is LocalVoiceModelOption) ModelKeepAliveService.suspendForModelUpdate(appContext, model)
            val watcher = launch {
                downloader.progress
                    .mapNotNull { it[model.id] }
                    .distinctUntilChanged()
                    .collect { onProgress(it.downloadedBytes, it.totalBytes) }
            }
            try {
                downloader.download(model.id)
            } finally {
                watcher.cancel()
            }
            // The kit reports failures through its progress flow instead of throwing.
            val result = downloader.progressOf(model.id)
            check(model.isReady() && result?.state != DownloadState.ERROR) {
                result?.message?.takeIf { it.isNotBlank() } ?: "Model download incomplete"
            }
            onProgress(model.catalogModel.totalBytes, model.catalogModel.totalBytes)
        } finally {
            if (model == VoiceInputPreferences.selectedAsr()) ModelKeepAliveService.updateSelection(appContext)
        }
    }
}
