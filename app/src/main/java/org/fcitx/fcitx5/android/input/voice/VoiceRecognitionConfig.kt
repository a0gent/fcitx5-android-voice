/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.R

internal enum class VoiceRecognitionMode(val id: String, val label: Int) {
    AudioLlm("audio-llm", R.string.voice_input_mode_audio_llm),
    AsrWithCorrection("asr-correction", R.string.voice_input_mode_asr_correction),
    AsrOnly("asr-only", R.string.voice_input_mode_asr_only)
}

internal enum class VoiceLlmProvider(val id: String, val label: Int) {
    Local("local", R.string.voice_input_model_qwen),
    OpenAI("openai", R.string.voice_input_model_openai)
}

internal enum class VoiceAsr(val localModel: LocalVoiceModelOption?) {
    SenseVoiceSmall(LocalVoiceModelOption.SenseVoiceSmall),
    FunAsrNano(LocalVoiceModelOption.FunAsrNano),
    Zipformer(LocalVoiceModelOption.Zipformer),
    Zhipu(null);

    val id get() = localModel?.id ?: "zhipu"
    val label get() = localModel?.label ?: R.string.voice_input_model_zhipu
}

internal data class VoiceRecognitionConfig(
    val mode: VoiceRecognitionMode = VoiceRecognitionMode.AudioLlm,
    val audioProvider: VoiceLlmProvider = VoiceLlmProvider.Local,
    val asr: VoiceAsr = VoiceAsr.SenseVoiceSmall,
    val textProvider: VoiceLlmProvider = VoiceLlmProvider.Local
) {
    val audioLlm get() = audioProvider.takeIf { mode == VoiceRecognitionMode.AudioLlm }
    val activeAsr get() = asr.takeUnless { mode == VoiceRecognitionMode.AudioLlm }
    val correction get() = textProvider.takeIf { mode == VoiceRecognitionMode.AsrWithCorrection }

    val captureModel: LocalVoiceModelOption?
        get() = if (audioLlm == VoiceLlmProvider.Local) LocalVoiceModelOption.Qwen else activeAsr?.localModel

    val localModels get() = setOfNotNull(
        captureModel, LocalVoiceModelOption.Qwen.takeIf { correction == VoiceLlmProvider.Local }
    )
    val usesOpenAI get() = audioLlm == VoiceLlmProvider.OpenAI || correction == VoiceLlmProvider.OpenAI
    val usesZhipu get() = activeAsr == VoiceAsr.Zhipu
    val usesHotwords get() = audioLlm != null || correction != null || usesZhipu || activeAsr == VoiceAsr.FunAsrNano
    val usesSilenceInterval get() = activeAsr != VoiceAsr.Zipformer

    companion object {
        fun fromLegacy(preferLocal: Boolean, localModel: LocalVoiceModelOption, preferZhipu: Boolean): VoiceRecognitionConfig {
            val oldAsr = VoiceAsr.entries.firstOrNull { it.localModel == localModel }
            val local = VoiceRecognitionConfig(
                asr = oldAsr ?: VoiceAsr.SenseVoiceSmall,
                mode = if (oldAsr == null) VoiceRecognitionMode.AudioLlm else VoiceRecognitionMode.AsrOnly
            )
            return when {
                preferLocal -> local
                preferZhipu -> local.copy(mode = VoiceRecognitionMode.AsrOnly, asr = VoiceAsr.Zhipu)
                else -> local.copy(mode = VoiceRecognitionMode.AudioLlm, audioProvider = VoiceLlmProvider.OpenAI)
            }
        }
    }
}

internal data class OpenAIVoiceConfig(
    val baseUrl: String,
    val apiKey: String,
    val audioModel: String,
    val textModel: String
) {
    val chatEndpoint get() = baseUrl.trimEnd('/').removeSuffix("/chat/completions") + "/chat/completions"
}
