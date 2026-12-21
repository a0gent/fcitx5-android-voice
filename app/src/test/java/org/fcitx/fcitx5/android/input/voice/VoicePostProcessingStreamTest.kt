/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class VoicePostProcessingStreamTest {
    /**
     * Mirrors `utf8ValidEnd` in `voice_llama_jni.cpp` to verify multi-byte UTF-8 boundary
     * detection across arbitrary token splits.
     */
    private fun utf8ValidEnd(bytes: ByteArray): Int {
        if (bytes.isEmpty()) return 0
        val size = bytes.size
        val last = bytes[size - 1].toInt() and 0xFF
        if ((last and 0x80) == 0) return size
        if ((last and 0xC0) == 0xC0) return size - 1
        val minStart = if (size > 4) size - 4 else 0
        var i = size - 1
        while (i > minStart) {
            i--
            val b = bytes[i].toInt() and 0xFF
            if ((b and 0xC0) == 0x80) continue
            val expected = when {
                (b and 0xE0) == 0xC0 -> 2
                (b and 0xF0) == 0xE0 -> 3
                (b and 0xF8) == 0xF0 -> 4
                else -> return size
            }
            return if (size - i < expected) i else size
        }
        return size
    }

    @Test
    fun `utf8 boundary buffering holds incomplete multibyte sequences`() {
        val full = "你好😀world".encodeToByteArray()
        // '你' = 3 bytes (0..2), '好' = 3 bytes (3..5), '😀' = 4 bytes (6..9)
        assertEquals(0, utf8ValidEnd(full.copyOfRange(0, 1)))
        assertEquals(0, utf8ValidEnd(full.copyOfRange(0, 2)))
        assertEquals(3, utf8ValidEnd(full.copyOfRange(0, 3)))
        assertEquals(3, utf8ValidEnd(full.copyOfRange(0, 4)))
        assertEquals(6, utf8ValidEnd(full.copyOfRange(0, 6)))
        assertEquals(6, utf8ValidEnd(full.copyOfRange(0, 7)))
        assertEquals(6, utf8ValidEnd(full.copyOfRange(0, 8)))
        assertEquals(6, utf8ValidEnd(full.copyOfRange(0, 9)))
        assertEquals(10, utf8ValidEnd(full.copyOfRange(0, 10)))
        assertEquals(full.size, utf8ValidEnd(full))
    }

    @Test
    fun `streaming chunked decode reassembles split utf8 without errors`() {
        val text = "今天天气真好，我们去散步吧！🚀"
        val bytes = text.encodeToByteArray()
        var emitted = 0
        val out = StringBuilder()
        for (end in 1..bytes.size) {
            val validEnd = utf8ValidEnd(bytes.copyOfRange(0, end))
            if (validEnd > emitted) {
                val chunk = bytes.copyOfRange(emitted, validEnd)
                out.append(chunk.decodeToString(throwOnInvalidSequence = true))
                emitted = validEnd
            }
        }
        assertEquals(text, out.toString())
    }

    @Test
    fun `preview strips partial think and terminal tags during streaming`() {
        assertEquals("", VoiceTranscriptionNormalizer.preview("<thi"))
        assertEquals("", VoiceTranscriptionNormalizer.preview("<think>reasoning..."))
        assertEquals("Hello", VoiceTranscriptionNormalizer.preview("<think>reasoning...</think>Hello"))
        assertEquals("Hello", VoiceTranscriptionNormalizer.preview("Hello<|im_"))
        assertEquals("Hello", VoiceTranscriptionNormalizer.preview("Hello<|im_end|>"))
        assertEquals("Hello", VoiceTranscriptionNormalizer.preview("Hello<eop>"))
    }

    @Test
    fun `delayed onPartial after commit does not overwrite preview`() {
        val previews = mutableListOf<String>()
        val committed = mutableListOf<String>()
        val pendingMainCallbacks = mutableListOf<() -> Unit>()

        val finished = AtomicBoolean(false)
        fun onPartial(partial: String) {
            if (finished.get()) return
            pendingMainCallbacks.add {
                if (!finished.get()) previews.add(partial)
            }
        }

        onPartial("Hel")
        pendingMainCallbacks.removeAt(0).invoke()
        // Simulate EOG onPartial queued just before commit()
        onPartial("Hello")

        // commit() marks finished = true before committing
        finished.set(true)
        committed.add("Hello")

        // Delayed main-thread callback runs after commit()
        pendingMainCallbacks.forEach { it() }

        assertEquals(listOf("Hel"), previews)
        assertEquals(listOf("Hello"), committed)
    }

    @Test
    fun `multi-segment delayed onPartial does not interfere with next segment`() {
        val previews = mutableListOf<String>()
        val committed = mutableListOf<String>()
        val seg1Callbacks = mutableListOf<() -> Unit>()

        // Segment 1
        val seg1Finished = AtomicBoolean(false)
        seg1Callbacks.add { if (!seg1Finished.get()) previews.add("seg1-partial") }
        seg1Finished.set(true)
        committed.add("seg1-final")

        // Segment 2 starts
        val seg2Finished = AtomicBoolean(false)
        val seg2Preview = { if (!seg2Finished.get()) previews.add("seg2-partial") }
        seg2Preview()

        // Segment 1 delayed callback arrives during Segment 2
        seg1Callbacks.forEach { it() }
        seg2Finished.set(true)
        committed.add("seg2-final")

        assertEquals(listOf("seg2-partial"), previews)
        assertEquals(listOf("seg1-final", "seg2-final"), committed)
    }
}
