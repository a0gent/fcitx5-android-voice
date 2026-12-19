/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalMnnEnginePromptTest {
    @Test
    fun buildsFixedSystemPrompt() {
        val prompt = "Transcribe audio, output the spoken words with punctuation"
        assertEquals(prompt, LocalMnnEngine.systemPrompt(emptyList()))
        assertEquals(
            "$prompt\nHotwords: OpenAI, GitHub",
            LocalMnnEngine.systemPrompt(listOf("OpenAI", "GitHub"))
        )
    }

    @Test
    fun appendsOptionalInstructionsToTheFixedPrompt() {
        assertEquals(
            "Transcribe audio, output the spoken words with punctuation\n保留专业术语\nHotwords: Fcitx",
            LocalMnnEngine.systemPrompt(listOf("Fcitx"), "保留专业术语")
        )
    }

    @Test
    fun buildsEnglishMessages() {
        assertEquals(
            "Output language: English\nExamples:\n<- 一加一?\n-> one plus one?",
            LocalMnnEngine.languageMessage("en_US")
        )
        assertEquals(
            "<audio>/tmp/voice.wav</audio>",
            LocalMnnEngine.audioMessage("/tmp/voice.wav")
        )
    }

    @Test
    fun buildsChineseMessages() {
        assertEquals(
            "Output language: 简体中文\nExamples:\n<- one plus one?\n-> 一加一?",
            LocalMnnEngine.languageMessage("zh_CN")
        )
    }

    @Test
    fun preservesOtherInputMethodLanguages() {
        assertEquals(
            "Output language: 日语",
            LocalMnnEngine.languageMessage("ja")
        )
        assertEquals(
            "Output language: 韩语",
            LocalMnnEngine.languageMessage("ko")
        )
    }

    @Test
    fun strengthensOnlyTheRetriedAudioTurn() {
        assertEquals(
            "<audio>/tmp/voice.wav</audio>\nOutput language: English",
            LocalMnnEngine.audioMessage("/tmp/voice.wav", "en_US")
        )
        assertEquals(
            "<audio>/tmp/voice.wav</audio>\nOutput language: 简体中文",
            LocalMnnEngine.audioMessage("/tmp/voice.wav", "zh_CN")
        )
    }
}
