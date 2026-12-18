/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import java.io.Closeable
import java.io.File

internal sealed interface LocalVoiceBackend {
    interface Segmented : LocalVoiceBackend {
        val retryLanguage: Boolean get() = false

        fun open(hotwords: List<String>, language: String): SegmentRecognizer
    }

    interface Streaming : LocalVoiceBackend {
        fun open(): StreamingRecognizer
    }
}

internal interface SegmentRecognizer : Closeable {
    fun transcribe(audio: File, retry: Boolean, onPartial: (String) -> Unit): String
    fun finishChunk() = Unit
}

internal interface StreamingRecognizer : Closeable {
    fun accept(samples: FloatArray): StreamingResult
    fun finish(): String
}

internal data class StreamingResult(val text: String, val endpoint: Boolean)

internal object MnnVoiceBackend : LocalVoiceBackend.Segmented {
    override val retryLanguage = true

    override fun open(hotwords: List<String>, language: String): SegmentRecognizer {
        LocalMnnEngine.beginSession(hotwords, language)
        return object : SegmentRecognizer {
            override fun transcribe(audio: File, retry: Boolean, onPartial: (String) -> Unit) =
                LocalMnnEngine.transcribe(audio, language, retry, onPartial)

            override fun finishChunk() = LocalMnnEngine.finishChunk()

            override fun close() = LocalMnnEngine.endSession()
        }
    }
}
