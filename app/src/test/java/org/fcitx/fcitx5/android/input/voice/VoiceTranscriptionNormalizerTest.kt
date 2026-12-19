/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTranscriptionNormalizerTest {
    @Test
    fun removesChineseWrapperAndTerminalToken() {
        val raw = "上传的音频内容是“上滑取消，我已经验证过了能工作”。" +
            "如果还有其他需要处理的音频内容，你可以随时告诉我哦。<eop>"

        assertEquals(
            "上滑取消，我已经验证过了能工作",
            VoiceTranscriptionNormalizer.normalize(raw)
        )
    }

    @Test
    fun preservesPlainTranscription() {
        assertEquals(
            "明天用小企鹅语音输入法测试 Fcitx5。",
            VoiceTranscriptionNormalizer.normalize("明天用小企鹅语音输入法测试 Fcitx5。<eop>")
        )
    }

    @Test
    fun streamsPlainTextWithoutWaitingForTheSentence() {
        assertEquals("今", VoiceTranscriptionNormalizer.preview("今"))
        assertEquals("今天天气", VoiceTranscriptionNormalizer.preview("今天天气"))
    }

    @Test
    fun hidesIncompleteControlTokensAndThinking() {
        for (raw in listOf("<", "<thi", "<think>internal", "<think>internal</thi")) {
            assertEquals("", VoiceTranscriptionNormalizer.preview(raw))
        }
        assertEquals("你好", VoiceTranscriptionNormalizer.preview("<think>internal</think>你好<|im_"))
        assertEquals("你好", VoiceTranscriptionNormalizer.preview("你好<eop>"))
    }

    @Test
    fun streamsWrapperContentsWithoutExplanations() {
        val intro = "上传的音频内容是“"
        for (end in 1..intro.length) {
            assertEquals("", VoiceTranscriptionNormalizer.preview(intro.take(end)))
        }
        assertEquals("你好", VoiceTranscriptionNormalizer.preview(intro + "你好"))
        assertEquals("你好", VoiceTranscriptionNormalizer.preview(intro + "你好”。如果还需要"))
        assertEquals("hello", VoiceTranscriptionNormalizer.preview("the audio says \"hello\". If you"))
        assertEquals("hello", VoiceTranscriptionNormalizer.preview("the uploaded audio is \"hello"))
        assertEquals("你好", VoiceTranscriptionNormalizer.preview("识别结果：你好"))
    }

    @Test
    fun removesOnlyTrailingFullStops() {
        assertEquals("你好，世界", VoiceTranscriptionNormalizer.forInsertion("你好，世界。...。", null, "zh_CN"))
        assertEquals("v1.2", VoiceTranscriptionNormalizer.forInsertion("v1.2.", null, "en"))
        assertEquals("你好？", VoiceTranscriptionNormalizer.forInsertion("你好？", null, "zh_CN"))
        assertEquals("Really?!", VoiceTranscriptionNormalizer.forInsertion("Really?!", null, "en"))
        assertEquals("…", VoiceTranscriptionNormalizer.forInsertion("…", null, "zh_CN"))
    }

    @Test
    fun prefixesTheInsertionWithoutChangingTheBody() {
        assertEquals("。新内容", VoiceTranscriptionNormalizer.forInsertion("新内容。", '旧'.code, "zh_CN"))
        assertEquals(". new text", VoiceTranscriptionNormalizer.forInsertion("new text.", 'd'.code, "en"))
        assertEquals(". 次", VoiceTranscriptionNormalizer.forInsertion("次", '前'.code, "en_US"))
        assertEquals(".次", VoiceTranscriptionNormalizer.forInsertion("次", '前'.code, "ja"))
        assertEquals("新内容", VoiceTranscriptionNormalizer.forInsertion("新内容。", null, "zh_CN"))
        assertEquals("", VoiceTranscriptionNormalizer.forInsertion("。..", '旧'.code, "zh_CN"))
        assertEquals("", VoiceTranscriptionNormalizer.forInsertion("", '旧'.code, "zh_CN"))
    }

    @Test
    fun doesNotPrefixAfterChineseOrEnglishPunctuation() {
        for (previous in "，。？！、；：,.?!:;\"'“”‘’（）()[]{}—_…") {
            assertEquals("previous=$previous", "next", VoiceTranscriptionNormalizer.forInsertion("next.", previous.code, "en"))
        }
    }

    @Test
    fun doesNotPrefixAfterWhitespace() {
        for (previous in listOf(' ', '\t', '\n', '\u3000')) {
            assertEquals("previous=$previous", "next", VoiceTranscriptionNormalizer.forInsertion("next.", previous.code, "en"))
            assertEquals("previous=$previous", "新内容", VoiceTranscriptionNormalizer.forInsertion("新内容。", previous.code, "zh_CN"))
        }
    }

    @Test
    fun previewsAndCommitsTheSamePrefixForEachSegment() {
        val preview = VoiceTranscriptionNormalizer.forInsertion(
            VoiceTranscriptionNormalizer.preview("下一句。<eop>"), '容'.code, "zh_CN"
        )
        val committed = VoiceTranscriptionNormalizer.forInsertion(
            VoiceTranscriptionNormalizer.normalize("下一句。<eop>"), '容'.code, "zh_CN"
        )
        assertEquals("。下一句", preview)
        assertEquals(preview, committed)
        assertEquals("。再一句", VoiceTranscriptionNormalizer.forInsertion("再一句。", committed.last().code, "zh_CN"))
        assertEquals("继续", VoiceTranscriptionNormalizer.forInsertion("继续。", '？'.code, "zh_CN"))
    }
}
