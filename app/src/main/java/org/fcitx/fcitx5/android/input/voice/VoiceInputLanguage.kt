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
