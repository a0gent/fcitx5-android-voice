/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.InputMethodSubMode
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceInputLanguageTest {
    @Test
    fun currentLanguageDistinguishesLatinAndKanaSubModes() {
        val japanese = entry("mozc", "ja")
        assertEquals("ja", japanese.copy(subMode = InputMethodSubMode("", "ア", "fcitx_mozc_katakana_full")).voiceLanguageTag())
        assertEquals("en", japanese.copy(subMode = InputMethodSubMode("", "", "fcitx_mozc_alpha_half")).voiceLanguageTag())
        assertEquals("en", entry("anthy", "ja").copy(subMode = InputMethodSubMode("", "Ａ", "")).voiceLanguageTag())

        val rime = entry("rime", "zh_TW")
        assertEquals("zh-TW", rime.copy(subMode = InputMethodSubMode("注音", "注", "fcitx-rime")).voiceLanguageTag())
        assertEquals("en", rime.copy(subMode = InputMethodSubMode("", "A", "fcitx_rime_latin")).voiceLanguageTag())
        assertEquals("fr-FR", entry("keyboard-fr", "fr_FR").voiceLanguageTag())
    }

    private fun entry(name: String, language: String) =
        InputMethodEntry(name, name, "", "", "", language, name, false)
}
