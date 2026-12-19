/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

internal object VoiceTextCorrection {
    const val SystemPrompt = "Correct transcription errors and smooth the wording without changing the meaning. " +
        "Translate if needed. Return only the resulting text."

    fun userMessage(text: String, language: String, hotwords: List<String>) = buildString {
        appendLine(voiceLanguageName(language)?.let { "Output language: $it" } ?: "Keep the spoken language.")
        if (hotwords.isNotEmpty()) appendLine("Hotwords: ${hotwords.joinToString(", ")}")
        appendLine("Transcript:")
        append(text)
    }

    // Omni interprets literal media tags as paths or URLs and the tokenizer reserves chat markers.
    fun asMnnText(message: String): ByteArray =
        message.replace(nativeMarkup) { it.value.replaceFirst('<', '＜') }.encodeToByteArray()

    private val nativeMarkup = Regex("<(?=/?(?:audio|img|video|hw)>|\\|)")
}

internal suspend fun correctVoiceSegment(raw: String, correct: suspend (String) -> String): String {
    val transcript = VoiceTranscriptionNormalizer.normalize(raw)
    if (transcript.isBlank()) return ""
    val corrected = VoiceTranscriptionNormalizer.normalize(correct(transcript))
    check(corrected.isNotBlank()) { "The text correction model returned no text" }
    return corrected
}
