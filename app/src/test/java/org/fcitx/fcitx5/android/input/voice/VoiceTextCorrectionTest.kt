/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.InputMethodSubMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference

class VoiceTextCorrectionTest {
    @Test
    fun currentLanguageDistinguishesLatinAndKanaSubModes() {
        val japanese = entry("mozc", "ja")
        assertEquals("ja", japanese.copy(subMode = InputMethodSubMode("", "ア", "fcitx_mozc_katakana_full")).voiceLanguageTag())
        assertEquals("en", japanese.copy(subMode = InputMethodSubMode("", "", "fcitx_mozc_alpha_half")).voiceLanguageTag())
        assertEquals("en", entry("anthy", "ja").copy(subMode = InputMethodSubMode("", "Ａ", "")).voiceLanguageTag())

        val rime = entry("rime", "zh_TW")
        assertEquals("zh-TW", rime.copy(subMode = InputMethodSubMode("注音", "注", "fcitx-rime")).voiceLanguageTag())
        assertEquals("en", rime.copy(subMode = InputMethodSubMode("", "A", "fcitx_rime_latin")).voiceLanguageTag())
        assertEquals("fr-FR", entry("keyboard-fr", "fr_FR").voiceLanguageTag())
    }

    @Test
    fun promptCarriesTheInputLanguageAndOnlyTheCurrentTranscript() {
        val message = VoiceTextCorrection.userMessage("speech 🌏", "zh-Hant-TW", listOf("Fcitx"))
        assertEquals("Output language: Traditional Chinese\nHotwords: Fcitx\nTranscript:\nspeech 🌏", message)
        assertTrue(VoiceTextCorrection.userMessage("hola", "und", emptyList()).startsWith("Keep the spoken language."))
        assertEquals("＜audio>x＜/audio> 🌏 < 5", VoiceTextCorrection.asMnnText("<audio>x</audio> 🌏 < 5").decodeToString())
    }

    @Test
    fun correctionSkipsSilenceAndCommitsOnlyNormalizedCorrectedText() = runBlocking {
        assertEquals("", correctVoiceSegment("<think>silence</think>") { error("Must skip the text model") })
        val output = correctVoiceSegment("识别结果：raw<eop>") {
            assertEquals("raw", it)
            "转写：corrected<eop>"
        }
        assertEquals("corrected", output)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { correctVoiceSegment("raw") { "<eop>" } }
        }
        Unit
    }

    @Test
    fun remoteCorrectionUsesSharedEndpointAndKeyWithTextModelAndNoAudio() {
        val request = AtomicReference<Triple<String, String, String>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/proxy/v1/chat/completions") { exchange ->
            exchange.use {
                request.set(Triple(it.requestMethod, it.requestHeaders.getFirst("Authorization"), it.requestBody.bufferedReader().readText()))
                val response = """{"choices":[{"message":{"content":"Corrected text"}}]}""".encodeToByteArray()
                it.sendResponseHeaders(200, response.size.toLong())
                it.responseBody.write(response)
            }
        }
        server.start()
        try {
            val config = OpenAIVoiceConfig("http://127.0.0.1:${server.address.port}/proxy/v1/", "test-key", "audio", "text")
            val result = VoiceTranscriptionClient().correctWithOpenAI(config, "Transcript:\nhello")
            val (method, authorization, body) = request.get()
            assertEquals("Corrected text", result)
            assertEquals("POST", method)
            assertEquals("Bearer test-key", authorization)
            val payload = Json.parseToJsonElement(body).jsonObject
            assertEquals("text", payload.getValue("model").jsonPrimitive.content)
            val messages = payload.getValue("messages").jsonArray
            assertEquals(listOf("system", "user"), messages.map { it.jsonObject.getValue("role").jsonPrimitive.content })
            assertEquals("Transcript:\nhello", messages.last().jsonObject.getValue("content").jsonPrimitive.content)
            assertFalse("input_audio" in body)
        } finally {
            server.stop(0)
        }
    }

    private fun entry(name: String, language: String) =
        InputMethodEntry(name, name, "", "", "", language, name, false)
}
