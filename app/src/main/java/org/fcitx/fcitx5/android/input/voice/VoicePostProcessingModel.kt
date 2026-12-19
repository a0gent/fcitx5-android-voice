/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import java.util.Locale

internal enum class VoicePostProcessingModel(
    val id: String,
    @StringRes override val label: Int,
    repository: String,
    revision: String,
    filename: String,
    size: Long,
    sha256: String,
    val eosOverride: Int = -1
) : DownloadableVoiceModel {
    Plamo(
        "plamo-3-translate-0.8b-q4-k-m", R.string.voice_input_post_model_plamo,
        "pfnet/plamo-3-translate-0.8b-GGUF", "437115d67f543bcf630eac1cdc0735f8cdee4b2e",
        "plamo-3-translate-0.8b-Q4_K_M.gguf", 573_126_848,
        "70891ec70dc7ab4205745a38307867c2881b99239f20327927633abfe4bc9ec6"
    ),
    HyMtIq3(
        "hy-mt3-1.8b-i1-iq3-xs", R.string.voice_input_post_model_hy_iq3,
        "mradermacher/Hy-MT3-1.8B-i1-GGUF", "cd6e3cb93f4c2d90bcc474d1f2fd95ec2d52c2af",
        "Hy-MT3-1.8B.i1-IQ3_XS.gguf", 840_136_512,
        "2f2c35982cd49b4ac62d17e4eb76e7c2ef3d543164c2065c9f9f5f76ab9158b9",
        // This quant lists "$" as EOS. Use the end-of-turn token from the chat template.
        eosOverride = 120020
    ),
    HyMtQ4(
        "hy-mt3-1.8b-q4-k-m", R.string.voice_input_post_model_hy_q4,
        "tencent/Hy-MT3-1.8B-GGUF", "02969629feae5b30a9c084179517a5de188f8862",
        "Hy-MT3-1.8B-Q4_K_M.gguf", 1_348_432_160,
        "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942"
    ),
    IndexTranslate(
        "index-translate-2b-q4-k-m", R.string.voice_input_post_model_index,
        "IndexTeam/Index-Translate-2B-GGUF", "3a0eca6ce931d88d00614d427ab3ed8ff0743902",
        "Index-Translate-2B.Q4_K_M.gguf", 1_312_164_352,
        "044b313d29342bd3b2c77cbb64023ca0d209bd9b3247763f9d162767ef2d746a"
    );

    override val download = VoiceModelDownload(
        id, "https://huggingface.co/$repository/resolve/$revision",
        listOf(ModelDownloadFile(filename, size, sha256))
    )

    val modelFile get() = directory().resolve(download.files.single().name)

    // Each prefix/suffix mirrors the model's single-turn translation template. The
    // transcript is tokenized separately so spoken text cannot add control tokens.
    fun prompt(language: String): TranslationPrompt? {
        val name = voiceLanguageName(language) ?: return null
        return when (this) {
            Plamo -> {
                val code = when (name) {
                    "Simplified Chinese" -> "zh-hans"
                    "Traditional Chinese" -> "zh-hant"
                    else -> Locale.forLanguageTag(language.replace('_', '-')).language
                }
                TranslationPrompt(
                    "<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:msg|>",
                    "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>$code<|plamo:msg|>"
                )
            }
            HyMtIq3, HyMtQ4 -> TranslationPrompt(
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
        const val None = "none"
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

internal data class TranslationPrompt(val prefix: String, val suffix: String)
