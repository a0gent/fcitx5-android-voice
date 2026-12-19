/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePostProcessingModelTest {
    @Test
    fun modelsUseIndependentIdsAndPinTheBenchmarkArtifacts() {
        val models = VoicePostProcessingModel.entries
        assertEquals(models, models.map { VoicePostProcessingModel.fromId(it.id) })
        assertTrue(models.none { VoiceEngine.fromId(it.id) != null })
        assertEquals(models.size, models.map { it.id }.toSet().size)
        assertEquals(listOf(573_126_848L, 840_136_512L, 1_348_432_160L, 1_312_164_352L), models.map { it.download.size })
        assertTrue(models.all { it.download.files.single().sha256?.matches(Regex("[a-f0-9]{64}")) == true })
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
        }
    }

    @Test
    fun promptFormatsPreserveTargetScriptAndDisableIndexThinking() {
        assertTrue(VoicePostProcessingModel.Plamo.prompt("zh-Hant-TW")!!.suffix.endsWith("zh-hant<|plamo:msg|>"))
        assertTrue(VoicePostProcessingModel.Plamo.prompt("zh_CN")!!.suffix.endsWith("zh-hans<|plamo:msg|>"))
        val hyMt = VoicePostProcessingModel.HyMtIq3.prompt("en-US")!!
        assertTrue(hyMt.prefix.contains("into English"))
        assertEquals(120020, VoicePostProcessingModel.HyMtIq3.eosOverride)
        assertEquals(-1, VoicePostProcessingModel.HyMtQ4.eosOverride)
        assertEquals(hyMt, VoicePostProcessingModel.HyMtQ4.prompt("en-US"))
        assertTrue(VoicePostProcessingModel.IndexTranslate.prompt("ja")!!.suffix.contains("<think>\n\n</think>"))
    }
}
