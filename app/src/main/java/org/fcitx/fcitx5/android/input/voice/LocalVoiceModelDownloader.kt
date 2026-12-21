/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import app.localmodel.kit.LocalModelKit

/**
 * Voice facade over local-model-kit's [app.localmodel.kit.download.SharedModelDownloader].
 * Downloads are managed from the shared model settings screen.
 */
internal object LocalVoiceModelDownloader {
    fun isUpdating(model: DownloadableVoiceModel) = LocalModelKit.downloader().isDownloading(model.id)
}
