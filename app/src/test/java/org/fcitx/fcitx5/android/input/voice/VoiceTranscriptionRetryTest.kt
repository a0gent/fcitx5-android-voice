/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTranscriptionRetryTest {
    @Test
    fun detectsHanIncludingSupplementaryExtensions() {
        for (text in listOf("中文", "OpenAI你", String(Character.toChars(0x20000)), String(Character.toChars(0x30000)))) {
            assertTrue(text, VoiceTranscriptionRetry.isChinese(text))
        }
    }

    @Test
    fun distinguishesFullwidthSymbolsFromHalfwidthKanaAndEmoji() {
        for (text in listOf("hello。", "hello，", "！", "？", "（", "《", "＋", "￥")) {
            assertTrue(text, VoiceTranscriptionRetry.isChinese(text))
        }
        for (text in listOf("hello", "OpenAI GitHub", "123", ".?!", "ｶﾀｶﾅ｡", "😀", "Ａ１２", "It’s fine", "“Hello”", "…—")) {
            assertFalse(text, VoiceTranscriptionRetry.isChinese(text))
        }
    }

    @Test
    fun acceptsTheSecondAttemptEvenWhenItsLanguageIsStillWrong() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        val result = VoiceTranscriptionRetry.generate("zh_CN") { retry ->
            attempts += retry
            if (retry) "still English" else "123"
        }
        assertEquals(listOf(false, true), attempts)
        assertEquals("still English", result)
        assertTrue(VoiceTranscriptionRetry.needsRetry(result, "zh_CN"))
    }

    @Test
    fun checksBeforeTrailingFullStopsAreRemoved() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        val result = VoiceTranscriptionRetry.generate("en") { retry ->
            attempts += retry
            if (retry) "hello." else VoiceTranscriptionNormalizer.normalize("hello。<eop>")
        }
        assertEquals(listOf(false, true), attempts)
        assertEquals("hello.", result)
    }

    @Test
    fun doesNotRetryMatchingOrUnrelatedLanguages() = runBlocking {
        for ((language, text) in listOf("en_US" to "hello", "zh_CN" to "你好", "ja" to "hello")) {
            var calls = 0
            assertEquals(text, VoiceTranscriptionRetry.generate(language) {
                calls++
                text
            })
            assertEquals(1, calls)
        }
    }

    @Test
    fun doesNotTurnFailuresIntoLanguageRetries() = runBlocking {
        var calls = 0
        try {
            VoiceTranscriptionRetry.generate("en") {
                calls++
                throw IllegalStateException("network failure")
            }
            throw AssertionError("Expected failure")
        } catch (error: IllegalStateException) {
            assertEquals("network failure", error.message)
        }
        assertEquals(1, calls)
    }
}
