/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalMnnEnginePromptTest {
    @Test
    fun buildsFixedSystemPrompt() {
        val prompt = "Transcribe audio, output the spoken words with punctuation\n" +
                "Examples:\n" +
                "原样\n" +
                "<- one plus one?\n" +
                "-> one plus one?\n" +
                "不完整不加句末标点\n" +
                "<- 给妈妈\n" +
                "-> 给妈妈\n" +
                "完整加标点\n" +
                "<- 打电话问要不要伞\n" +
                "-> 打电话，问要不要伞。"
        assertEquals(prompt, LocalMnnEngine.systemPrompt(emptyList()))
        assertEquals(
            "$prompt\nHotwords: OpenAI, GitHub",
            LocalMnnEngine.systemPrompt(listOf("OpenAI", "GitHub"))
        )
    }

    @Test
    fun buildsEnglishMessages() {
        assertEquals(
            "<audio>/tmp/voice.wav</audio>\n输出英文",
            LocalMnnEngine.audioMessage("/tmp/voice.wav", "en_US")
        )
    }

    @Test
    fun buildsChineseMessages() {
        assertEquals(
            "<audio>/tmp/voice.wav</audio>\n输出中文",
            LocalMnnEngine.audioMessage("/tmp/voice.wav", "zh_CN")
        )
    }

    @Test
    fun preservesOtherInputMethodLanguages() {
        assertEquals(
            "<audio>/tmp/voice.wav</audio>\n输出日语",
            LocalMnnEngine.audioMessage("/tmp/voice.wav", "ja")
        )
        assertEquals(
            "<audio>/tmp/voice.wav</audio>\n输出韩语",
            LocalMnnEngine.audioMessage("/tmp/voice.wav", "ko")
        )
    }
}
