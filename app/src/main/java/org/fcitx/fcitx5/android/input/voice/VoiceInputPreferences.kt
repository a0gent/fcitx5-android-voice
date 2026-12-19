/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.utils.appContext
import java.util.TimeZone

object VoiceInputPreferences {
    internal const val Mode = "voice_input_recognition_mode"
    internal const val AudioProvider = "voice_input_audio_provider"
    internal const val AsrEngine = "voice_input_asr_engine"
    const val KeepModelReady = "voice_input_keep_model_ready"
    const val OpenAIKey = "voice_input_openai_key"
    internal const val OpenAIBaseUrl = "voice_input_openai_base_url"
    internal const val OpenAIAudioModel = "voice_input_openai_audio_model"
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
    internal fun recognitionConfig(): VoiceRecognitionConfig {
        val prefs = preferences
        if (!prefs.contains(Mode)) {
            val legacyModel = LocalVoiceModelOption.fromId(prefs.getString(LegacyLocalModel, null))
            val preferLocal = prefs.getBoolean(LegacyPreferLocal, true)
            val useZhipu = TimeZone.getDefault().id in chinaTimeZones
            val remoteKey = if (useZhipu) zhipuKey() else openAIKey()
            // Preserve a working legacy fallback once, then keep the selected route explicit.
            val useLocal = preferLocal && (remoteKey.isEmpty() || legacyModel.isReady())
            val migrated = VoiceRecognitionConfig.fromLegacy(useLocal, legacyModel, useZhipu)
            prefs.edit().putString(Mode, migrated.mode.id)
                .putString(AudioProvider, migrated.audioProvider.id)
                .putString(AsrEngine, migrated.asr.id)
                .apply()
            return migrated
        }
        val savedMode = prefs.getString(Mode, null)
        val mode = VoiceRecognitionMode.fromId(savedMode)
        if (savedMode != mode.id) prefs.edit().putString(Mode, mode.id).apply()
        return VoiceRecognitionConfig(
            mode = mode,
            audioProvider = llmProvider(prefs.getString(AudioProvider, null)),
            asr = VoiceAsr.entries.firstOrNull { it.id == prefs.getString(AsrEngine, null) } ?: VoiceAsr.SenseVoiceSmall
        )
    }

    private fun llmProvider(id: String?) = VoiceLlmProvider.entries.firstOrNull { it.id == id } ?: VoiceLlmProvider.Local

    fun keepModelReady() = preferences.getBoolean(KeepModelReady, false)

    internal fun segmentSilenceMs() = segmentSilenceMs(preferences.getString(SegmentSilence, null))

    internal fun segmentSilenceMs(value: String?): Int =
        value?.toIntOrNull()?.takeIf { it in segmentSilenceOptionsMs } ?: DefaultSegmentSilenceMs

    fun setKeepModelReady(value: Boolean) {
        preferences.edit().putBoolean(KeepModelReady, value).apply()
    }

    internal fun openAIConfig() = OpenAIVoiceConfig(
        setting(OpenAIBaseUrl, DefaultOpenAIBaseUrl), openAIKey(),
        setting(OpenAIAudioModel, DefaultOpenAIAudioModel)
    )

    private fun setting(key: String, default: String) =
        preferences.getString(key, null).orEmpty().trim().ifEmpty { default }

    internal fun openAIKey() = setting(OpenAIKey, "")

    internal fun zhipuKey() = setting(ZhipuKey, "")

    internal fun readyLocalModel() = recognitionConfig().captureModel?.takeIf(::isModelReady)

    internal fun isModelReady(model: LocalVoiceModelOption) =
        !LocalVoiceModelDownloader.isUpdating(model) && model.isReady()

    fun isAvailable() = recognitionConfig().let {
        (!it.usesOpenAI || openAIKey().isNotEmpty()) && (!it.usesZhipu || zhipuKey().isNotEmpty()) &&
            (it.captureModel?.let(::isModelReady) ?: true)
    }

    fun hotwords(): List<String> = preferences.getString(Hotwords, "").orEmpty()
        .split(',', '\n')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .take(100)
}
