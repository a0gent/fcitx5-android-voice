/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.Keep
import java.io.Closeable

internal object LocalLlamaEngine {
    private val nativeLibrary by lazy { System.loadLibrary("native-lib") }

    fun open(model: VoicePostProcessingModel): Translator {
        check(!LocalVoiceModelDownloader.isUpdating(model) && model.isReady()) { "The translation model is not installed" }
        nativeLibrary
        return Translator(openNative(model.modelFile.absolutePath.encodeToByteArray()))
    }

    class Translator(private var handle: Long) : Closeable {
        fun translate(
            text: String,
            prompt: TranslationPrompt,
            onPartial: ((String) -> Unit)? = null,
            isActive: () -> Boolean
        ): String {
            val prefixBytes = prompt.prefix.encodeToByteArray()
            val textBytes = text.encodeToByteArray()
            val suffixBytes = prompt.suffix.encodeToByteArray()
            val cancellation = Cancellation(isActive)
            val result = if (onPartial == null) {
                translateNative(handle, prefixBytes, textBytes, suffixBytes, cancellation)
            } else {
                val accumulated = StringBuilder()
                val callback = StreamCallback { chunk ->
                    if (chunk.isEmpty()) return@StreamCallback
                    accumulated.append(chunk.decodeToString(throwOnInvalidSequence = false))
                    onPartial(accumulated.toString())
                }
                translateStreamingNative(handle, prefixBytes, textBytes, suffixBytes, cancellation, callback)
            }
            return result.decodeToString(throwOnInvalidSequence = true).trim()
        }

        override fun close() {
            if (handle == 0L) return
            closeNative(handle)
            handle = 0
        }
    }

    @Keep
    private class Cancellation(private val active: () -> Boolean) {
        @Keep
        fun isActive() = active()
    }

    @Keep
    private class StreamCallback(private val handler: (ByteArray) -> Unit) {
        @Keep
        fun onChunk(chunk: ByteArray) = handler(chunk)
    }

    private external fun openNative(path: ByteArray): Long
    private external fun translateNative(
        handle: Long, prefix: ByteArray, text: ByteArray, suffix: ByteArray, cancellation: Cancellation
    ): ByteArray
    private external fun translateStreamingNative(
        handle: Long, prefix: ByteArray, text: ByteArray, suffix: ByteArray,
        cancellation: Cancellation, streamCallback: StreamCallback
    ): ByteArray
    private external fun closeNative(handle: Long)
}
