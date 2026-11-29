/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import java.util.Locale
import java.util.regex.Pattern

object VoiceTranscriptionRetry {
    private val han = Pattern.compile("\\p{IsHan}")

    fun isChinese(text: String): Boolean {
        val matcher = han.matcher(text)
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val end = index + Character.charCount(codePoint)
            if (matcher.region(index, end).matches() || isFullwidthSymbol(codePoint)) return true
            index = end
        }
        return false
    }

    private fun isFullwidthSymbol(codePoint: Int): Boolean {
        val inRange = codePoint in 0x3000..0x303F || codePoint in 0xFE10..0xFE6F ||
            codePoint in 0xFF01..0xFF60 || codePoint in 0xFFE0..0xFFE6
        if (!inRange) return false
        return when (Character.getType(codePoint)) {
            Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(), Character.MATH_SYMBOL.toInt(),
            Character.CURRENCY_SYMBOL.toInt(), Character.MODIFIER_SYMBOL.toInt(),
            Character.OTHER_SYMBOL.toInt() -> true
            else -> false
        }
    }

    fun needsRetry(text: String, targetLanguage: String): Boolean =
        when (Locale.forLanguageTag(targetLanguage.replace('_', '-')).language) {
            "zh" -> !isChinese(text)
            "en" -> isChinese(text)
            else -> false
        }

    suspend fun generate(targetLanguage: String, attempt: suspend (retry: Boolean) -> String): String {
        val first = attempt(false)
        return if (needsRetry(first, targetLanguage)) attempt(true) else first
    }
}
