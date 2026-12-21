/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlamoSourceLanguageTest {
    private val dataset = "<|plamo:tag|>dataset<|plamo:msg|>translation"
    private val untaggedPrefix = "$dataset<|plamo:tag|>input<|plamo:msg|>"
    private fun taggedPrefix(code: String) =
        "$dataset<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>$code<|plamo:msg|>"

    @Test
    fun senseVoiceLabelsNormalizeToLanguageTags() {
        assertEquals("zh", senseVoiceLanguage("<|zh|>"))
        assertEquals("en", senseVoiceLanguage("<|EN|>"))
        assertEquals("yue", senseVoiceLanguage("yue"))
        assertNull(senseVoiceLanguage("<|nospeech|>"))
        assertNull(senseVoiceLanguage(""))
        assertNull(senseVoiceLanguage(null))
    }

    @Test
    fun transcriptLanguagePrefersTheRecognizerUnlessTheScriptContradictsIt() {
        assertEquals("zh", resolveTranscriptLanguage("<|zh|>", "去东直门"))
        assertEquals("zh", resolveTranscriptLanguage(null, "去东直门"))
        assertEquals("ja", resolveTranscriptLanguage("<|ja|>", "東京"))
        assertEquals("yue", resolveTranscriptLanguage("<|yue|>", "我哋去旺角"))
        // A mislabeled segment follows its script.
        assertEquals("zh", resolveTranscriptLanguage("<|en|>", "东直门"))
        assertEquals("en", resolveTranscriptLanguage("<|zh|>", "hello"))
        assertEquals("ja", resolveTranscriptLanguage("<|zh|>", "東京へ行きます"))
        assertNull(resolveTranscriptLanguage(null, "123"))
    }

    @Test
    fun plamoLanguageCodesFollowTheModelCard() {
        assertEquals("zh-hans", plamoLanguageCode("zh"))
        assertEquals("zh-hans", plamoLanguageCode("zh_CN"))
        assertEquals("zh-hans", plamoLanguageCode("zh-hans"))
        assertEquals("zh-hant", plamoLanguageCode("zh-TW"))
        assertEquals("zh-hant", plamoLanguageCode("zh-Hant"))
        assertEquals("zh-hant", plamoLanguageCode("yue"))
        assertEquals("en", plamoLanguageCode("en-US"))
        assertEquals("ja", plamoLanguageCode("ja"))
        for (unknown in listOf(null, "", " ", "auto", "und")) assertNull(unknown, plamoLanguageCode(unknown))
    }

    @Test
    fun chineseToEnglishPromptTagsTheSourceAsSimplifiedChinese() {
        val prompt = VoicePostProcessingModel.Plamo.prompt("en-US", "zh")!!
        assertEquals(taggedPrefix("zh-hans"), prompt.prefix)
        assertEquals("<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>en<|plamo:msg|>", prompt.suffix)
    }

    @Test
    fun promptWithoutAKnownSourceKeepsTheUntaggedFormat() {
        assertEquals(untaggedPrefix, VoicePostProcessingModel.Plamo.prompt("en")!!.prefix)
        assertEquals(untaggedPrefix, VoicePostProcessingModel.Plamo.prompt("en", "auto")!!.prefix)
        assertNull(VoicePostProcessingModel.Plamo.prompt("und", "zh"))
    }

    @Test
    fun otherModelsIgnoreTheSourceLanguage() {
        for (model in listOf(VoicePostProcessingModel.HyMtQ4, VoicePostProcessingModel.IndexTranslate)) {
            assertEquals(model.prompt("en"), model.prompt("en", "zh"))
        }
    }

    @Test
    fun callerSuppliedPrefixGetsTheSourceTagInjected() {
        assertEquals(taggedPrefix("zh-hans"), PlamoPrompt.withSourceLanguage(untaggedPrefix, "zh-CN"))
        assertEquals(taggedPrefix("ja"), PlamoPrompt.withSourceLanguage(taggedPrefix("ja"), "zh"))
        assertEquals(untaggedPrefix, PlamoPrompt.withSourceLanguage(untaggedPrefix, ""))
        assertEquals("custom prefix", PlamoPrompt.withSourceLanguage("custom prefix", "zh"))
    }

    @Test
    fun engineHostRequestsAlwaysCarryASourceLanguage() {
        // Flash Translate style: its own prefix/suffix, empty sourceLang.
        val suffix = "<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>en<|plamo:msg|>"
        val remote = buildPlamoPrompt("我在东直门等你", "", "en", untaggedPrefix, suffix)
        assertEquals(taggedPrefix("zh-hans"), remote.prefix)
        assertEquals(suffix, remote.suffix)
        // No prompt supplied: the IME builds it with the explicit source.
        val built = buildPlamoPrompt("东直门", "zh-Hans", "en", "", "")
        assertEquals(VoicePostProcessingModel.Plamo.prompt("en", "zh"), built)
        assertEquals(taggedPrefix("zh-hant"), buildPlamoPrompt("旺角", "yue", "en", "", "").prefix)
    }

    @Test
    fun sameLanguageComparesBaseLanguages() {
        assertTrue(isSourceSameAsTarget("zh", "zh_CN"))
        assertTrue(isSourceSameAsTarget("yue", "zh-TW"))
        assertTrue(isSourceSameAsTarget("en", "en-US"))
        assertFalse(isSourceSameAsTarget("zh", "en"))
        assertFalse(isSourceSameAsTarget(null, "en"))
        assertFalse(isSourceSameAsTarget("ja", "und"))
    }
}
