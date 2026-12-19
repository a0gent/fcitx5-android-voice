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
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.DownloadableVoiceModel
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelOption
import org.fcitx.fcitx5.android.input.voice.ModelKeepAliveService
import org.fcitx.fcitx5.android.input.voice.VoiceEngine
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.input.voice.VoicePostProcessingModel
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
        val initial = VoiceInputPreferences.selectedAsr()
        val screen = preferenceManager.createPreferenceScreen(context)
        preferenceScreen = screen

        val asrStage = PreferenceCategory(context).apply { setTitle(R.string.voice_input_asr_stage) }
        val postStage = PreferenceCategory(context).apply { setTitle(R.string.voice_input_post_stage) }
        screen.addPreference(asrStage)
        screen.addPreference(postStage)

        val engine = ListPreference(context).apply {
            key = VoiceInputPreferences.AsrModel
            setTitle(R.string.voice_input_engine)
            entries = VoiceEngine.entries.map { context.getString(it.label) }.toTypedArray()
            entryValues = VoiceEngine.entries.map { it.id }.toTypedArray()
            setDefaultValue(initial.id)
            summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
            isIconSpaceReserved = false
        }
        val modelFiles = Preference(context).apply {
            setTitle(R.string.voice_input_local_model_files)
            isIconSpaceReserved = false
        }
        val postModel = ListPreference(context).apply {
            key = VoiceInputPreferences.PostProcessingModel
            setTitle(R.string.voice_input_post_model)
            entries = (listOf(context.getString(R.string.voice_input_post_model_none)) +
                VoicePostProcessingModel.entries.map { context.getString(it.label) }).toTypedArray()
            entryValues = (listOf(VoicePostProcessingModel.None) +
                VoicePostProcessingModel.entries.map { it.id }).toTypedArray()
            setDefaultValue(VoicePostProcessingModel.None)
            summaryProvider = Preference.SummaryProvider<ListPreference> {
                val model = VoicePostProcessingModel.fromId(it.value)
                if (model == null) context.getString(R.string.voice_input_post_model_none)
                else context.getString(R.string.voice_input_post_model_summary, context.getString(model.label))
            }
            isIconSpaceReserved = false
        }
        val postFiles = Preference(context).apply {
            setTitle(R.string.voice_input_local_model_files)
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
        val zhipuKey = secretPreference(R.string.voice_input_zhipu_key, VoiceInputPreferences.ZhipuKey)
        val qwenPrompt = promptPreference(VoiceInputPreferences.QwenPrompt)
        val openAIPrompt = promptPreference(VoiceInputPreferences.OpenAIPrompt)
        listOf(
            engine, modelFiles, keepAlive,
            openAIBase, openAIKey, openAIAudio, zhipuKey, qwenPrompt, openAIPrompt, silence, hotwords
        ).forEach(asrStage::addPreference)
        listOf(postModel, postFiles).forEach(postStage::addPreference)

        var downloading: DownloadableVoiceModel? = null
        var downloadPercent = 0L
        var downloadFailure: Pair<DownloadableVoiceModel, String?>? = null

        fun refreshModelFiles(files: Preference, model: DownloadableVoiceModel?) {
            files.isVisible = model != null
            if (model == null) return
            files.isEnabled = downloading == null && !LocalVoiceModelDownloader.isUpdating(model)
            files.summary = when {
                downloading == model -> context.getString(R.string.voice_input_model_downloading, downloadPercent)
                downloadFailure?.first == model ->
                    context.getString(R.string.voice_input_model_download_failed, downloadFailure?.second)
                else -> localModelSummary(context, model)
            }
        }

        fun refresh() {
            val selected = VoiceInputPreferences.selectedAsr()
            val localModel = selected.localModel
            refreshModelFiles(modelFiles, localModel)
            refreshModelFiles(postFiles, VoiceInputPreferences.selectedPostProcessor())
            keepAlive.isVisible = localModel != null
            keepAlive.isChecked = VoiceInputPreferences.keepModelReady()
            keepAlive.isEnabled = keepAlive.isChecked ||
                (localModel != null && VoiceInputPreferences.isModelReady(localModel))
            keepAlive.setSummary(
                if (keepAlive.isEnabled) R.string.voice_input_keep_model_ready_summary
                else R.string.voice_input_keep_model_ready_unavailable
            )
            val usesOpenAI = selected == VoiceEngine.OpenAI
            openAIBase.isVisible = usesOpenAI
            openAIKey.isVisible = usesOpenAI
            openAIAudio.isVisible = usesOpenAI
            openAIPrompt.isVisible = usesOpenAI
            zhipuKey.isVisible = selected == VoiceEngine.Zhipu
            qwenPrompt.isVisible = selected == VoiceEngine.Qwen
            silence.isVisible = selected.usesSilenceInterval
            hotwords.isVisible = selected.usesHotwords
        }

        fun download(model: DownloadableVoiceModel) {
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

        modelFiles.setOnPreferenceClickListener {
            VoiceInputPreferences.selectedAsr().localModel?.let(::download)
            true
        }
        postFiles.setOnPreferenceClickListener {
            VoiceInputPreferences.selectedPostProcessor()?.let(::download)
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
                VoiceInputPreferences.AsrModel -> {
                    refresh()
                    ModelKeepAliveService.updateSelection(context)
                }
                VoiceInputPreferences.KeepModelReady, VoiceInputPreferences.PostProcessingModel -> refresh()
                VoiceInputPreferences.Hotwords, VoiceInputPreferences.QwenPrompt -> {
                    if (VoiceInputPreferences.keepModelReady()) ModelKeepAliveService.start(context)
                }
            }
        }
        refresh()
    }

    private fun promptPreference(keyValue: String) = EditTextPreference(requireContext()).apply {
        key = keyValue
        setTitle(R.string.voice_input_transcription_prompt)
        setSummary(R.string.voice_input_transcription_prompt_summary)
        isIconSpaceReserved = false
        setOnBindEditTextListener {
            it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            it.isSingleLine = false
        }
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

    private fun localModelSummary(context: Context, model: DownloadableVoiceModel): String =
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
