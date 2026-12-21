/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import app.localmodel.kit.model.LocalModelCatalog
import app.localmodel.kit.model.ModelCategory
import app.localmodel.kit.peer.PeerRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLocalModelKitTest {
    private val releasePackage = "org.fcitx.fcitx5.android.voice"
    private val debugPackage = "org.fcitx.fcitx5.android.voice.debug"
    private val flashTranslate = PeerRegistry.builtins.single { it.packageName == "app.flashtranslate" }

    @Test
    fun everyVoiceModelResolvesInTheSharedCatalogUnderItsLegacyDirectory() {
        // The kit's private fallback is files/models/<dir>, the IME's pre-kit layout, so
        // existing installs keep working until storage access is granted and migrated.
        val legacyDirs = mapOf(
            LocalVoiceModelOption.SenseVoiceSmall to "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
            LocalVoiceModelOption.Zipformer to "sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20",
            VoicePostProcessingModel.Plamo to "plamo-3-translate-0.8b-q4-k-m",
            VoicePostProcessingModel.HyMtQ4 to "hy-mt3-1.8b-q4-k-m",
            VoicePostProcessingModel.IndexTranslate to "index-translate-2b-q4-k-m"
        )
        for ((model, dir) in legacyDirs) {
            assertEquals(model.id, model.catalogModel.id)
            assertEquals(dir, model.catalogModel.directoryName)
        }
        assertTrue(LocalVoiceModelOption.entries.all { it.catalogModel.category == ModelCategory.ASR })
        assertTrue(VoicePostProcessingModel.entries.all { it.catalogModel.category == ModelCategory.TRANSLATE })
        assertEquals(239_233_841L + 315_894L, LocalModelCatalog.senseVoiceSmall.totalBytes)
    }

    @Test
    fun theImeHostsSenseVoiceAndPlamo() {
        assertEquals(
            setOf(LocalModelCatalog.senseVoiceSmall.id, LocalModelCatalog.plamoTranslate.id),
            VoiceLocalEngineProvider.supportedModelIds
        )
        val config = VoiceLocalModelKit.config(releasePackage, debug = false)
        assertSame(VoiceLocalEngineProvider, config.engineProvider)
        assertFalse(config.allowDebugSelfSigned)
        assertTrue(VoiceLocalModelKit.config(debugPackage, debug = true).allowDebugSelfSigned)
    }

    @Test
    fun theForkPackageRanksAboveFlashTranslate() {
        val builtin = PeerRegistry.builtins.single { it.packageName == releasePackage }
        assertEquals(VoiceLocalModelKit.HostPriority, builtin.priority)
        assertTrue(builtin.priority < flashTranslate.priority)
        // Release package is a built-in peer so no extraPeer is needed; debug build uses selfPeer.
        assertNull(VoiceLocalModelKit.selfPeer(releasePackage))
        assertEquals(emptyList<Any>(), VoiceLocalModelKit.config(releasePackage, false).extraPeers)
        val debugSelf = VoiceLocalModelKit.selfPeer(debugPackage)!!
        assertEquals(VoiceLocalModelKit.HostPriority, debugSelf.priority)
        assertEquals(builtin.sha256, debugSelf.sha256)
        assertEquals(listOf(debugSelf), VoiceLocalModelKit.config(debugPackage, true).extraPeers)
        // The IME never defers to Flash Translate, while Flash Translate elects the IME.
        assertNull(PeerRegistry.higherPriorityThan(listOf(flashTranslate, builtin), releasePackage, builtin.priority))
        assertEquals(builtin, PeerRegistry.higherPriorityThan(listOf(builtin), flashTranslate.packageName, flashTranslate.priority))
    }

    @Test
    fun engineHostRejectsModelsItDoesNotHost() {
        assertFalse(VoiceLocalEngineProvider.prewarm("zipformer-zh-en"))
        assertFalse(VoiceLocalEngineProvider.prewarm("unknown"))
        val error = runCatching {
            VoiceLocalEngineProvider.translateText("hy-mt3-1.8b-q4-k-m", "你好", "zh", "en", "", "")
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals("", VoiceLocalEngineProvider.translateText(LocalModelCatalog.plamoTranslate.id, "", "zh", "en", "", ""))
    }

    @Test
    fun pcm16IsDecodedLittleEndian() {
        val bytes = byteArrayOf(0x00, 0x80.toByte(), 0xff.toByte(), 0x7f, 0x00, 0x00, 0x00, 0x40, 0x01)
        assertArrayEquals(
            floatArrayOf(-1f, 32767f / 32768f, 0f, 0.5f),
            readPcm16(bytes.inputStream()),
            0f
        )
    }
}
