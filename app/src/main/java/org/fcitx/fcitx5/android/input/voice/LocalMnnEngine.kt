/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import androidx.annotation.Keep
import timber.log.Timber
import java.io.File
import java.nio.charset.CharacterCodingException
import java.util.Locale

object LocalMnnEngine {
    private var modelLoaded = false
    private var sessionActive = false
    private var unloadPending = false

    private val nativeLibrary by lazy { System.loadLibrary("native-lib") }

    fun isReady() = LocalVoiceModel.isReady()

    @Synchronized
    internal fun prewarm(systemPrompt: String) {
        check(isReady()) { "The local MNN model is not installed" }
        Timber.d("MNN prewarm request: config=%s system=%s", LocalVoiceModel.configFile().absolutePath, systemPrompt)
        nativeLibrary
        modelLoaded = true
        prewarmNative(
            LocalVoiceModel.configFile().absolutePath,
            systemPrompt
        )
        Timber.d("MNN prewarm response: ready")
    }

    fun transcribe(
        audio: File,
        targetLanguage: String,
        retry: Boolean,
        onPartial: (String) -> Unit
    ): String {
        check(isReady()) { "The local MNN model is not installed" }
        val instruction = audioMessage(audio.absolutePath, if (retry) targetLanguage else null)
        Timber.d(
            "MNN request: config=%s audio=%s prompt=%s",
            LocalVoiceModel.configFile().absolutePath,
            audio.absolutePath,
            instruction
        )
        return runCatching {
            transcribeNative(
                instruction,
                retry,
                PartialOutput(onPartial)
            ).decodeToString().trim()
        }.onSuccess {
            Timber.d("MNN response: %s", it)
        }.onFailure {
            Timber.e(it, "MNN response error")
        }.getOrThrow()
    }

    private external fun transcribeNative(audioMessage: String, retry: Boolean, output: PartialOutput): ByteArray

    @Synchronized
    internal fun correctText(message: String): String {
        check(isReady()) { "The local MNN model is not installed" }
        check(!sessionActive) { "MNN audio session is still active" }
        nativeLibrary
        modelLoaded = true
        return correctTextNative(
            LocalVoiceModel.configFile().absolutePath,
            VoiceTextCorrection.SystemPrompt,
            VoiceTextCorrection.asMnnText(message)
        ).decodeToString().trim()
    }

    private external fun correctTextNative(configPath: String, systemPrompt: String, message: ByteArray): ByteArray

    internal fun systemPrompt(hotwords: List<String>) = """
        Transcribe audio, output the spoken words with punctuation
    """.trimIndent().let { prompt ->
        if (hotwords.isEmpty()) prompt else "$prompt\nHotwords: ${hotwords.joinToString(", ")}"
    }

    internal fun languageMessage(targetLanguage: String): String {
        val locale = Locale.forLanguageTag(targetLanguage.replace('_', '-'))
        val language = when (locale.language) {
            "zh" -> if (voiceLanguageName(targetLanguage) == "Traditional Chinese") "繁體中文" else "简体中文"
            "en" -> "English"
            "" -> "the spoken language"
            else -> locale.getDisplayLanguage(Locale.SIMPLIFIED_CHINESE)
        }
        return buildString {
            append("Output language: $language")
            when (locale.language) {
                "zh" -> append("\nExamples:\n<- one plus one?\n-> 一加一?")
                "en" -> append("\nExamples:\n<- 一加一?\n-> one plus one?")
            }
        }
    }

    internal fun audioMessage(audioPath: String, retryLanguage: String? = null) = buildString {
        append("<audio>$audioPath</audio>")
        if (retryLanguage != null) append("\n" + languageMessage(retryLanguage).lineSequence().first())
    }

    @Synchronized
    fun beginSession(hotwords: List<String>, targetLanguage: String) {
        check(isReady()) { "The local MNN model is not installed" }
        val systemPrompt = systemPrompt(hotwords)
        val languageMessage = languageMessage(targetLanguage)
        Timber.d("MNN begin session request: system=%s language=%s", systemPrompt, languageMessage)
        nativeLibrary
        modelLoaded = true
        beginSessionNative(
            LocalVoiceModel.configFile().absolutePath,
            systemPrompt,
            languageMessage
        )
        sessionActive = true
        Timber.d("MNN begin session response: ready")
    }

    fun finishChunk() {
        Timber.d("MNN finish chunk request")
        finishChunkNative()
        Timber.d("MNN finish chunk response: finished")
    }

    @Synchronized
    fun endSession() {
        Timber.d("MNN end session request")
        endSessionNative()
        sessionActive = false
        if (unloadPending) unload()
        Timber.d("MNN end session response: ended")
    }

    @Keep
    class PartialOutput(private val accept: (String) -> Unit) {
        fun onPartial(bytes: ByteArray) {
            val text = try {
                bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                // A token can end inside a UTF-8 character; wait for the next snapshot.
                return
            }
            Timber.d("MNN partial response: %s", text)
            accept(text)
        }
    }

    @Synchronized
    fun unload() {
        unloadPending = sessionActive
        if (sessionActive) return
        if (!modelLoaded) return
        Timber.d("MNN unload request")
        unloadNative()
        modelLoaded = false
        Timber.d("MNN unload response: released")
    }

    private external fun prewarmNative(configPath: String, systemPrompt: String)
    private external fun beginSessionNative(configPath: String, systemPrompt: String, languageMessage: String)
    private external fun finishChunkNative()
    private external fun endSessionNative()
    private external fun unloadNative()
}

object LocalVoiceModel {
    private val directory: File
        get() = org.fcitx.fcitx5.android.utils.appContext.filesDir
            .resolve("models/Qwen2.5-Omni-3B-MNN")

    fun configFile() = directory.resolve("config.json")

    fun isReady() = Files.all { directory.resolve(it.name).length() == it.size }

    fun directory() = directory

    data class ModelFile(val name: String, val size: Long)

    val Files = listOf(
        ModelFile("config.json", 586),
        ModelFile("llm_config.json", 2_188),
        ModelFile("tokenizer.txt", 3_193_458),
        ModelFile("embeddings_bf16.bin", 622_329_856),
        ModelFile("llm.mnn", 573_936),
        ModelFile("llm.mnn.json", 2_407_046),
        ModelFile("llm.mnn.weight", 1_737_291_202),
        ModelFile("audio.mnn", 440_544),
        ModelFile("audio.mnn.weight", 368_027_842)
    )
}
