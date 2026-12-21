/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.core.InputMethodEntry
import java.util.Locale

internal fun InputMethodEntry.voiceLanguageTag(): String {
    val base = Locale.forLanguageTag(languageCode.replace('_', '-'))
    val tag = base.toLanguageTag()
    val mode = subMode
    if (mode.icon in latinModeIcons) return "en"
    if (mode.icon.startsWith("fcitx_mozc_katakana") || mode.icon == "fcitx_mozc_hiragana") return "ja"
    if (base.language == "ja" || uniqueName == "rime") {
        if (mode.label in latinModeLabels || mode.name.lowercase(Locale.ROOT) in latinModeNames) return "en"
    }
    return tag
}

private val latinModeIcons = setOf(
    "fcitx_rime_latin", "fcitx_rime_disable", "fcitx_mozc_direct", "fcitx_mozc_alpha_half", "fcitx_mozc_alpha_full"
)
private val latinModeLabels = setOf("A", "Ａ", "英")
private val latinModeNames = setOf("latin mode", "ascii", "direct input", "wide latin", "half width latin", "full width latin")

internal fun voiceLanguageName(tag: String): String? =
    Locale.forLanguageTag(tag.replace('_', '-')).let { locale ->
        when {
            locale.language.isEmpty() -> null
            locale.language == "zh" && (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) ->
                "Traditional Chinese"
            locale.language == "zh" -> "Simplified Chinese"
            else -> locale.getDisplayLanguage(Locale.ENGLISH)
        }
    }

internal fun detectTranscriptLanguage(text: String): String? {
    var hasHan = false
    var hasKana = false
    var hasHangul = false
    var hasLatin = false
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        i += Character.charCount(cp)
        when (Character.UnicodeScript.of(cp)) {
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA -> hasKana = true
            Character.UnicodeScript.HANGUL -> hasHangul = true
            Character.UnicodeScript.HAN -> hasHan = true
            Character.UnicodeScript.LATIN -> hasLatin = true
            else -> Unit
        }
    }
    return when {
        hasKana -> "ja"
        hasHangul -> "ko"
        hasHan -> "zh"
        hasLatin -> "en"
        else -> null
    }
}

internal fun isSameLanguage(transcript: String, targetLanguage: String): Boolean =
    isSourceSameAsTarget(detectTranscriptLanguage(transcript), targetLanguage)

private val senseVoiceLanguages = setOf("zh", "en", "ja", "ko", "yue")
private val languageSubtag = Regex("[a-z]{2,3}")

/** Normalizes SenseVoice's language token (`<|zh|>`, `yue`, `<|nospeech|>`...) to a tag or null. */
internal fun senseVoiceLanguage(raw: String?): String? =
    raw?.trim()?.removePrefix("<|")?.removeSuffix("|>")?.lowercase(Locale.ROOT)
        ?.takeIf { it in senseVoiceLanguages }

/**
 * Source language of an ASR transcript. The recognizer's own language label wins unless the
 * transcript's script plainly contradicts it; script detection is the fallback.
 */
internal fun resolveTranscriptLanguage(asrLanguage: String?, transcript: String): String? {
    val detected = detectTranscriptLanguage(transcript)
    val reported = senseVoiceLanguage(asrLanguage) ?: return detected
    val compatible = detected == null || detected == reported ||
        // Kanji-only Japanese and Cantonese both read as Han script.
        (detected == "zh" && (reported == "ja" || reported == "yue"))
    return if (compatible) reported else detected
}

/**
 * PLaMo-3 Translate language code (`zh-hans`, `zh-hant`, `en`, `ja`...) for a language tag,
 * or null when the tag does not name a concrete language (`""`, `auto`, `und`...).
 */
internal fun plamoLanguageCode(tag: String?): String? {
    val clean = tag?.trim()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
    if (clean.equals("yue", ignoreCase = true)) return "zh-hant"
    val name = voiceLanguageName(clean) ?: return null
    return when (name) {
        "Simplified Chinese" -> "zh-hans"
        "Traditional Chinese" -> "zh-hant"
        else -> Locale.forLanguageTag(clean).language.takeIf { it.matches(languageSubtag) && it != "und" }
    }
}

/** Whether [sourceLanguage] already is the target language (Chinese variants compare equal). */
internal fun isSourceSameAsTarget(sourceLanguage: String?, targetLanguage: String): Boolean {
    val source = sourceLanguage?.let { if (it == "yue") "zh" else Locale.forLanguageTag(it.replace('_', '-')).language }
    val target = Locale.forLanguageTag(targetLanguage.replace('_', '-')).language
    return !source.isNullOrEmpty() && target.isNotEmpty() && source == target
}
