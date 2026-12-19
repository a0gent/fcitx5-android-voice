/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.utils.appContext

object VoiceInputPreferences {
    internal const val AsrModel = "voice_input_engine"
    internal const val PostProcessingModel = "voice_input_post_processing_model"
    const val KeepModelReady = "voice_input_keep_model_ready"
    internal const val SegmentSilence = "voice_input_segment_silence_ms"

    private const val LegacyMode = "voice_input_recognition_mode"
    private const val LegacyAsrEngine = "voice_input_asr_engine"
    private const val LegacyPreferLocal = "voice_input_prefer_local"
    private const val LegacyLocalModel = "voice_input_local_model_option"
    private const val DefaultSegmentSilenceMs = 800
    internal val segmentSilenceOptionsMs = listOf(500, DefaultSegmentSilenceMs, 1200, 1500, 2000)

    internal data class Models(
        val asr: LocalVoiceModelOption = LocalVoiceModelOption.SenseVoiceSmall,
        val postProcessor: VoicePostProcessingModel? = null
    )

    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(appContext)

    internal fun selectedModels() = selectedModels(preferences)

    @Synchronized
    internal fun selectedModels(prefs: SharedPreferences): Models {
        val savedAsr = prefs.getString(AsrModel, null)
        val savedPost = prefs.getString(PostProcessingModel, null)
        val asrId = savedAsr ?: when (val mode = prefs.getString(LegacyMode, null)) {
            "asr-only", "asr-correction" -> prefs.getString(LegacyAsrEngine, null)
            null -> if (prefs.getBoolean(LegacyPreferLocal, true)) {
                prefs.getString(LegacyLocalModel, null)
            } else {
                ""
            }
            else -> mode
        }

        val asr = LocalVoiceModelOption.fromId(asrId)
        val post = VoicePostProcessingModel.fromId(savedPost)
        val models = if ((asrId != null && asr == null) ||
            (savedPost != null && savedPost != VoicePostProcessingModel.None && post == null)
        ) {
            Models()
        } else {
            Models(asr ?: LocalVoiceModelOption.SenseVoiceSmall, post)
        }

        val postId = models.postProcessor?.id ?: VoicePostProcessingModel.None
        if (savedAsr != models.asr.id || savedPost != postId) {
            prefs.edit().putString(AsrModel, models.asr.id).putString(PostProcessingModel, postId).apply()
        }
        return models
    }

    internal fun selectedAsr() = selectedModels().asr

    internal fun selectedPostProcessor() = selectedModels().postProcessor

    fun keepModelReady() = preferences.getBoolean(KeepModelReady, false)

    internal fun segmentSilenceMs() = segmentSilenceMs(preferences.getString(SegmentSilence, null))

    internal fun segmentSilenceMs(value: String?): Int =
        value?.toIntOrNull()?.takeIf { it in segmentSilenceOptionsMs } ?: DefaultSegmentSilenceMs

    fun setKeepModelReady(value: Boolean) {
        preferences.edit().putBoolean(KeepModelReady, value).apply()
    }

    internal fun readyLocalModel() = selectedAsr().takeIf(::isModelReady)

    internal fun isModelReady(model: DownloadableVoiceModel) =
        !LocalVoiceModelDownloader.isUpdating(model) && model.isReady()

    fun isAvailable() = isModelReady(selectedAsr())
}
