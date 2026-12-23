/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R

internal enum class VoicePostProcessingModel(
    override val id: String,
    @StringRes override val label: Int
) : DownloadableVoiceModel {
    HyMtQ4("hy-mt3-1.8b-q4-k-m", R.string.voice_input_post_model_hy_q4),
    Plamo("plamo-3-translate-0.8b-q4-k-m", R.string.voice_input_post_model_plamo),
    IndexTranslate("index-translate-2b-q4-k-m", R.string.voice_input_post_model_index);

    val modelFile get() = directory().resolve(catalogModel.files.single().name)

    // Each prefix/suffix mirrors the model's single-turn translation template. The
    // transcript is tokenized separately so spoken text cannot add control tokens.
    // [sourceLanguage] is only encoded for PLaMo, whose PFML3 `input` element takes an
    // explicit `lang` attribute; without it the 0.8B model may read Han-only Chinese
    // proper nouns (e.g. 东直门) as Japanese and emit romaji.
    fun prompt(language: String, sourceLanguage: String? = null): TranslationPrompt? {
        val name = voiceLanguageName(language) ?: return null
        return when (this) {
            Plamo -> {
                val code = plamoLanguageCode(language) ?: return null
                TranslationPrompt(
                    PlamoPrompt.prefix(sourceLanguage),
                    "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>$code<|plamo:msg|>"
                )
            }
            HyMtQ4 -> TranslationPrompt(
                "<｜hy_begin▁of▁sentence｜><｜hy_User｜>Translate the following segment into $name, without additional explanation:\n\n",
                "<｜hy_Assistant｜>"
            )
            IndexTranslate -> TranslationPrompt(
                "<|im_start|>user\n请将以下文本翻译为${name}，直接输出翻译结果，不要进行任何解释。\n\n",
                "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"
            )
        }
    }

    companion object {
        val Default = HyMtQ4
        const val None = "none"
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

internal data class TranslationPrompt(val prefix: String, val suffix: String)

/** PLaMo-3 Translate PFML3 prompt pieces (see the pfnet/plamo-3-translate model card). */
internal object PlamoPrompt {
    private const val Dataset = "<|plamo:tag|>dataset<|plamo:msg|>translation"
    const val UntaggedInput = "<|plamo:tag|>input<|plamo:msg|>"
    private const val TaggedInputStart = "<|plamo:tag|>input<|plamo:key|>"

    fun input(sourceLanguage: String?): String =
        plamoLanguageCode(sourceLanguage)
            ?.let { "<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>$it<|plamo:msg|>" }
            ?: UntaggedInput

    fun prefix(sourceLanguage: String?) = Dataset + input(sourceLanguage)

    /**
     * Adds the source `lang` attribute to a caller-supplied PLaMo prefix (for example one
     * sent by Flash Translate over AIDL) that ends with an untagged `input` element.
     * Prefixes that are already tagged or have another shape are returned unchanged.
     */
    fun withSourceLanguage(prefix: String, sourceLanguage: String?): String {
        if (TaggedInputStart in prefix || !prefix.endsWith(UntaggedInput)) return prefix
        return prefix.removeSuffix(UntaggedInput) + input(sourceLanguage)
    }
}
