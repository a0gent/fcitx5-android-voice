/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import java.io.Closeable
import java.io.File

internal sealed interface LocalVoiceBackend {
    interface Segmented : LocalVoiceBackend {
        fun open(): SegmentRecognizer
    }

    interface Streaming : LocalVoiceBackend {
        fun open(): StreamingRecognizer
    }
}

internal interface SegmentRecognizer : Closeable {
    fun transcribe(audio: File): RecognizedSegment
}

/** [language] is the recognizer's own language label (SenseVoice `<|zh|>`), if it reports one. */
internal data class RecognizedSegment(val text: String, val language: String? = null)

internal interface StreamingRecognizer : Closeable {
    fun accept(samples: FloatArray): StreamingResult
    fun finish(): String
}

internal data class StreamingResult(val text: String, val endpoint: Boolean)
