/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.StringRes
import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.model.LocalModel
import app.localmodel.kit.model.LocalModelCatalog
import org.fcitx.fcitx5.android.R
import java.io.File

internal enum class LocalVoiceModelOption(
    override val id: String,
    @StringRes override val label: Int,
    val backend: LocalVoiceBackend
) : DownloadableVoiceModel {
    SenseVoiceSmall("sense-voice-small-int8", R.string.voice_input_model_sense_voice, SenseVoiceSmallVoiceBackend),
    Zipformer("zipformer-zh-en", R.string.voice_input_model_zipformer, ZipformerVoiceBackend);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/**
 * A model whose files, pinned hashes and on-disk location are owned by local-model-kit.
 * Paths resolve through [LocalModelKit.store]: `/sdcard/LocalAIModels/<dir>` once
 * "All files access" is granted, otherwise the legacy `files/models/<dir>` fallback.
 */
internal interface DownloadableVoiceModel {
    /** Shared [LocalModelCatalog] id; identical in Fcitx5 Voice and Flash Translate. */
    val id: String

    @get:StringRes
    val label: Int

    val catalogModel: LocalModel get() = LocalModelCatalog.require(id)

    fun directory(): File = LocalModelKit.store().modelDir(id)

    fun isReady() = LocalModelKit.store().isModelReady(id)
}
