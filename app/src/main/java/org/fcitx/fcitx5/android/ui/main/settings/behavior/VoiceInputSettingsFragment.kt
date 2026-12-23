/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.SharedPreferences
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.ContextThemeWrapper
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import app.localmodel.kit.download.DownloadState
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.keyboard.SpaceLongPressBehavior
import org.fcitx.fcitx5.android.input.voice.DownloadableVoiceModel
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.ModelKeepAliveService
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.input.voice.VoiceModelStatus
import org.fcitx.fcitx5.android.input.voice.VoicePostProcessingModel
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.voice.VoiceCardPreference
import org.fcitx.fcitx5.android.ui.voice.VoicePermissions
import org.fcitx.fcitx5.android.ui.voice.actionLabel
import org.fcitx.fcitx5.android.ui.voice.description
import org.fcitx.fcitx5.android.ui.voice.observeVoiceDownloads
import org.fcitx.fcitx5.android.ui.voice.performAction
import org.fcitx.fcitx5.android.ui.voice.removeModel

class VoiceInputSettingsFragment : PaddingPreferenceFragment() {
    private val spaceKey = AppPrefs.getInstance().keyboard.spaceKeyLongPressBehavior
    private var refresh: () -> Unit = {}
    private val permissions = VoicePermissions(this) { refresh() }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            VoiceInputPreferences.KeepModelReady, VoiceInputPreferences.PostProcessingModel, spaceKey.key -> refresh()
        }
    }

    // Preference rows are inflated with the RecyclerView's context.
    override fun onCreateRecyclerView(inflater: LayoutInflater, parent: ViewGroup, savedInstanceState: Bundle?) =
        super.onCreateRecyclerView(inflater.cloneInContext(preferenceScreen.context), parent, savedInstanceState)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        observeVoiceDownloads { refresh() }
    }

    override fun onResume() {
        super.onResume()
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }

    override fun onPause() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(listener)
        super.onPause()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = ContextThemeWrapper(requireContext(), R.style.Theme_QingyuSetup)
        // Migrate before ListPreference reads or persists a default.
        val asr = VoiceInputPreferences.selectedAsr()
        val screen = preferenceManager.createPreferenceScreen(context)
        preferenceScreen = screen
        fun category(label: Int) = PreferenceCategory(context).apply {
            setTitle(label)
            screen.addPreference(this)
        }

        fun card(label: Int, icon: Int) = VoiceCardPreference(context).apply {
            setTitle(label)
            setIcon(icon)
        }

        val header = Preference(context).apply {
            layoutResource = R.layout.voice_settings_header
            setTitle(R.string.voice_settings_header_title)
            isSelectable = false
            screen.addPreference(this)
        }
        val speech = category(R.string.voice_input_asr_stage)
        val microphone = card(R.string.voice_microphone, R.drawable.ic_baseline_keyboard_voice_24).apply {
            setOnPreferenceClickListener {
                permissions.requestMicrophone()
                true
            }
        }
        val shortcut = card(R.string.voice_space_disabled, R.drawable.ic_baseline_keyboard_24).apply {
            show(null, R.string.voice_space_restore)
            setOnPreferenceClickListener {
                spaceKey.setValue(SpaceLongPressBehavior.VoiceInput)
                true
            }
        }
        val engine = card(asr.label, R.drawable.ic_baseline_keyboard_voice_24)
        val keepAlive = SwitchPreferenceCompat(context).apply {
            key = VoiceInputPreferences.KeepModelReady
            setTitle(R.string.voice_input_keep_model_ready)
            setDefaultValue(false)
            isIconSpaceReserved = false
            setOnPreferenceChangeListener { _, value ->
                if (value == true) {
                    VoiceInputPreferences.setKeepModelReady(true)
                    ModelKeepAliveService.start(context)
                } else {
                    ModelKeepAliveService.stop(context)
                }
                false
            }
        }
        listOf(shortcut, microphone, engine, silencePreference(), keepAlive).forEach(speech::addPreference)

        val translation = category(R.string.voice_input_post_stage)
        val selector = ListPreference(context).apply {
            key = VoiceInputPreferences.PostProcessingModel
            setTitle(R.string.voice_input_post_model)
            entries = (VoicePostProcessingModel.entries.map { context.getString(it.label) } +
                context.getString(R.string.voice_input_post_model_none)).toTypedArray()
            entryValues = (VoicePostProcessingModel.entries.map { it.id } + VoicePostProcessingModel.None).toTypedArray()
            setDefaultValue(VoicePostProcessingModel.Default.id)
            isIconSpaceReserved = false
        }
        translation.addPreference(selector)
        val translations = VoicePostProcessingModel.entries.associateWith { model ->
            card(model.label, R.drawable.qy_ic_translate).also { translation.addPreference(it) }
        }
        val storage = card(R.string.voice_input_model_storage, R.drawable.qy_ic_folder_shared).apply {
            setOnPreferenceClickListener {
                permissions.requestStorage()
                true
            }
        }
        category(R.string.voice_input_shared_models).addPreference(storage)

        refresh = {
            val selected = VoiceInputPreferences.selectedPostProcessor()
            val asrReady = engine.render(asr, selected = true).ready
            val canRecord = permissions.canRecord
            val space = spaceKey.getValue()
            shortcut.isVisible = space != SpaceLongPressBehavior.VoiceInput
            header.setSummary(
                when {
                    VoiceInputPreferences.isReadyForDictation(canRecord, asrReady, space) -> R.string.voice_settings_status_ready
                    shortcut.isVisible -> R.string.voice_space_disabled
                    else -> R.string.voice_settings_status_setup
                }
            )
            microphone.isVisible = !canRecord
            microphone.setTitle(permissions.microphoneAction)
            keepAlive.isChecked = VoiceInputPreferences.keepModelReady()
            keepAlive.isEnabled = keepAlive.isChecked || asrReady
            keepAlive.setSummary(
                if (keepAlive.isEnabled) R.string.voice_input_keep_model_ready_summary
                else R.string.voice_input_keep_model_ready_unavailable
            )
            selector.summary = if (selected == null) {
                getString(R.string.voice_input_post_model_none)
            } else {
                getString(R.string.voice_input_post_model_summary, getString(selected.label))
            }
            translations.forEach { (model, preference) -> preference.render(model, model == selected) }
            storage.isSelectable = !permissions.canShare
            storage.setSummary(permissions.storageHint)
            storage.show(null, if (storage.isSelectable) permissions.storageAction else 0)
        }
        refresh()
    }

    // Keep installed and in-progress downloads manageable even after switching models.
    private fun VoiceCardPreference.render(model: DownloadableVoiceModel, selected: Boolean): VoiceModelStatus {
        val status = LocalVoiceModelDownloader.status(model)
        isVisible = selected || status.state != DownloadState.IDLE
        if (!isVisible) return status
        val action = if (status.ready) R.string.delete else status.actionLabel
        summary = status.description(context, model)
        onCleanUp = { removeModel(model, partialOnly = true) }
        show(status, action ?: 0, destructive = status.ready)
        isSelectable = action != null
        setOnPreferenceClickListener {
            if (status.ready) confirmDelete(model) else status.performAction(model)
            true
        }
        return status
    }

    private fun confirmDelete(model: DownloadableVoiceModel) {
        AlertDialog.Builder(preferenceScreen.context)
            .setMessage(getString(R.string.voice_model_confirm_delete, getString(model.label)))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> removeModel(model, partialOnly = false) }
            .show()
    }

    private fun silencePreference() = ListPreference(preferenceScreen.context).apply {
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
}
