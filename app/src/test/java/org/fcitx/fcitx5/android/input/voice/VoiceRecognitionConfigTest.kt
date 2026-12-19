/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceRecognitionConfigTest {
    @Test
    fun audioLlmIgnoresTheSavedAsrAndCorrectionProviders() {
        val local = VoiceRecognitionConfig(asr = VoiceAsr.Zhipu, textProvider = VoiceLlmProvider.OpenAI)
        assertEquals(LocalVoiceModelOption.Qwen, local.captureModel)
        assertEquals(setOf(LocalVoiceModelOption.Qwen), local.localModels)
        assertNull(local.activeAsr)
        assertNull(local.correction)
        assertFalse(local.usesZhipu)
        assertFalse(local.usesOpenAI)
        assertTrue(local.usesSilenceInterval)

        val remote = local.copy(audioProvider = VoiceLlmProvider.OpenAI)
        assertTrue(remote.localModels.isEmpty())
        assertTrue(remote.usesOpenAI)
    }

    @Test
    fun correctedAsrUsesBothSelectedStagesAndKeepsBothLocalModels() {
        for (asr in VoiceAsr.entries) {
            for (text in VoiceLlmProvider.entries) {
                val selection = VoiceRecognitionConfig(VoiceRecognitionMode.AsrWithCorrection, asr = asr, textProvider = text)
                assertNull(selection.audioLlm)
                assertEquals(asr, selection.activeAsr)
                assertEquals(text, selection.correction)
                assertEquals(asr.localModel, selection.captureModel)
                val expectedModels = setOfNotNull(
                    asr.localModel, LocalVoiceModelOption.Qwen.takeIf { text == VoiceLlmProvider.Local }
                )
                assertEquals(expectedModels, selection.localModels)
                assertTrue(selection.usesHotwords)
                assertEquals(text == VoiceLlmProvider.OpenAI, selection.usesOpenAI)
                assertEquals(asr == VoiceAsr.Zhipu, selection.usesZhipu)
                assertEquals(asr != VoiceAsr.Zipformer, selection.usesSilenceInterval)
            }
        }
    }

    @Test
    fun pureAsrNeverSelectsACorrectionProvider() {
        for (asr in VoiceAsr.entries) {
            val selection = VoiceRecognitionConfig(
                VoiceRecognitionMode.AsrOnly, VoiceLlmProvider.OpenAI, asr, VoiceLlmProvider.OpenAI
            )
            assertNull(selection.audioLlm)
            assertNull(selection.correction)
            assertFalse(selection.usesOpenAI)
            assertEquals(setOfNotNull(asr.localModel), selection.localModels)
        }
        assertEquals(VoiceAsr.SenseVoiceSmall, VoiceAsr.entries.first())
    }

    @Test
    fun legacyRoutingBecomesAnExplicitRecognitionMode() {
        val qwen = LocalVoiceModelOption.Qwen
        assertEquals(VoiceRecognitionConfig(), VoiceRecognitionConfig.fromLegacy(true, qwen, true))
        val zipformer = VoiceRecognitionConfig.fromLegacy(true, LocalVoiceModelOption.Zipformer, false)
        assertEquals(VoiceRecognitionMode.AsrOnly, zipformer.mode)
        assertEquals(VoiceAsr.Zipformer, zipformer.activeAsr)
        val zhipu = VoiceRecognitionConfig.fromLegacy(false, qwen, true)
        assertEquals(VoiceRecognitionMode.AsrOnly, zhipu.mode)
        assertEquals(VoiceAsr.Zhipu, zhipu.activeAsr)
        val openAI = VoiceRecognitionConfig.fromLegacy(false, qwen, false)
        assertEquals(VoiceRecognitionMode.AudioLlm, openAI.mode)
        assertEquals(VoiceLlmProvider.OpenAI, openAI.audioLlm)
    }
}
