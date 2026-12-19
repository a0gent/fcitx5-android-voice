/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceEngineTest {
    @Test
    fun pickerListsAllFiveEnginesAndPersistsStableIds() {
        val ids = listOf("sense-voice-small-int8", "fun-asr-nano-2512", "zipformer-zh-en", "zhipu", "openai")
        assertEquals(ids, VoiceEngine.entries.map { it.id })
        assertEquals(VoiceEngine.entries, ids.map(VoiceEngine::fromId))
        assertNull(VoiceEngine.fromId("unknown"))
        assertNull(VoiceEngine.fromId("qwen-mnn"))
    }

    @Test
    fun eachEngineExposesOnlyTheSettingsItsRouteUses() {
        val engines = VoiceEngine.entries
        assertEquals(
            listOf(VoiceEngine.FunAsrNano, VoiceEngine.Zhipu, VoiceEngine.OpenAI),
            engines.filter { it.usesHotwords }
        )
        assertEquals(engines - VoiceEngine.Zipformer, engines.filter { it.usesSilenceInterval })
        assertEquals(
            listOf(LocalVoiceModelOption.SenseVoiceSmall, LocalVoiceModelOption.FunAsrNano,
                LocalVoiceModelOption.Zipformer),
            engines.mapNotNull { it.localModel }
        )
    }

    @Test
    fun oldAsrModesMigrateTheActiveEngineAndIgnoreAudioProvider() {
        for (mode in listOf("asr-only", "asr-correction")) {
            for (engine in VoiceEngine.entries - VoiceEngine.OpenAI) {
                assertEquals(engine, VoiceEngine.fromTopology(mode, "openai", engine.id))
            }
            for (invalid in listOf(null, "unknown", "qwen-mnn", "openai")) {
                assertEquals(VoiceEngine.SenseVoiceSmall, VoiceEngine.fromTopology(mode, "openai", invalid))
            }
        }
    }

    @Test
    fun oldAudioModeMigratesTheActiveProviderAndIgnoresAsrEngine() {
        assertEquals(VoiceEngine.OpenAI, VoiceEngine.fromTopology("audio-llm", "openai", "zhipu"))
        assertEquals(VoiceEngine.SenseVoiceSmall, VoiceEngine.fromTopology("audio-llm", "local", "zhipu"))
        assertEquals(VoiceEngine.SenseVoiceSmall, VoiceEngine.fromTopology("unknown", null, null))
    }

    @Test
    fun preferencesFromBeforeTopologyKeepTheirLocalOrRegionalRoute() {
        for (model in LocalVoiceModelOption.entries) {
            val engine = VoiceEngine.fromLegacy(true, model, preferZhipu = false)
            assertEquals(model, engine.localModel)
        }
        assertEquals(VoiceEngine.Zhipu, VoiceEngine.fromLegacy(false, LocalVoiceModelOption.SenseVoiceSmall, preferZhipu = true))
        assertEquals(VoiceEngine.OpenAI, VoiceEngine.fromLegacy(false, LocalVoiceModelOption.SenseVoiceSmall, preferZhipu = false))
    }
}
