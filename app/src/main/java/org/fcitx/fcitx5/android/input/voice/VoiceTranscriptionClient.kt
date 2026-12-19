/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class VoiceTranscriptionClient {
    internal fun transcribeWithOpenAI(
        audio: File,
        hotwords: List<String>,
        targetLanguage: String,
        config: OpenAIVoiceConfig
    ): String {
        val prompt = transcriptionPrompt(hotwords, targetLanguage)
        val audioBase64 = Base64.encodeToString(audio.readBytes(), Base64.NO_WRAP)
        val body = buildJsonObject {
            put("model", JsonPrimitive(config.audioModel))
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", JsonPrimitive("user"))
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", JsonPrimitive("text"))
                            put("text", JsonPrimitive(prompt))
                        })
                        add(buildJsonObject {
                            put("type", JsonPrimitive("input_audio"))
                            put("input_audio", buildJsonObject {
                                put("data", JsonPrimitive(audioBase64))
                                put("format", JsonPrimitive("wav"))
                            })
                        })
                    })
                })
            })
        }.toString()
        return openAICompletion(config, body)
    }

    internal fun correctWithOpenAI(config: OpenAIVoiceConfig, message: String): String {
        val body = buildJsonObject {
            put("model", JsonPrimitive(config.textModel))
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", JsonPrimitive("system"))
                    put("content", JsonPrimitive(VoiceTextCorrection.SystemPrompt))
                })
                add(buildJsonObject {
                    put("role", JsonPrimitive("user"))
                    put("content", JsonPrimitive(message))
                })
            })
        }.toString()
        return openAICompletion(config, body)
    }

    private fun openAICompletion(config: OpenAIVoiceConfig, body: String): String {
        require(config.apiKey.isNotEmpty()) { "OpenAI API key is not configured" }
        val response = post(config.chatEndpoint, config.apiKey, "application/json") {
            it.write(body.toByteArray())
        }
        return Json.parseToJsonElement(response).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty().trim()
    }

    fun transcribeWithZhipu(audio: File, hotwords: List<String>, key: String): String {
        require(key.isNotEmpty()) { "Zhipu API key is not configured" }
        val boundary = "FcitxVoice-${UUID.randomUUID()}"
        Timber.d(
            "Zhipu request: model=glm-asr-2512 hotwords=%s audioBytes=%d",
            hotwords,
            audio.length()
        )
        val response = post(ZhipuEndpoint, key, "multipart/form-data; boundary=$boundary") { raw ->
            val writer = BufferedWriter(OutputStreamWriter(raw, Charsets.UTF_8))
            fun field(name: String, value: String) {
                writer.append("--$boundary\r\n")
                writer.append("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                writer.append(value).append("\r\n")
            }
            field("model", "glm-asr-2512")
            hotwords.forEach { field("hotwords", it) }
            writer.append("--$boundary\r\n")
            writer.append("Content-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\n")
            writer.append("Content-Type: audio/wav\r\n\r\n")
            writer.flush()
            audio.inputStream().use { it.copyTo(raw) }
            raw.write("\r\n--$boundary--\r\n".toByteArray())
        }
        Timber.d("Zhipu response: %s", response)
        return Json.parseToJsonElement(response).jsonObject["text"]
            ?.jsonPrimitive?.contentOrNull.orEmpty().trim()
    }

    internal fun transcriptionPrompt(
        hotwords: List<String>,
        targetLanguage: String
    ): String = buildString {
        append("Hotwords: ")
        append(hotwords.joinToString(", "))
        append("\nOutput language: ")
        append(voiceLanguageName(targetLanguage) ?: "the spoken language")
    }

    private fun post(endpoint: String, key: String, contentType: String, write: (OutputStream) -> Unit): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 30_000
            readTimeout = 90_000
            setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", contentType)
        }
        return try {
            connection.outputStream.use(write)
            readResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun readResponse(connection: HttpURLConnection): String {
        val status = connection.responseCode
        val body = (if (status in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (status !in 200..299) {
            throw IllegalStateException("HTTP $status: $body")
        }
        return body
    }

    companion object {
        private const val ZhipuEndpoint = "https://open.bigmodel.cn/api/paas/v4/audio/transcriptions"
    }
}
