/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.utils.appContext
import java.util.TimeZone

object VoiceInputPreferences {
    internal const val AsrModel = "voice_input_engine"
    internal const val PostProcessingModel = "voice_input_post_processing_model"
    private const val LegacyMode = "voice_input_recognition_mode"
    private const val LegacyAudioProvider = "voice_input_audio_provider"
    private const val LegacyAsrEngine = "voice_input_asr_engine"
    const val KeepModelReady = "voice_input_keep_model_ready"
    const val OpenAIKey = "voice_input_openai_key"
    internal const val OpenAIBaseUrl = "voice_input_openai_base_url"
    internal const val OpenAIAudioModel = "voice_input_openai_audio_model"
    internal const val OpenAIPrompt = "voice_input_openai_prompt"
    const val ZhipuKey = "voice_input_zhipu_key"
    const val Hotwords = "voice_input_hotwords"
    internal const val SegmentSilence = "voice_input_segment_silence_ms"

    internal const val DefaultOpenAIBaseUrl = "https://api.openai.com/v1"
    internal const val DefaultOpenAIAudioModel = "gpt-audio-1.5"
    private const val LegacyPreferLocal = "voice_input_prefer_local"
    private const val LegacyLocalModel = "voice_input_local_model_option"
    private const val DefaultSegmentSilenceMs = 800
    internal val segmentSilenceOptionsMs = listOf(500, DefaultSegmentSilenceMs, 1200, 1500, 2000)
    private val chinaTimeZones = setOf("Asia/Shanghai", "Asia/Chongqing", "Asia/Harbin", "Asia/Urumqi", "Asia/Kashgar", "PRC")

    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(appContext)

    @Synchronized
    internal fun selectedAsr(): VoiceEngine {
        val prefs = preferences
        val savedEngine = prefs.getString(AsrModel, null)
        VoiceEngine.fromId(savedEngine)?.let { return it }
        val selected = when {
            savedEngine != null -> VoiceEngine.SenseVoiceSmall
            prefs.contains(LegacyMode) -> VoiceEngine.fromTopology(
                prefs.getString(LegacyMode, null),
                prefs.getString(LegacyAudioProvider, null),
                prefs.getString(LegacyAsrEngine, null)
            )
            else -> {
                val savedLocalModel = prefs.getString(LegacyLocalModel, null)
                val localModel = LocalVoiceModelOption.fromId(savedLocalModel)
                val useZhipu = TimeZone.getDefault().id in chinaTimeZones
                val remoteKey = if (useZhipu) zhipuKey() else openAIKey()
                val modelReady = localModel.isReady()
                if (prefs.contains(LegacyPreferLocal) || prefs.contains(LegacyLocalModel) || modelReady || remoteKey.isNotEmpty()) {
                    val preferLocal = prefs.getBoolean(LegacyPreferLocal, true)
                    // Fall back to the default local engine if the saved local engine was removed.
                    val missingEngine = savedLocalModel != null && savedLocalModel != localModel.id
                    val useLocal = preferLocal && (remoteKey.isEmpty() || modelReady || missingEngine)
                    VoiceEngine.fromLegacy(useLocal, localModel, useZhipu)
                } else {
                    VoiceEngine.SenseVoiceSmall
                }
            }
        }
        prefs.edit().putString(AsrModel, selected.id).apply()
        return selected
    }

    internal fun selectedPostProcessor() =
        VoicePostProcessingModel.fromId(preferences.getString(PostProcessingModel, null))

    fun keepModelReady() = preferences.getBoolean(KeepModelReady, false)

    internal fun segmentSilenceMs() = segmentSilenceMs(preferences.getString(SegmentSilence, null))

    internal fun segmentSilenceMs(value: String?): Int =
        value?.toIntOrNull()?.takeIf { it in segmentSilenceOptionsMs } ?: DefaultSegmentSilenceMs

    fun setKeepModelReady(value: Boolean) {
        preferences.edit().putBoolean(KeepModelReady, value).apply()
    }

    internal fun openAIConfig() = OpenAIVoiceConfig(
        setting(OpenAIBaseUrl, DefaultOpenAIBaseUrl), openAIKey(),
        setting(OpenAIAudioModel, DefaultOpenAIAudioModel), setting(OpenAIPrompt, "")
    )

    private fun setting(key: String, default: String) =
        preferences.getString(key, null).orEmpty().trim().ifEmpty { default }

    internal fun openAIKey() = setting(OpenAIKey, "")

    internal fun zhipuKey() = setting(ZhipuKey, "")

    internal fun readyLocalModel() = selectedAsr().localModel?.takeIf(::isModelReady)

    internal fun isModelReady(model: DownloadableVoiceModel) =
        !LocalVoiceModelDownloader.isUpdating(model) && model.isReady()

    fun isAvailable() = when (val engine = selectedAsr()) {
        VoiceEngine.OpenAI -> openAIKey().isNotEmpty()
        VoiceEngine.Zhipu -> zhipuKey().isNotEmpty()
        else -> engine.localModel?.let(::isModelReady) == true
    }

    fun hotwords(): List<String> = preferences.getString(Hotwords, "").orEmpty()
        .split(',', '\n')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .take(100)
}
