/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTranscriptionClientTest {
    @Test
    fun openAIAudioPromptRetainsHotwordsAndRequestsTheSpokenLanguage() {
        val client = VoiceTranscriptionClient()
        val instruction = "Transcribe the audio in the language spoken, preserving the words and adding punctuation. Output only the transcript."
        assertEquals(instruction, client.transcriptionPrompt(emptyList(), ""))
        assertEquals("保留专业术语\nHotwords: Fcitx\n$instruction",
            client.transcriptionPrompt(listOf("Fcitx"), "保留专业术语"))
    }
}
