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
    fun audioLlmIgnoresTheSavedAsrEngine() {
        val local = VoiceRecognitionConfig(asr = VoiceAsr.Zhipu)
        assertEquals(LocalVoiceModelOption.Qwen, local.captureModel)
        assertNull(local.activeAsr)
        assertFalse(local.usesZhipu)
        assertFalse(local.usesOpenAI)
        assertTrue(local.usesHotwords)
        assertTrue(local.usesSilenceInterval)

        val remote = local.copy(audioProvider = VoiceLlmProvider.OpenAI)
        assertNull(remote.captureModel)
        assertTrue(remote.usesOpenAI)
    }

    @Test
    fun pureAsrUsesOnlyTheSelectedEngine() {
        for (asr in VoiceAsr.entries) {
            val selection = VoiceRecognitionConfig(VoiceRecognitionMode.AsrOnly, VoiceLlmProvider.OpenAI, asr)
            assertNull(selection.audioLlm)
            assertEquals(asr, selection.activeAsr)
            assertEquals(asr.localModel, selection.captureModel)
            assertFalse(selection.usesOpenAI)
            assertEquals(asr == VoiceAsr.Zhipu, selection.usesZhipu)
            assertEquals(asr == VoiceAsr.Zhipu || asr == VoiceAsr.FunAsrNano, selection.usesHotwords)
            assertEquals(asr != VoiceAsr.Zipformer, selection.usesSilenceInterval)
        }
        assertEquals(VoiceAsr.SenseVoiceSmall, VoiceAsr.entries.first())
    }

    @Test
    fun savedModeIdsResolveToOneOfTheTwoSupportedModes() {
        assertEquals(listOf(VoiceRecognitionMode.AudioLlm, VoiceRecognitionMode.AsrOnly), VoiceRecognitionMode.entries)
        assertEquals(VoiceRecognitionMode.AudioLlm, VoiceRecognitionMode.fromId("audio-llm"))
        assertEquals(VoiceRecognitionMode.AsrOnly, VoiceRecognitionMode.fromId("asr-only"))
        assertEquals(VoiceRecognitionMode.AsrOnly, VoiceRecognitionMode.fromId("asr-correction"))
        assertEquals(VoiceRecognitionMode.AudioLlm, VoiceRecognitionMode.fromId("unknown"))
        assertEquals(VoiceRecognitionMode.AudioLlm, VoiceRecognitionMode.fromId(null))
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
