/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSegmenterTest {
    @Test
    fun eachPresetSplitsAtTheFirstFrameThatReachesTheInterval() {
        // At 16 kHz each 512-sample VAD frame accounts for 32 ms.
        val framesByInterval = mapOf(500 to 16, 800 to 25, 1200 to 38, 1500 to 47, 2000 to 63)
        assertEquals(framesByInterval.keys.toList(), VoiceInputPreferences.segmentSilenceOptionsMs)
        framesByInterval.forEach { (intervalMs, silentFrames) ->
            val segmenter = segmenter(intervalMs)
            assertTrue(segmenter.acceptFrames(250, speech = true).isEmpty())
            assertTrue(
                "Split too early for ${intervalMs} ms",
                segmenter.acceptFrames(silentFrames - 1, speech = false).isEmpty()
            )
            val segment = segmenter.acceptFrames(1, speech = false).single()
            assertEquals((250 + silentFrames) * SileroVad.FrameSamples, segment.size)
            assertNull(segmenter.flush())
        }
    }

    @Test
    fun silenceBeforeSpeechAndAcrossTwoPausesDoesNotAccumulate() {
        val segmenter = segmenter(800)
        assertTrue(segmenter.acceptFrames(25, speech = false).isEmpty())
        assertTrue(segmenter.acceptFrames(8, speech = true).isEmpty())
        assertTrue(segmenter.acceptFrames(24, speech = false).isEmpty())
        assertTrue(segmenter.acceptFrames(1, speech = true).isEmpty())
        assertTrue(segmenter.acceptFrames(24, speech = false).isEmpty())
        assertEquals(1, segmenter.acceptFrames(1, speech = false).size)
    }

    @Test
    fun manualStopFlushesSpeechBeforeTheSilenceInterval() {
        val segmenter = segmenter(2000)
        assertTrue(segmenter.acceptFrames(8, speech = true).isEmpty())
        assertTrue(segmenter.acceptFrames(1, speech = false).isEmpty())
        assertEquals(9 * SileroVad.FrameSamples, segmenter.flush()?.size)
        assertNull(segmenter.flush())
    }

    @Test
    fun missingOrUnsupportedPreferenceDefaultsTo800Ms() {
        listOf(null, "invalid", "700").forEach { value ->
            assertEquals(800, VoiceInputPreferences.segmentSilenceMs(value))
        }
        assertEquals(1500, VoiceInputPreferences.segmentSilenceMs("1500"))
    }

    private fun segmenter(intervalMs: Int) = WavRecorder.SpeechSegmenter(intervalMs) {
        if (it[0] != 0.toShort()) 1f else 0f
    }

    private fun WavRecorder.SpeechSegmenter.acceptFrames(count: Int, speech: Boolean): List<ShortArray> {
        val samples = ShortArray(count * SileroVad.FrameSamples) { if (speech) 1 else 0 }
        return accept(samples, samples.size)
    }
}
