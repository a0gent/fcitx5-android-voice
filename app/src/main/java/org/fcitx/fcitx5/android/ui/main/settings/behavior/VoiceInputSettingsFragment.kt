/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.SharedPreferences
import android.os.Bundle
import android.text.InputType
import android.text.format.Formatter
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelOption
import org.fcitx.fcitx5.android.input.voice.ModelKeepAliveService
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

class VoiceInputSettingsFragment : PaddingPreferenceFragment() {
    private var voiceSettingsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onStart() {
        super.onStart()
        voiceSettingsListener?.let { listener ->
            preferenceManager.sharedPreferences?.let {
                it.registerOnSharedPreferenceChangeListener(listener)
                listener.onSharedPreferenceChanged(it, VoiceInputPreferences.KeepModelReady)
            }
        }
    }

    override fun onStop() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(voiceSettingsListener)
        super.onStop()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).also { screen ->
            createPreferences(screen)
        }
    }

    private fun createPreferences(screen: PreferenceScreen) {
        val context = screen.context
        val preferLocal = SwitchPreferenceCompat(context).apply {
            key = VoiceInputPreferences.PreferLocal
            setTitle(R.string.voice_input_prefer_local)
            setSummary(R.string.voice_input_prefer_local_summary)
            setDefaultValue(true)
            isIconSpaceReserved = false
        }
        val selector = ListPreference(context).apply {
            key = VoiceInputPreferences.LocalModel
            setTitle(R.string.voice_input_local_model)
            entries = LocalVoiceModelOption.entries.map { context.getString(it.label) }.toTypedArray()
            entryValues = LocalVoiceModelOption.entries.map { it.id }.toTypedArray()
            setDefaultValue(LocalVoiceModelOption.Qwen.id)
            summaryProvider = Preference.SummaryProvider<ListPreference> {
                context.getString(LocalVoiceModelOption.fromId(it.value).label)
            }
            isIconSpaceReserved = false
        }
        val download = Preference(context).apply {
            setTitle(R.string.voice_input_model_files)
            isIconSpaceReserved = false
        }
        val keepAlive = SwitchPreferenceCompat(context).apply {
            key = VoiceInputPreferences.KeepModelReady
            setTitle(R.string.voice_input_keep_model_ready)
            setDefaultValue(false)
            isIconSpaceReserved = false
            setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true) {
                    VoiceInputPreferences.setKeepModelReady(true)
                    ModelKeepAliveService.start(context)
                } else {
                    ModelKeepAliveService.stop(context)
                }
                false
            }
        }
        fun refresh() {
            download.summary = localModelSummary(VoiceInputPreferences.localModel())
            keepAlive.isEnabled = VoiceInputPreferences.readyLocalModel() != null
            keepAlive.setSummary(
                if (keepAlive.isEnabled) R.string.voice_input_keep_model_ready_summary
                else R.string.voice_input_keep_model_ready_unavailable
            )
        }
        voiceSettingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                VoiceInputPreferences.KeepModelReady -> {
                    keepAlive.isChecked = VoiceInputPreferences.keepModelReady()
                    refresh()
                }
                VoiceInputPreferences.Hotwords -> {
                    if (ModelKeepAliveService.isKeepingReady(LocalVoiceModelOption.FunAsrNano)) {
                        ModelKeepAliveService.start(context)
                    }
                }
            }
        }
        screen.addPreference(preferLocal)
        screen.addPreference(selector)
        screen.addPreference(download)
        screen.addPreference(keepAlive)
        refresh()
        preferLocal.setOnPreferenceChangeListener { _, value ->
            preferLocal.isChecked = value == true
            refresh()
            ModelKeepAliveService.updateSelection(context)
            false
        }
        selector.setOnPreferenceChangeListener { _, value ->
            selector.value = value as String
            refresh()
            ModelKeepAliveService.updateSelection(context)
            false
        }
        download.setOnPreferenceClickListener {
            val model = VoiceInputPreferences.localModel()
            if (!model.isReady()) {
                download.isEnabled = false
                selector.isEnabled = false
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            var previousPercent = -1L
                            LocalVoiceModelDownloader.download(model) { downloaded, total ->
                                val percent = downloaded * 100 / total
                                if (percent != previousPercent) {
                                    previousPercent = percent
                                    withContext(Dispatchers.Main) {
                                        download.summary = context.getString(
                                            R.string.voice_input_model_downloading, percent
                                        )
                                    }
                                }
                            }
                        }
                        refresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        refresh()
                        download.summary = context.getString(
                            R.string.voice_input_model_download_failed, failure.message
                        )
                    } finally {
                        download.isEnabled = true
                        selector.isEnabled = true
                    }
                }
            }
            true
        }
        screen.addPreference(ListPreference(context).apply {
            key = VoiceInputPreferences.SegmentSilence
            setTitle(R.string.voice_input_segment_silence)
            val options = VoiceInputPreferences.segmentSilenceOptionsMs
            entries = options.map { context.getString(R.string.voice_input_segment_silence_ms, it) }.toTypedArray()
            entryValues = options.map(Int::toString).toTypedArray()
            setDefaultValue(VoiceInputPreferences.segmentSilenceMs(null).toString())
            summaryProvider = Preference.SummaryProvider<ListPreference> {
                context.getString(
                    R.string.voice_input_segment_silence_summary,
                    VoiceInputPreferences.segmentSilenceMs(it.value)
                )
            }
            isIconSpaceReserved = false
        })
        screen.addPreference(secretPreference(R.string.voice_input_openai_key, VoiceInputPreferences.OpenAIKey))
        screen.addPreference(secretPreference(R.string.voice_input_zhipu_key, VoiceInputPreferences.ZhipuKey))
        screen.addPreference(EditTextPreference(context).apply {
            key = VoiceInputPreferences.Hotwords
            title = context.getString(R.string.voice_input_hotwords)
            summary = context.getString(R.string.voice_input_hotwords_summary)
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                it.isSingleLine = false
            }
        })
    }

    private fun localModelSummary(model: LocalVoiceModelOption): String =
        if (model.isReady()) getString(R.string.voice_input_model_ready)
        else if (model == LocalVoiceModelOption.Qwen) getString(R.string.voice_input_model_download)
        else getString(
            R.string.voice_input_model_download_size,
            Formatter.formatFileSize(requireContext(), model.download.size)
        )

    private fun secretPreference(title: Int, keyValue: String) =
        EditTextPreference(requireContext()).apply {
            key = keyValue
            setTitle(title)
            isIconSpaceReserved = false
            isSingleLineTitle = false
            summaryProvider = Preference.SummaryProvider<EditTextPreference> { preference ->
                if (preference.text.isNullOrBlank()) getString(R.string.voice_input_key_missing)
                else getString(R.string.voice_input_key_saved)
            }
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                it.isSingleLine = true
            }
        }
}
