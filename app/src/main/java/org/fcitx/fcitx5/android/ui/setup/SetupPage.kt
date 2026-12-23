/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.setup

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.utils.InputMethodUtil

/** Each step shows one scene of the same traveler, so the wizard reads as a short story. */
enum class SetupPage(
    @StringRes val title: Int,
    @StringRes val hint: Int,
    @DrawableRes val illustration: Int
) {
    Enable(R.string.setup_title_enable, R.string.enable_ime_hint, R.drawable.qy_setup_scene_enable),
    Select(R.string.setup_title_select, R.string.select_ime_hint, R.drawable.qy_setup_scene_select),
    Permissions(R.string.setup_title_permissions, R.string.setup_voice_permissions, R.drawable.qy_setup_scene_voice),
    Models(R.string.setup_title_models, R.string.setup_voice_models, R.drawable.qy_setup_scene_models);

    /** Null means setup may finish. Optional steps never block completion. */
    internal fun nextPage(required: () -> SetupPage? = { firstRequiredPage() }): SetupPage? =
        entries.getOrNull(ordinal + 1) ?: required()

    companion object {
        // Only the two keyboard steps control automatic setup and its reminder.
        fun firstRequiredPage(
            enabled: Boolean = InputMethodUtil.isEnabled(),
            selected: Boolean = InputMethodUtil.isSelected()
        ): SetupPage? = when {
            !enabled -> Enable
            !selected -> Select
            else -> null
        }
    }
}
