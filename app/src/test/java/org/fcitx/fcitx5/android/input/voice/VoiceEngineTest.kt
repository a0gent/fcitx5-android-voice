/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.input.keyboard.SpaceLongPressBehavior
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class VoiceEngineTest {
    private val asrKey = VoiceInputPreferences.AsrModel
    private val postKey = VoiceInputPreferences.PostProcessingModel

    @Test
    fun dictationRequiresTheVoiceShortcutMicrophoneAndAsrOnly() {
        for (space in SpaceLongPressBehavior.entries) {
            for (microphone in listOf(false, true)) {
                for (asr in listOf(false, true)) {
                    assertEquals(
                        microphone && asr && space == SpaceLongPressBehavior.VoiceInput,
                        VoiceInputPreferences.isReadyForDictation(microphone, asr, space)
                    )
                }
            }
        }
    }

    @Test
    fun freshInstallSelectsSenseVoiceAndHyMt() {
        assertEquals(listOf("sense-voice-small-int8"), LocalVoiceModelOption.entries.map { it.id })
        assertEquals("hy-mt3-1.8b-q4-k-m", VoicePostProcessingModel.entries.first().id)
        val values = mutableMapOf<String, Any>()
        assertEquals(VoicePostProcessingModel.HyMtQ4, select(values).postProcessor)
        assertEquals("sense-voice-small-int8", values[asrKey])
        assertEquals("hy-mt3-1.8b-q4-k-m", values[postKey])
    }

    @Test
    fun obsoleteRecognizerNeverResetsTranslationOrOptOut() {
        assertEquals("voice_input_post_processing_model", postKey)
        for (asr in listOf("zipformer-zh-en", "unknown", "sense-voice-small-int8")) {
            for (choice in VoicePostProcessingModel.entries + listOf(null)) {
                val id = choice?.id ?: "none"
                val values = mutableMapOf<String, Any>(asrKey to asr, postKey to id)
                val migrated = select(values)
                assertEquals(LocalVoiceModelOption.SenseVoiceSmall, migrated.asr)
                assertEquals(choice, migrated.postProcessor)
                assertEquals("sense-voice-small-int8", values[asrKey])
                assertEquals(id, values[postKey])
                assertEquals(migrated, select(values))
            }
        }
    }

    @Test
    fun missingAsrAndObsoleteTranslationMigrateIndependently() {
        val legacy = mutableMapOf<String, Any>("voice_input_recognition_mode" to "asr-only",
            "voice_input_asr_engine" to "removed", postKey to "none")
        assertEquals(null, select(legacy).postProcessor)
        assertEquals("sense-voice-small-int8", legacy[asrKey])
        legacy[postKey] = "hy-mt3-1.8b-i1-iq3-xs"
        assertEquals(VoicePostProcessingModel.HyMtQ4, select(legacy).postProcessor)
        assertEquals("hy-mt3-1.8b-q4-k-m", legacy[postKey])
    }

    @Test
    fun unavailableTranslationIsSilentAndDoesNotChangeTheSelection() {
        val models = VoiceInputPreferences.Models()
        val transcript = "今天天气怎么样？"
        runBlocking {
            VoicePostProcessor(models.readyTranslation { false }, "en", { error("unexpected failure") }).use {
                assertEquals(transcript, it.process(transcript, "zh") { error("unexpected preview") })
            }
        }
        assertEquals(VoicePostProcessingModel.HyMtQ4, models.readyTranslation { true })
        val disabled = VoiceInputPreferences.Models(postProcessor = null)
        assertEquals(null, disabled.readyTranslation { error("no files to check") })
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
