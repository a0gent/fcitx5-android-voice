/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.voice

import android.content.Context
import android.text.format.Formatter
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import app.localmodel.kit.download.DownloadState
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.DownloadableVoiceModel
import org.fcitx.fcitx5.android.input.voice.LocalVoiceModelDownloader
import org.fcitx.fcitx5.android.input.voice.VoiceModelStatus
import org.fcitx.fcitx5.android.input.voice.VoicePostProcessingModel

internal fun Fragment.observeVoiceDownloads(refresh: () -> Unit) {
    viewLifecycleOwner.lifecycleScope.launch {
        viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            LocalVoiceModelDownloader.changes.collect { refresh() }
        }
    }
}

internal fun VoiceModelStatus.description(context: Context, model: DownloadableVoiceModel): String = with(context) {
    when (state) {
        DownloadState.DONE -> getString(R.string.voice_model_ready)
        DownloadState.DOWNLOADING -> getString(R.string.voice_model_downloading, percent)
        DownloadState.VERIFYING, DownloadState.EXTRACTING -> getString(R.string.voice_model_preparing)
        DownloadState.PAUSED -> getString(R.string.voice_model_paused, percent)
        DownloadState.ERROR -> getString(R.string.voice_model_error)
        else -> getString(
            if (model is VoicePostProcessingModel) R.string.voice_model_optional else R.string.voice_model_missing,
            Formatter.formatShortFileSize(context, model.catalogModel.totalBytes)
        )
    }
}

internal val VoiceModelStatus.actionLabel get() = when (state) {
    DownloadState.DOWNLOADING -> R.string.voice_model_pause
    DownloadState.PAUSED -> R.string.voice_model_resume
    DownloadState.ERROR -> R.string.voice_model_retry
    DownloadState.VERIFYING, DownloadState.EXTRACTING, DownloadState.DONE -> null
    else -> R.string.voice_model_download
}

internal fun VoiceModelStatus.performAction(model: DownloadableVoiceModel) {
    if (actionLabel == null) return
    if (state == DownloadState.DOWNLOADING) LocalVoiceModelDownloader.pause(model)
    else LocalVoiceModelDownloader.download(model)
}

internal fun Fragment.removeModel(model: DownloadableVoiceModel, partialOnly: Boolean) {
    val context = requireContext()
    if (LocalVoiceModelDownloader.isUpdating()) {
        Toast.makeText(context, R.string.voice_model_busy, Toast.LENGTH_LONG).show()
        return
    }
    viewLifecycleOwner.lifecycleScope.launch {
        if (!LocalVoiceModelDownloader.remove(model, partialOnly)) {
            Toast.makeText(context, R.string.voice_model_delete_failed, Toast.LENGTH_SHORT).show()
        }
    }
}

internal val VoiceModelStatus.indeterminate
    get() = state == DownloadState.VERIFYING || state == DownloadState.EXTRACTING

/** A bar stays visible while paused so the saved progress remains in view. */
internal val VoiceModelStatus.showsProgress
    get() = indeterminate || state == DownloadState.DOWNLOADING || state == DownloadState.PAUSED

@get:ColorRes
internal val VoiceModelStatus.toneColor get() = when (state) {
    DownloadState.DONE -> R.color.qy_success
    DownloadState.ERROR -> R.color.qy_error
    DownloadState.DOWNLOADING, DownloadState.VERIFYING, DownloadState.EXTRACTING -> R.color.qy_accent
    else -> R.color.qy_muted
}

/** Shows [status] in a status line: tone color, plus a check mark once the model is ready. */
internal fun TextView.showTone(status: VoiceModelStatus) {
    val color = ContextCompat.getColor(context, status.toneColor)
    setTextColor(color)
    val check = if (!status.ready) null else ContextCompat.getDrawable(context, R.drawable.ic_baseline_check_circle_24)
        ?.mutate()
        ?.apply {
            val size = (18 * resources.displayMetrics.density).toInt()
            setBounds(0, 0, size, size)
            setTint(color)
        }
    setCompoundDrawablesRelative(check, null, null, null)
}

internal fun ProgressBar.showProgress(status: VoiceModelStatus) {
    isVisible = status.showsProgress
    isIndeterminate = status.indeterminate
    if (!status.indeterminate) progress = status.percent
}

/**
 * A rounded voice-settings card: tinted icon, title, summary, optional progress bar and a
 * trailing action pill. Click handling stays with the regular preference listener.
 */
internal class VoiceCardPreference(context: Context) : Preference(context) {
    private var status: VoiceModelStatus? = null
    @StringRes private var action = 0
    private var destructive = false
    var onCleanUp: (() -> Unit)? = null

    init {
        layoutResource = R.layout.voice_card_preference
        isSingleLineTitle = false
        isIconSpaceReserved = false
    }

    /** [status] drives the summary tone and progress; [action] labels the trailing pill (0 hides it). */
    fun show(status: VoiceModelStatus?, @StringRes action: Int = 0, destructive: Boolean = false) {
        if (this.status == status && this.action == action && this.destructive == destructive) return
        this.status = status
        this.action = action
        this.destructive = destructive
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val context = holder.itemView.context
        val status = status
        val summaryView = holder.findViewById(android.R.id.summary) as? TextView
        val bar = holder.findViewById(R.id.card_progress) as? ProgressBar
        if (status != null) {
            summaryView?.showTone(status)
            bar?.showProgress(status)
        } else {
            summaryView?.setTextColor(ContextCompat.getColor(context, R.color.qy_muted))
            summaryView?.setCompoundDrawablesRelative(null, null, null, null)
            bar?.isVisible = false
        }
        val pill = holder.findViewById(R.id.card_action) as? TextView
        pill?.isVisible = action != 0
        if (action != 0 && pill != null) {
            pill.setText(action)
            val color = if (destructive) R.color.qy_delete_text else R.color.qy_action_text
            pill.setTextColor(ContextCompat.getColor(context, color))
        }
        pill?.contentDescription = if (action == 0) null else
            context.getString(R.string.voice_model_action, context.getString(action), title)
        holder.findViewById(R.id.card_cleanup)?.apply {
            isVisible = status?.canCleanUp == true
            contentDescription = context.getString(
                R.string.voice_model_action, context.getString(R.string.voice_model_cleanup), title
            )
            setOnClickListener { onCleanUp?.invoke() }
        }
        holder.itemView.contentDescription = if (action == 0) null else listOfNotNull(
            title,
            context.getString(R.string.voice_model_action, summary ?: "", context.getString(action))
        ).joinToString(", ")
    }
}
