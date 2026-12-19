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
        return Translator(openNative(model.modelFile.absolutePath.encodeToByteArray(), model.eosOverride))
    }

    class Translator(private var handle: Long) : Closeable {
        fun translate(text: String, prompt: TranslationPrompt, isActive: () -> Boolean): String =
            translateNative(
                handle, prompt.prefix.encodeToByteArray(), text.encodeToByteArray(),
                prompt.suffix.encodeToByteArray(), Cancellation(isActive)
            ).decodeToString(throwOnInvalidSequence = true).trim()

        override fun close() {
            if (handle == 0L) return
            closeNative(handle)
            handle = 0
        }
    }

    @Keep
    private class Cancellation(private val active: () -> Boolean) {
        fun isActive() = active()
    }

    private external fun openNative(path: ByteArray, eosOverride: Int): Long
    private external fun translateNative(
        handle: Long, prefix: ByteArray, text: ByteArray, suffix: ByteArray, cancellation: Cancellation
    ): ByteArray
    private external fun closeNative(handle: Long)
}
