/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.Closeable

internal class VoicePostProcessor(
    private val model: VoicePostProcessingModel?,
    private val language: String,
    private val onFailure: (Exception) -> Unit
) : Closeable {
    private var translator: LocalLlamaEngine.Translator? = null
    private var failed = false

    /**
     * Translates [transcript] into the keyboard language. [asrLanguage] is the recognizer's
     * language label (SenseVoice `<|zh|>` etc.); together with script detection it becomes
     * the explicit source language of the translation prompt.
     */
    suspend fun process(
        transcript: String,
        asrLanguage: String? = null,
        onPartial: ((String) -> Unit)? = null
    ): String {
        if (model == null || transcript.isBlank() || failed) return transcript
        val source = resolveTranscriptLanguage(asrLanguage, transcript)
        val prompt = model.prompt(language, source) ?: return transcript
        if (isSourceSameAsTarget(source, language) || looksLikeTerm(transcript)) return transcript
        return try {
            withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                val engine = translator ?: LocalLlamaEngine.open(model).also { translator = it }
                engine.translate(transcript, prompt, onPartial) { context.isActive }
                    .also { check(it.isNotBlank()) { "The translation model returned no text" } }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            failed = true
            withContext(Dispatchers.IO) { close() }
            onFailure(failure)
            transcript
        }
    }

    override fun close() {
        translator?.close()
        translator = null
    }
}

internal fun looksLikeTerm(transcript: String): Boolean {
    if (detectTranscriptLanguage(transcript) != "en") return false
    val letterWords = transcript.trim()
        .split(Regex("\\s+"))
        .map { it.trim { ch -> !ch.isLetterOrDigit() } }
        .filter { word -> word.any { it.isLetter() } }
    if (letterWords.isEmpty()) return false
    return letterWords.all { word ->
        word.any { it.isDigit() } || word.zipWithNext().any { (a, b) -> a.isLowerCase() && b.isUpperCase() }
    }
}
