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
    Qwen("qwen-mnn", R.string.voice_input_model_qwen, MnnVoiceBackend),
    FunAsrNano("fun-asr-nano-2512", R.string.voice_input_model_fun_asr, FunAsrNanoVoiceBackend),
    Zipformer("zipformer-zh-en", R.string.voice_input_model_zipformer, ZipformerVoiceBackend);

    override val download: VoiceModelDownload
        get() = when (this) {
            Qwen -> qwenDownload
            SenseVoiceSmall -> senseVoiceSmallDownload
            Zipformer -> zipformerDownload
            FunAsrNano -> funAsrNanoDownload
        }

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: Qwen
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

internal data class ModelDownloadFile(val name: String, val size: Long, val sha256: String? = null) {
    fun pending(directory: File) = directory.resolve("$name.part")
}

private val qwenDownload = VoiceModelDownload(
    directoryName = "Qwen2.5-Omni-3B-MNN",
    baseUrl = "https://huggingface.co/taobao-mnn/Qwen2.5-Omni-3B-MNN/resolve/00dc2e9131a4bb325b43a47f4210dd6450116687",
    files = LocalVoiceModel.Files.map { ModelDownloadFile(it.name, it.size) }
)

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

private val funAsrNanoDownload = VoiceModelDownload(
    directoryName = "sherpa-onnx-funasr-nano-int8-2025-12-30",
    baseUrl = "https://huggingface.co/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/resolve/6f16bd378457e13f36ccf3910df9017f96c346fb",
    files = listOf(
        ModelDownloadFile(
            "encoder_adaptor.int8.onnx",
            237_792_748,
            "f36dea2e30fbc33b5db1d7a7265cc976c5e5586c77b042d5adb1ad27c72db422"
        ),
        ModelDownloadFile(
            "llm.int8.onnx",
            600_356_593,
            "dfbf9aa3be41bccc257587f151e15c63fbe1b549f2b517f5ccd5bdce3bf4322a"
        ),
        ModelDownloadFile(
            "embedding.int8.onnx",
            155_584_380,
            "95e61cd0c9c3b9543339a4cf973c95c116815e745ccc1e0285cbd81f76d18644"
        ),
        ModelDownloadFile(
            "Qwen3-0.6B/tokenizer.json",
            11_422_654,
            "aeb13307a71acd8fe81861d94ad54ab689df773318809eed3cbe794b4492dae4"
        ),
        ModelDownloadFile(
            "Qwen3-0.6B/vocab.json",
            2_776_833,
            "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"
        ),
        ModelDownloadFile(
            "Qwen3-0.6B/merges.txt",
            1_671_853,
            "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"
        )
    )
)
