/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTranscriptionClientTest {
    @Test
    fun openAIAudioPromptRetainsHotwordsAndTargetLanguage() {
        val client = VoiceTranscriptionClient()
        assertEquals(
            "Hotwords: Fcitx\nOutput language: Traditional Chinese",
            client.transcriptionPrompt(listOf("Fcitx"), "zh-Hant-TW", "")
        )
        assertEquals(
            "保留专业术语\nHotwords: Fcitx\nOutput language: Traditional Chinese",
            client.transcriptionPrompt(listOf("Fcitx"), "zh-Hant-TW", "保留专业术语")
        )
    }
}
