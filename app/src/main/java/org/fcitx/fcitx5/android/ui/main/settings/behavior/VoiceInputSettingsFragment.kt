/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.Manifest
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreferenceCompat
import app.localmodel.kit.LocalModelKit
import app.localmodel.kit.storage.ModelStoragePermission
import app.localmodel.kit.storage.StorageMode
import app.localmodel.kit.ui.LocalModelSettingsActivity
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.LocalVoiceBackend
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelOption
import org.fcitx.fcitx5.android.input.voice.ModelKeepAliveService
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.input.voice.VoicePostProcessingModel
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment

class VoiceInputSettingsFragment : PaddingPreferenceFragment() {
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var refreshAll: () -> Unit = {}

    override fun onResume() {
        super.onResume()
        // Storage permission and the shared model page can change model state.
        refreshAll()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == ModelStoragePermission.LEGACY_STORAGE_REQUEST_CODE) refreshAll()
    }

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

        val storageStage = PreferenceCategory(context).apply { setTitle(R.string.voice_input_shared_models) }
        val asrStage = PreferenceCategory(context).apply { setTitle(R.string.voice_input_asr_stage) }
        val postStage = PreferenceCategory(context).apply { setTitle(R.string.voice_input_post_stage) }
        screen.addPreference(storageStage)
        screen.addPreference(asrStage)
        screen.addPreference(postStage)

        val storage = Preference(context).apply {
            setTitle(R.string.voice_input_model_storage)
            setSummary(R.string.voice_input_model_storage_private)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                requestSharedStorage()
                true
            }
        }
        val manager = Preference(context).apply {
            setTitle(R.string.voice_input_model_manager)
            setSummary(R.string.voice_input_model_manager_summary)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                openModelManager()
                true
            }
        }
        listOf(storage, manager).forEach(storageStage::addPreference)

        val engine = ListPreference(context).apply {
            key = VoiceInputPreferences.AsrModel
            setTitle(R.string.voice_input_engine)
            entries = LocalVoiceModelOption.entries.map { context.getString(it.label) }.toTypedArray()
            entryValues = LocalVoiceModelOption.entries.map { it.id }.toTypedArray()
            setDefaultValue(initial.id)
            summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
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
        val keepAlive = SwitchPreferenceCompat(context).apply {
            key = VoiceInputPreferences.KeepModelReady
            setTitle(R.string.voice_input_keep_model_ready)
            setDefaultValue(false)
            isIconSpaceReserved = false
        }
        val silence = silencePreference()
        listOf(engine, keepAlive, silence).forEach(asrStage::addPreference)
        postStage.addPreference(postModel)

        fun refresh() {
            storage.isVisible = LocalModelKit.store().mode != StorageMode.SHARED_SD
            val localModel = VoiceInputPreferences.selectedAsr()
            keepAlive.isChecked = VoiceInputPreferences.keepModelReady()
            keepAlive.isEnabled = keepAlive.isChecked || VoiceInputPreferences.isModelReady(localModel)
            keepAlive.setSummary(
                if (keepAlive.isEnabled) R.string.voice_input_keep_model_ready_summary
                else R.string.voice_input_keep_model_ready_unavailable
            )
            silence.isVisible = localModel.backend is LocalVoiceBackend.Segmented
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
            }
        }
        refreshAll = ::refresh
        refresh()
    }

    private fun openModelManager() {
        val (asr, post) = VoiceInputPreferences.selectedModels()
        startActivity(LocalModelSettingsActivity.createIntent(requireContext(), listOfNotNull(asr.id, post?.id)))
    }

    /** "All files access" on API 30+, runtime storage permissions on API 23..29. */
    private fun requestSharedStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            startActivity(ModelStoragePermission.createManageStorageIntent(requireContext()))
        } else {
            @Suppress("DEPRECATION")
            requestPermissions(
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                ModelStoragePermission.LEGACY_STORAGE_REQUEST_CODE
            )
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
}
