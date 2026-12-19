/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.appContext
import java.io.File

internal enum class LocalVoiceModelOption(
    val id: String,
    @StringRes override val label: Int,
    val backend: LocalVoiceBackend
) : DownloadableVoiceModel {
    SenseVoiceSmall("sense-voice-small-int8", R.string.voice_input_model_sense_voice, SenseVoiceSmallVoiceBackend),
    Zipformer("zipformer-zh-en", R.string.voice_input_model_zipformer, ZipformerVoiceBackend);

    override val download: VoiceModelDownload
        get() = when (this) {
            SenseVoiceSmall -> senseVoiceSmallDownload
            Zipformer -> zipformerDownload
        }

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

internal interface DownloadableVoiceModel {
    @get:StringRes
    val label: Int
    val download: VoiceModelDownload

    fun directory() = appContext.filesDir.resolve("models/${download.directoryName}")

    fun isReady() = download.files.all { item ->
        val target = directory().resolve(item.name)
        target.isFile && target.length() == item.size
    }
}

internal data class VoiceModelDownload(
    val directoryName: String,
    val baseUrl: String,
    val files: List<ModelDownloadFile>
) {
    val size = files.sumOf { it.size }
}

internal data class ModelDownloadFile(val name: String, val size: Long, val sha256: String) {
    fun pending(directory: File) = directory.resolve("$name.part")
}

private val senseVoiceSmallDownload = VoiceModelDownload(
    directoryName = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
    baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07",
    files = listOf(
        ModelDownloadFile(
            "model.int8.onnx",
            239_233_841,
            "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
        ),
        ModelDownloadFile(
            "tokens.txt",
            315_894,
            "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"
        )
    )
)

private val zipformerDownload = VoiceModelDownload(
    directoryName = "sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20",
    baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/98590b7ed6443e77b714204da2757d75e1a642f4",
    files = listOf(
        ModelDownloadFile(
            "encoder-epoch-99-avg-1.int8.onnx",
            181_895_032,
            "8fa764187a261844f859d7143ebaa563af5d10adfece4c18a8f414c88cba2a9b"
        ),
        ModelDownloadFile(
            "decoder-epoch-99-avg-1.int8.onnx",
            13_091_040,
            "1a70c593d71e53f023f5f55b0b4cfff5055abb786ee3992e5f63dc2e273cc4fa"
        ),
        ModelDownloadFile(
            "joiner-epoch-99-avg-1.int8.onnx",
            3_228_404,
            "1ed689c5ed19dbaa725d9d191bb4822b5f4855a39e1ffd28cbc1f340d25b2ee0"
        ),
        ModelDownloadFile(
            "tokens.txt",
            56_317,
            "a8e0e4ec53810e433789b54a5c0134a7eaa2ffca595a6334d54c00da858841d3"
        )
    )
)
