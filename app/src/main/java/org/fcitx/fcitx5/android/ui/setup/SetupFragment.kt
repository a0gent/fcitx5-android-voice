/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.setup

import android.os.Bundle
import android.view.View
import androidx.core.text.HtmlCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.databinding.FragmentSetupBinding
import org.fcitx.fcitx5.android.databinding.SetupModelBinding
import org.fcitx.fcitx5.android.input.voice.DownloadableVoiceModel
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.VoiceInputPreferences
import org.fcitx.fcitx5.android.ui.voice.VoicePermissions
import org.fcitx.fcitx5.android.ui.voice.actionLabel
import org.fcitx.fcitx5.android.ui.voice.description
import org.fcitx.fcitx5.android.ui.voice.observeVoiceDownloads
import org.fcitx.fcitx5.android.ui.voice.performAction
import org.fcitx.fcitx5.android.ui.voice.removeModel
import org.fcitx.fcitx5.android.ui.voice.showProgress
import org.fcitx.fcitx5.android.ui.voice.showTone
import org.fcitx.fcitx5.android.utils.InputMethodUtil
import org.fcitx.fcitx5.android.utils.serializable

class SetupFragment : Fragment(R.layout.fragment_setup) {
    private val page: SetupPage by lazy { requireArguments().serializable(PAGE)!! }
    private val permissions = VoicePermissions(this, ::sync)
    private var binding: FragmentSetupBinding? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        binding = FragmentSetupBinding.bind(view)
        if (page == SetupPage.Models) observeVoiceDownloads(::sync)
        sync()
    }

    override fun onResume() {
        super.onResume()
        sync()
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    fun sync() {
        val ui = binding ?: return
        with(ui) {
            eyebrowText.text = getString(R.string.setup_step, page.ordinal + 1, SetupPage.entries.size)
            titleText.setText(page.title)
            hintText.text = HtmlCompat.fromHtml(
                getString(page.hint, getString(R.string.app_name)), HtmlCompat.FROM_HTML_MODE_LEGACY
            )
            val complete = when (page) {
                SetupPage.Enable -> action(InputMethodUtil.isEnabled(), R.string.enable_ime) {
                    InputMethodUtil.startSettingsActivity(requireContext())
                }
                SetupPage.Select -> action(InputMethodUtil.isSelected(), R.string.select_ime) {
                    InputMethodUtil.showPicker()
                }
                SetupPage.Permissions -> {
                    doneText.setText(R.string.voice_microphone_allowed)
                    storageCard.isVisible = true
                    storageHint.setText(permissions.storageHint)
                    storageButton.setText(permissions.storageAction)
                    storageButton.isVisible = !permissions.canShare
                    storageButton.setOnClickListener { permissions.requestStorage() }
                    action(permissions.canRecord, permissions.microphoneAction, permissions::requestMicrophone)
                }
                SetupPage.Models -> {
                    actionCard.isVisible = false
                    val models = VoiceInputPreferences.selectedModels()
                    translation.render(models.postProcessor, R.string.voice_input_post_stage, R.drawable.qy_ic_translate)
                    asr.render(models.asr, R.string.voice_input_asr_stage, R.drawable.ic_baseline_keyboard_voice_24)
                }
            }
            (activity as? SetupActivity)?.setComplete(page, complete)
            // The last scene tells its own ending: the cloud turns into a sent paper plane.
            illustration.setImageResource(
                if (page == SetupPage.Models && complete) R.drawable.qy_setup_scene_models_ready else page.illustration
            )
            illustrationBadge.isVisible = complete && page != SetupPage.Models
        }
    }

    /** Returns [done] so each step can report whether its scene earns the success badge. */
    private fun FragmentSetupBinding.action(done: Boolean, label: Int, onClick: () -> Unit): Boolean {
        doneText.isVisible = done
        actionButton.isVisible = !done
        actionButton.setText(label)
        actionButton.setOnClickListener { onClick() }
        return done
    }

    /** Renders one model card and returns whether that model is ready to use. */
    private fun SetupModelBinding.render(model: DownloadableVoiceModel?, role: Int, icon: Int): Boolean {
        root.isVisible = true
        modelIcon.setImageResource(icon)
        modelRole.setText(role)
        modelName.setText(model?.label ?: R.string.voice_input_post_model_none)
        modelState.isVisible = model != null
        val status = model?.let(LocalVoiceModelDownloader::status)
        progress.isVisible = false
        download.isVisible = status?.actionLabel != null
        cleanup.isVisible = status?.canCleanUp == true
        if (model == null || status == null) return false
        cleanup.contentDescription = getString(R.string.voice_model_action, cleanup.text, modelName.text)
        cleanup.setOnClickListener { removeModel(model, partialOnly = true) }
        modelState.text = status.description(requireContext(), model)
        modelState.showTone(status)
        progress.showProgress(status)
        status.actionLabel?.let {
            download.setText(it)
            download.contentDescription = getString(R.string.voice_model_action, download.text, modelName.text)
            download.setOnClickListener { status.performAction(model) }
        }
        return status.ready
    }

    companion object {
        const val PAGE = "page"
    }
}
