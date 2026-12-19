/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal enum class VoiceEngine(
    val id: String,
    @StringRes val label: Int,
    val localModel: LocalVoiceModelOption? = null
) {
    SenseVoiceSmall(LocalVoiceModelOption.SenseVoiceSmall),
    FunAsrNano(LocalVoiceModelOption.FunAsrNano),
    Zipformer(LocalVoiceModelOption.Zipformer),
    Zhipu("zhipu", R.string.voice_input_model_zhipu),
    Qwen(LocalVoiceModelOption.Qwen),
    OpenAI("openai", R.string.voice_input_model_openai);

    constructor(model: LocalVoiceModelOption) : this(model.id, model.label, model)

    val usesAudioLlm get() = this == Qwen || this == OpenAI
    val usesHotwords get() = usesAudioLlm || this == Zhipu || this == FunAsrNano
    val usesSilenceInterval get() = localModel?.backend !is LocalVoiceBackend.Streaming

    companion object {
        fun fromId(id: String?): VoiceEngine? = entries.firstOrNull { it.id == id }

        fun fromTopology(mode: String?, audioProvider: String?, asrEngine: String?): VoiceEngine = when (mode) {
            "asr-only", "asr-correction" -> fromId(asrEngine)?.takeUnless { it.usesAudioLlm } ?: SenseVoiceSmall
            else -> if (audioProvider == "openai") OpenAI else Qwen
        }

        fun fromLegacy(preferLocal: Boolean, localModel: LocalVoiceModelOption, preferZhipu: Boolean): VoiceEngine = when {
            preferLocal -> entries.first { it.localModel == localModel }
            preferZhipu -> Zhipu
            else -> OpenAI
        }
    }
}
