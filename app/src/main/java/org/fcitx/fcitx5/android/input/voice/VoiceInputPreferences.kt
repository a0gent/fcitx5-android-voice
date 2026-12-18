/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.utils.appContext

object VoiceInputPreferences {
    const val PreferLocal = "voice_input_prefer_local"
    const val LocalModel = "voice_input_local_model_option"
    const val KeepModelReady = "voice_input_keep_model_ready"
    const val OpenAIKey = "voice_input_openai_key"
    const val ZhipuKey = "voice_input_zhipu_key"
    const val Hotwords = "voice_input_hotwords"
    internal const val SegmentSilence = "voice_input_segment_silence_ms"
    private const val DefaultSegmentSilenceMs = 800
    internal val segmentSilenceOptionsMs = listOf(500, DefaultSegmentSilenceMs, 1200, 1500, 2000)

    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(appContext)

    fun preferLocal() = preferences.getBoolean(PreferLocal, true)

    fun keepModelReady() = preferences.getBoolean(KeepModelReady, false)

    internal fun segmentSilenceMs() = segmentSilenceMs(preferences.getString(SegmentSilence, null))

    internal fun segmentSilenceMs(value: String?): Int =
        value?.toIntOrNull()?.takeIf { it in segmentSilenceOptionsMs } ?: DefaultSegmentSilenceMs

    fun setKeepModelReady(value: Boolean) {
        preferences.edit().putBoolean(KeepModelReady, value).apply()
    }

    fun openAIKey() = preferences.getString(OpenAIKey, "").orEmpty().trim()

    fun zhipuKey() = preferences.getString(ZhipuKey, "").orEmpty().trim()

    internal fun localModel() = LocalVoiceModelOption.fromId(preferences.getString(LocalModel, null))

    internal fun readyLocalModel() = if (preferLocal()) {
        localModel().takeIf { !LocalVoiceModelDownloader.isUpdating(it) && it.isReady() }
    } else null

    fun isAvailable() = readyLocalModel() != null || hasRemoteKey()

    internal fun hasRemoteKey() =
        if (VoiceTranscriptionClient.isCurrentTimeZoneChina()) zhipuKey().isNotEmpty()
        else openAIKey().isNotEmpty()

    fun hotwords(): List<String> = preferences.getString(Hotwords, "").orEmpty()
        .split(',', '\n')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .take(100)
}
