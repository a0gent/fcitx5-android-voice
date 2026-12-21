/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePostProcessingModelTest {
    @Test
    fun modelsUseIndependentIdsAndPinTheBenchmarkArtifacts() {
        val models = VoicePostProcessingModel.entries
        assertEquals(models, models.map { VoicePostProcessingModel.fromId(it.id) })
        assertTrue(models.none { LocalVoiceModelOption.fromId(it.id) != null })
        assertEquals(models.size, models.map { it.id }.toSet().size)
        assertEquals(listOf(573_126_848L, 1_348_432_160L, 1_312_164_352L), models.map { it.catalogModel.totalBytes })
        assertTrue(models.all { it.catalogModel.files.single().sha256.matches(Regex("[a-f0-9]{64}")) })
    }

    @Test
    fun selectingNoModelOrAnUnknownKeyboardLanguagePreservesTheTranscript() = runBlocking {
        assertNull(VoicePostProcessingModel.fromId(null))
        assertNull(VoicePostProcessingModel.fromId(VoicePostProcessingModel.None))
        assertNull(VoicePostProcessingModel.fromId("unknown-id"))
        val reportFailure: (Exception) -> Unit = { throw AssertionError(it) }
        val transcript = "先保留这段原文。"
        VoicePostProcessor(null, "en", reportFailure).use {
            assertEquals(transcript, it.process(transcript))
        }
        for (model in VoicePostProcessingModel.entries) {
            VoicePostProcessor(model, "und", reportFailure).use {
                assertEquals(transcript, it.process(transcript))
            }
            VoicePostProcessor(model, "zh_CN", reportFailure).use {
                assertEquals(transcript, it.process(transcript))
            }
            VoicePostProcessor(model, "en-US", reportFailure).use {
                assertEquals("hello world", it.process("hello world"))
            }
        }
    }

    @Test
    fun promptFormatsPreserveTargetScriptAndDisableIndexThinking() {
        assertTrue(VoicePostProcessingModel.Plamo.prompt("zh-Hant-TW")!!.suffix.endsWith("zh-hant<|plamo:msg|>"))
        assertTrue(VoicePostProcessingModel.Plamo.prompt("zh_CN")!!.suffix.endsWith("zh-hans<|plamo:msg|>"))
        val hyMt = VoicePostProcessingModel.HyMtQ4.prompt("en-US")!!
        assertTrue(hyMt.prefix.contains("into English"))
        assertTrue(VoicePostProcessingModel.IndexTranslate.prompt("ja")!!.suffix.contains("<think>\n\n</think>"))
    }

    @Test
    fun looksLikeTermMatchesTechnicalTermsWithoutFalsePositives() = runBlocking {
        val terms = listOf("GitHub", "iPhone 16", "macOS", "YouTube", "ChatGPT", "Fcitx5", "5G", "iPhone 16.", "GitHub!", "(macOS)")
        for (term in terms) {
            assertTrue("Expected term to match: $term", looksLikeTerm(term))
        }

        val nonTerms = listOf("Thank you", "THANK YOU", "See you tomorrow", "Use GitHub", "Hello", "OK", "", "   ", "...", "123", "明天用 GitHub 测试")
        for (text in nonTerms) {
            assertFalse("Expected non-term not to match: $text", looksLikeTerm(text))
        }

        val reportFailure: (Exception) -> Unit = { throw AssertionError(it) }
        VoicePostProcessor(VoicePostProcessingModel.HyMtQ4, "zh_CN", reportFailure).use { processor ->
            for (term in terms) {
                assertEquals(term, processor.process(term))
            }
        }
    }
}
