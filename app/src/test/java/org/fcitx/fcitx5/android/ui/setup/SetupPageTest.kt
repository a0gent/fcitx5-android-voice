/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.ui.setup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupPageTest {
    @Test
    fun doneRechecksCurrentKeyboardStateAndAllowsSkippingVoiceSetup() {
        fun finish(enabled: Boolean, selected: Boolean) =
            SetupPage.Models.nextPage { SetupPage.firstRequiredPage(enabled, selected) }

        assertEquals(SetupPage.Enable, finish(false, true))
        assertEquals(SetupPage.Select, finish(true, false))
        assertNull(finish(true, true))
        assertEquals(SetupPage.Enable, finish(false, false))
    }

    @Test
    fun nextMovesForwardUntilTheLastPage() {
        SetupPage.entries.zipWithNext().forEach { (current, next) ->
            assertEquals(next, current.nextPage { error("Only Done should check the keyboard") })
        }
    }

    @Test
    fun onlyKeyboardStepsCanTriggerAutomaticSetup() {
        assertEquals(SetupPage.Enable, SetupPage.firstRequiredPage(enabled = false, selected = false))
        assertEquals(SetupPage.Enable, SetupPage.firstRequiredPage(enabled = false, selected = true))
        assertEquals(SetupPage.Select, SetupPage.firstRequiredPage(enabled = true, selected = false))
        assertNull(SetupPage.firstRequiredPage(enabled = true, selected = true))
    }
}
