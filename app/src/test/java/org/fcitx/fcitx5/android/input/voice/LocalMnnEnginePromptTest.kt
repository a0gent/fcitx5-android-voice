/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalMnnEnginePromptTest {
    @Test
    fun buildsFixedSystemPrompt() {
        val prompt = "Transcribe audio in the language spoken, output only the spoken words with punctuation"
        assertEquals(prompt, LocalMnnEngine.systemPrompt(emptyList()))
        assertEquals(
            "$prompt\nHotwords: OpenAI, GitHub",
            LocalMnnEngine.systemPrompt(listOf("OpenAI", "GitHub"))
        )
    }

    @Test
    fun appendsOptionalInstructionsToTheFixedPrompt() {
        assertEquals(
            "Transcribe audio in the language spoken, output only the spoken words with punctuation\n保留专业术语\nHotwords: Fcitx",
            LocalMnnEngine.systemPrompt(listOf("Fcitx"), "保留专业术语")
        )
    }

    @Test
    fun audioTurnContainsOnlyTheAudioReference() {
        assertEquals("<audio>/tmp/voice.wav</audio>", LocalMnnEngine.audioMessage("/tmp/voice.wav"))
    }
}
