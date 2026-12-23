/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.input.keyboard.SpaceLongPressBehavior
import org.fcitx.fcitx5.android.utils.appContext

object VoiceInputPreferences {
    internal const val AsrModel = "voice_input_engine"
    internal const val PostProcessingModel = "voice_input_post_processing_model"
    const val KeepModelReady = "voice_input_keep_model_ready"
    internal const val SegmentSilence = "voice_input_segment_silence_ms"

    private const val DefaultSegmentSilenceMs = 800
    internal val segmentSilenceOptionsMs = listOf(500, DefaultSegmentSilenceMs, 1200, 1500, 2000)

    internal data class Models(
        val asr: LocalVoiceModelOption = LocalVoiceModelOption.SenseVoiceSmall,
        val postProcessor: VoicePostProcessingModel? = VoicePostProcessingModel.Default
    ) {
        fun readyTranslation(isReady: (VoicePostProcessingModel) -> Boolean = VoiceInputPreferences::isModelReady) =
            postProcessor?.takeIf(isReady)
    }

    private val preferences
        get() = PreferenceManager.getDefaultSharedPreferences(appContext)

    internal fun selectedModels() = selectedModels(preferences)

    @Synchronized
    internal fun selectedModels(prefs: SharedPreferences): Models {
        val savedAsr = prefs.getString(AsrModel, null)
        val savedPost = prefs.getString(PostProcessingModel, null)
        // All old ASR choices converge on SenseVoice. Migrate translation independently
        // so an obsolete recognizer cannot reset a saved model or an explicit opt-out.
        val translation = when (savedPost) {
            VoicePostProcessingModel.None -> null
            else -> VoicePostProcessingModel.fromId(savedPost) ?: VoicePostProcessingModel.Default
        }
        val models = Models(postProcessor = translation)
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

    internal fun isReadyForDictation(canRecord: Boolean, asrReady: Boolean, space: SpaceLongPressBehavior) =
        canRecord && asrReady && space == SpaceLongPressBehavior.VoiceInput

    fun isAvailable() = isModelReady(selectedAsr())
}
