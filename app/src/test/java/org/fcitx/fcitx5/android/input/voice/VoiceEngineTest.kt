/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class VoiceEngineTest {
    private val asrKey = VoiceInputPreferences.AsrModel
    private val postKey = VoiceInputPreferences.PostProcessingModel
    private val zipformer = LocalVoiceModelOption.Zipformer
    private val translation = VoicePostProcessingModel.HyMtQ4
    private val defaultModels = VoiceInputPreferences.Models()

    @Test
    fun `ASR picker starts with SenseVoice and offers only the two local engines`() {
        assertEquals(
            listOf("sense-voice-small-int8", "zipformer-zh-en"),
            LocalVoiceModelOption.entries.map { it.id }
        )
        assertEquals(defaultModels, select(mutableMapOf()))
    }

    @Test
    fun `supported selections survive an upgrade`() {
        val values = mutableMapOf<String, Any>(asrKey to zipformer.id, postKey to translation.id)
        assertEquals(VoiceInputPreferences.Models(zipformer, translation), select(values))
        assertEquals(zipformer.id, values[asrKey])
        assertEquals(translation.id, values[postKey])
    }

    @Test
    fun `removed ASR ids reset the saved combination`() {
        for (removed in listOf("fun-asr-nano-2512", "zhipu", "openai", "qwen-mnn", "unknown")) {
            val values = mutableMapOf<String, Any>(asrKey to removed, postKey to translation.id)
            assertDefaultsPersist(values)
        }
    }

    @Test
    fun `removed translation resets the saved combination`() {
        val values = mutableMapOf<String, Any>(asrKey to zipformer.id, postKey to "hy-mt3-1.8b-i1-iq3-xs")
        assertDefaultsPersist(values)
    }

    @Test
    fun `legacy local and topology selections migrate to the current ASR key`() {
        val legacyOptions = listOf(
            mapOf("voice_input_local_model_option" to zipformer.id),
            mapOf("voice_input_recognition_mode" to "asr-only", "voice_input_asr_engine" to zipformer.id),
            mapOf("voice_input_recognition_mode" to "asr-correction", "voice_input_asr_engine" to zipformer.id)
        )
        for (old in legacyOptions) {
            val values = mutableMapOf<String, Any>().apply { putAll(old) }
            assertEquals(VoiceInputPreferences.Models(zipformer), select(values))
            assertEquals(zipformer.id, values[asrKey])
        }
    }

    @Test
    fun `legacy remote selections migrate to the default combination`() {
        assertDefaultsPersist(mutableMapOf(
            "voice_input_prefer_local" to false,
            "voice_input_local_model_option" to zipformer.id
        ))
        assertDefaultsPersist(mutableMapOf("voice_input_recognition_mode" to "audio-llm"))
        assertDefaultsPersist(mutableMapOf(
            "voice_input_recognition_mode" to "asr-only",
            "voice_input_asr_engine" to "zhipu"
        ))
    }

    private fun assertDefaultsPersist(values: MutableMap<String, Any>) {
        assertEquals(defaultModels, select(values))
        assertEquals(defaultModels.asr.id, values[asrKey])
        assertEquals(VoicePostProcessingModel.None, values[postKey])
    }

    private fun select(values: MutableMap<String, Any>): VoiceInputPreferences.Models {
        val updated = mutableMapOf<String, Any>()
        val editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) {
                proxy, method, args ->
            when (method.name) {
                "putString" -> proxy.also { updated[args[0] as String] = args[1] as String }
                "apply" -> values.putAll(updated)
                else -> error("Unexpected editor call: ${method.name}")
            }
        } as SharedPreferences.Editor
        val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) {
                _, method, args ->
            when (method.name) {
                "getString", "getBoolean" -> values[args[0] as String] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preference call: ${method.name}")
            }
        } as SharedPreferences
        return VoiceInputPreferences.selectedModels(prefs)
    }
}
