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
    fun isReady() = LocalVoiceModel.isReady()

    fun prewarm() = prewarm(VoiceInputPreferences.hotwords())

    fun prewarm(hotwords: List<String>) {
        check(isReady()) { "The local MNN model is not installed" }
        val systemPrompt = systemPrompt(hotwords)
        Timber.d("MNN prewarm request: config=%s system=%s", LocalVoiceModel.configFile().absolutePath, systemPrompt)
        prewarmNative(
            LocalVoiceModel.configFile().absolutePath,
            systemPrompt
        )
        Timber.d("MNN prewarm response: ready")
    }

    fun transcribe(
        audio: File,
        targetLanguage: String,
        onPartial: (String) -> Unit
    ): String {
        check(isReady()) { "The local MNN model is not installed" }
        val instruction = audioMessage(audio.absolutePath, targetLanguage)
        Timber.d(
            "MNN request: config=%s audio=%s prompt=%s",
            LocalVoiceModel.configFile().absolutePath,
            audio.absolutePath,
            instruction
        )
        return runCatching {
            transcribeNative(
                instruction,
                PartialOutput(onPartial)
            ).decodeToString().trim()
        }.onSuccess {
            Timber.d("MNN response: %s", it)
        }.onFailure {
            Timber.e(it, "MNN response error")
        }.getOrThrow()
    }

    private external fun transcribeNative(audioMessage: String, output: PartialOutput): ByteArray

    internal fun systemPrompt(hotwords: List<String>) = """
        Transcribe audio, output the spoken words with punctuation
        Examples:
        原样
        <- one plus one?
        -> one plus one?
        不完整不加句末标点
        <- 给妈妈
        -> 给妈妈
        完整加标点
        <- 打电话问要不要伞
        -> 打电话，问要不要伞。
    """.trimIndent().let { prompt ->
        if (hotwords.isEmpty()) prompt else "$prompt\nHotwords: ${hotwords.joinToString(", ")}"
    }

    internal fun audioMessage(audioPath: String, targetLanguage: String): String {
        val locale = Locale.forLanguageTag(targetLanguage.replace('_', '-'))
        val language = when (locale.language) {
            "zh" -> "中文"
            "en" -> "英文"
            else -> locale.getDisplayLanguage(Locale.SIMPLIFIED_CHINESE)
        }
        return "<audio>$audioPath</audio>\n输出$language"
    }

    fun beginSession(hotwords: List<String>) {
        check(isReady()) { "The local MNN model is not installed" }
        val systemPrompt = systemPrompt(hotwords)
        Timber.d("MNN begin session request: system=%s", systemPrompt)
        beginSessionNative(
            LocalVoiceModel.configFile().absolutePath,
            systemPrompt
        )
        Timber.d("MNN begin session response: ready")
    }

    fun finishChunk() {
        Timber.d("MNN finish chunk request")
        finishChunkNative()
        Timber.d("MNN finish chunk response: finished")
    }

    fun endSession() {
        Timber.d("MNN end session request")
        endSessionNative()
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

    fun unload() {
        Timber.d("MNN unload request")
        unloadNative()
        Timber.d("MNN unload response: released")
    }

    private external fun prewarmNative(configPath: String, systemPrompt: String)
    private external fun beginSessionNative(configPath: String, systemPrompt: String)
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
