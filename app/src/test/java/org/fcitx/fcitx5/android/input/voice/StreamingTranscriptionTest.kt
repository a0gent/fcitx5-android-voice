/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class StreamingTranscriptionTest {
    @Test
    fun previewsAndEndpointsRemainOrderedAndManualStopFlushesOnce() = runBlocking {
        val recognizer = FakeRecognizer(
            partial("你好"),
            partial("你好"),
            endpoint("你好"),
            partial("hello")
        )
        val received = mutableListOf<StreamingResult>()
        recognizer.recognize(audio(4), received::add)
        assertEquals(
            listOf(partial("你好"), endpoint("你好"), partial("hello"), endpoint("tail")),
            received
        )
        assertEquals(1, recognizer.flushes)
    }

    @Test
    fun repeatedTextInANewUtteranceStillAppears() = runBlocking {
        val recognizer = FakeRecognizer(partial("yes"), endpoint("yes"), partial("yes"))
        val received = mutableListOf<StreamingResult>()
        recognizer.recognize(audio(3), received::add)
        assertEquals(
            listOf(partial("yes"), endpoint("yes"), partial("yes"), endpoint("tail")),
            received
        )
    }

    @Test
    fun recorderFailureDoesNotFlushOrCommitThePartial() = runBlocking {
        val recognizer = FakeRecognizer(partial("partial"))
        val failure = IOException("microphone failed")
        val received = mutableListOf<StreamingResult>()
        val thrown = runCatching {
            recognizer.recognize(audio(1, failure), received::add)
        }.exceptionOrNull()
        assertTrue(thrown is IOException)
        assertEquals(failure.message, thrown?.message)
        assertEquals(listOf(partial("partial")), received)
        assertEquals(0, recognizer.flushes)
    }

    @Test
    fun cancelledAudioDoesNotProduceAFinalResult() = runBlocking {
        val recognizer = FakeRecognizer()
        val input = Channel<FloatArray>().apply { cancel() }
        val received = mutableListOf<StreamingResult>()
        val thrown = runCatching {
            recognizer.recognize(input, received::add)
        }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertTrue(received.isEmpty())
        assertEquals(0, recognizer.flushes)
    }

    @Test
    fun existingAndUnknownPreferenceValuesSelectQwen() {
        assertEquals(LocalVoiceModelOption.Qwen, LocalVoiceModelOption.fromId(null))
        assertEquals(LocalVoiceModelOption.Qwen, LocalVoiceModelOption.fromId("unknown"))
        assertTrue(LocalVoiceModelOption.fromId("zipformer-zh-en").backend is LocalVoiceBackend.Streaming)
        val senseVoice = LocalVoiceModelOption.fromId("sense-voice-small-int8").backend as LocalVoiceBackend.Segmented
        assertFalse(senseVoice.retryLanguage)
        val nano = LocalVoiceModelOption.fromId("fun-asr-nano-2512").backend as LocalVoiceBackend.Segmented
        assertFalse(nano.retryLanguage)
    }

    private fun audio(count: Int, failure: Throwable? = null) = Channel<FloatArray>(count).apply {
        repeat(count) { trySend(floatArrayOf(0f)).getOrThrow() }
        close(failure)
    }

    private class FakeRecognizer(vararg results: StreamingResult) : StreamingRecognizer {
        private val queue = ArrayDeque(results.toList())
        var flushes = 0

        override fun accept(samples: FloatArray) = queue.removeFirst()
        override fun finish(): String {
            flushes++
            return "tail"
        }

        override fun close() = Unit
    }

    private fun partial(text: String) = StreamingResult(text, endpoint = false)
    private fun endpoint(text: String) = StreamingResult(text, endpoint = true)
}
