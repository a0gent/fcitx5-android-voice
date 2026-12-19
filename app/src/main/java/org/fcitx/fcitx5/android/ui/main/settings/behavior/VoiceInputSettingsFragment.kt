/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.text.format.Formatter
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelOption
import org.fcitx.fcitx5.android.input.voice.ModelKeepAliveService
import org.fcitx.fcitx5.android.input.voice.VoiceAsr
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.input.voice.VoiceLlmProvider
import org.fcitx.fcitx5.android.input.voice.VoiceRecognitionMode
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

class VoiceInputSettingsFragment : PaddingPreferenceFragment() {
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onStart() {
        super.onStart()
        preferenceManager.sharedPreferences?.let {
            it.registerOnSharedPreferenceChangeListener(listener)
            listener?.onSharedPreferenceChanged(it, VoiceInputPreferences.KeepModelReady)
        }
    }

    override fun onStop() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        super.onStop()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = requireContext()
        val initial = VoiceInputPreferences.recognitionConfig()
        val screen = preferenceManager.createPreferenceScreen(context)
        preferenceScreen = screen

        val mode = choice(R.string.voice_input_recognition_mode, VoiceInputPreferences.Mode,
            VoiceRecognitionMode.entries.map { it.id to it.label }, initial.mode.id)
        val llmOptions = VoiceLlmProvider.entries.map { it.id to it.label }
        val audioProvider = choice(R.string.voice_input_audio_provider, VoiceInputPreferences.AudioProvider,
            llmOptions, initial.audioProvider.id)
        val asr = choice(R.string.voice_input_asr_engine, VoiceInputPreferences.AsrEngine,
            VoiceAsr.entries.map { it.id to it.label }, initial.asr.id)
        val correction = choice(R.string.voice_input_text_provider, VoiceInputPreferences.TextProvider,
            llmOptions, initial.textProvider.id)
        val qwenFiles = Preference(context).apply {
            setTitle(R.string.voice_input_qwen_files)
            isIconSpaceReserved = false
        }
        val asrFiles = Preference(context).apply {
            setTitle(R.string.voice_input_asr_files)
            isIconSpaceReserved = false
        }
        val keepAlive = SwitchPreferenceCompat(context).apply {
            key = VoiceInputPreferences.KeepModelReady
            setTitle(R.string.voice_input_keep_model_ready)
            setDefaultValue(false)
            isIconSpaceReserved = false
        }
        val silence = silencePreference()
        val hotwords = EditTextPreference(context).apply {
            key = VoiceInputPreferences.Hotwords
            setTitle(R.string.voice_input_hotwords)
            setSummary(R.string.voice_input_hotwords_summary)
            isIconSpaceReserved = false
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                it.isSingleLine = false
            }
        }
        val openAIBase = textPreference(R.string.voice_input_openai_base_url, VoiceInputPreferences.OpenAIBaseUrl,
            VoiceInputPreferences.DefaultOpenAIBaseUrl, InputType.TYPE_TEXT_VARIATION_URI)
        val openAIKey = secretPreference(R.string.voice_input_openai_key, VoiceInputPreferences.OpenAIKey)
        val openAIAudio = textPreference(R.string.voice_input_openai_audio_model, VoiceInputPreferences.OpenAIAudioModel,
            VoiceInputPreferences.DefaultOpenAIAudioModel)
        val openAIText = textPreference(R.string.voice_input_openai_text_model, VoiceInputPreferences.OpenAITextModel,
            VoiceInputPreferences.DefaultOpenAITextModel)
        val zhipuKey = secretPreference(R.string.voice_input_zhipu_key, VoiceInputPreferences.ZhipuKey)
        listOf(
            mode, audioProvider, asr, correction, asrFiles, qwenFiles, keepAlive,
            openAIBase, openAIKey, openAIAudio, openAIText, zhipuKey, silence, hotwords
        ).forEach(screen::addPreference)

        var downloading: LocalVoiceModelOption? = null
        var downloadPercent = 0L
        var downloadFailure: Pair<LocalVoiceModelOption, String?>? = null

        fun updateFiles(row: Preference, model: LocalVoiceModelOption?) {
            row.isVisible = model != null
            if (model == null) return
            row.isEnabled = downloading == null
            row.summary = when {
                downloading == model -> context.getString(R.string.voice_input_model_downloading, downloadPercent)
                downloadFailure?.first == model -> context.getString(R.string.voice_input_model_download_failed, downloadFailure?.second)
                else -> localModelSummary(context, model)
            }
        }

        fun refresh() {
            val selected = VoiceInputPreferences.recognitionConfig()
            val qwen = LocalVoiceModelOption.Qwen.takeIf { it in selected.localModels }
            audioProvider.isVisible = selected.audioLlm != null
            asr.isVisible = selected.activeAsr != null
            correction.isVisible = selected.correction != null
            updateFiles(asrFiles, selected.activeAsr?.localModel)
            updateFiles(qwenFiles, qwen)
            keepAlive.isVisible = selected.localModels.isNotEmpty()
            keepAlive.isChecked = VoiceInputPreferences.keepModelReady()
            keepAlive.isEnabled = keepAlive.isChecked || selected.localModels.any(VoiceInputPreferences::isModelReady)
            keepAlive.setSummary(
                if (keepAlive.isEnabled) R.string.voice_input_keep_model_ready_summary
                else R.string.voice_input_keep_model_ready_unavailable
            )
            openAIBase.isVisible = selected.usesOpenAI
            openAIKey.isVisible = selected.usesOpenAI
            openAIAudio.isVisible = selected.audioLlm == VoiceLlmProvider.OpenAI
            openAIText.isVisible = selected.correction == VoiceLlmProvider.OpenAI
            zhipuKey.isVisible = selected.usesZhipu
            silence.isVisible = selected.usesSilenceInterval
            hotwords.isVisible = selected.usesHotwords
        }

        fun download(model: LocalVoiceModelOption) {
            if (model.isReady() || downloading != null || LocalVoiceModelDownloader.isUpdating(model)) return
            downloading = model
            downloadPercent = 0
            downloadFailure = null
            refresh()
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        var previousPercent = -1L
                        LocalVoiceModelDownloader.download(model) { downloaded, total ->
                            val percent = downloaded * 100 / total
                            if (percent != previousPercent) {
                                previousPercent = percent
                                withContext(Dispatchers.Main) {
                                    downloadPercent = percent
                                    refresh()
                                }
                            }
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    downloadFailure = model to failure.message
                } finally {
                    downloading = null
                    refresh()
                }
            }
        }

        asrFiles.setOnPreferenceClickListener {
            VoiceInputPreferences.recognitionConfig().activeAsr?.localModel?.let(::download)
            true
        }
        qwenFiles.setOnPreferenceClickListener {
            download(LocalVoiceModelOption.Qwen)
            true
        }
        keepAlive.setOnPreferenceChangeListener { _, value ->
            if (value == true) {
                VoiceInputPreferences.setKeepModelReady(true)
                ModelKeepAliveService.start(context)
            } else {
                ModelKeepAliveService.stop(context)
            }
            false
        }
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                VoiceInputPreferences.Mode, VoiceInputPreferences.AudioProvider,
                VoiceInputPreferences.AsrEngine, VoiceInputPreferences.TextProvider -> {
                    refresh()
                    ModelKeepAliveService.updateSelection(context)
                }
                VoiceInputPreferences.KeepModelReady -> refresh()
                VoiceInputPreferences.Hotwords -> {
                    if (VoiceInputPreferences.keepModelReady()) ModelKeepAliveService.start(context)
                }
            }
        }
        refresh()
    }

    private fun choice(title: Int, keyValue: String, options: List<Pair<String, Int>>, default: String) =
        ListPreference(requireContext()).apply {
            key = keyValue
            setTitle(title)
            entries = options.map { context.getString(it.second) }.toTypedArray()
            entryValues = options.map { it.first }.toTypedArray()
            setDefaultValue(default)
            summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            isIconSpaceReserved = false
        }

    private fun silencePreference() = ListPreference(requireContext()).apply {
        key = VoiceInputPreferences.SegmentSilence
        setTitle(R.string.voice_input_segment_silence)
        val options = VoiceInputPreferences.segmentSilenceOptionsMs
        entries = options.map { context.getString(R.string.voice_input_segment_silence_ms, it) }.toTypedArray()
        entryValues = options.map(Int::toString).toTypedArray()
        setDefaultValue(VoiceInputPreferences.segmentSilenceMs(null).toString())
        summaryProvider = Preference.SummaryProvider<ListPreference> {
            context.getString(R.string.voice_input_segment_silence_summary, VoiceInputPreferences.segmentSilenceMs(it.value))
        }
        isIconSpaceReserved = false
    }

    private fun localModelSummary(context: Context, model: LocalVoiceModelOption): String =
        if (model.isReady()) context.getString(R.string.voice_input_model_ready)
        else if (model == LocalVoiceModelOption.Qwen) context.getString(R.string.voice_input_model_download)
        else context.getString(
            R.string.voice_input_model_download_size,
            Formatter.formatFileSize(context, model.download.size)
        )

    private fun textPreference(title: Int, keyValue: String, default: String, variation: Int = 0) =
        EditTextPreference(requireContext()).apply {
            key = keyValue
            setTitle(title)
            setDefaultValue(default)
            isIconSpaceReserved = false
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { it.text.orEmpty().trim().ifEmpty { default } }
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or variation
                it.isSingleLine = true
            }
        }

    private fun secretPreference(title: Int, keyValue: String) =
        EditTextPreference(requireContext()).apply {
            key = keyValue
            setTitle(title)
            isIconSpaceReserved = false
            summaryProvider = Preference.SummaryProvider<EditTextPreference> {
                context.getString(if (it.text.isNullOrBlank()) R.string.voice_input_key_missing else R.string.voice_input_key_saved)
            }
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                it.isSingleLine = true
            }
        }
}
