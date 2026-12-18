/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SherpaOfflineRecognizerCacheTest {

    private class FakeRecognizer(val id: String) {
        var released = false
    }

    @Test
    fun `reuses cached recognizer for same model and hotwords`() {
        val cache = OfflineRecognizerCache<FakeRecognizer>(releaseAction = { it.released = true })
        var creations = 0

        val first = cache.acquire(LocalVoiceModelOption.FunAsrNano, listOf("fcitx")) {
            creations++
            FakeRecognizer("fun-$creations")
        }
        val second = cache.acquire(LocalVoiceModelOption.FunAsrNano, listOf("fcitx")) {
            creations++
            FakeRecognizer("fun-$creations")
        }

        assertSame(first, second)
        assertEquals(1, creations)
        assertFalse(first.released)
    }

    @Test
    fun `senseVoice ignores hotword changes when reusing cache`() {
        val cache = OfflineRecognizerCache<FakeRecognizer>(releaseAction = { it.released = true })
        var creations = 0

        val first = cache.acquire(LocalVoiceModelOption.SenseVoiceSmall, listOf("a")) {
            creations++
            FakeRecognizer("sv-$creations")
        }
        val second = cache.acquire(LocalVoiceModelOption.SenseVoiceSmall, listOf("b", "c")) {
            creations++
            FakeRecognizer("sv-$creations")
        }

        assertSame(first, second)
        assertEquals(1, creations)
        assertFalse(first.released)
    }

    @Test
    fun `model switch and hotword change release previous recognizer`() {
        val cache = OfflineRecognizerCache<FakeRecognizer>(releaseAction = { it.released = true })

        val senseVoice = cache.acquire(LocalVoiceModelOption.SenseVoiceSmall, emptyList()) {
            FakeRecognizer("sv")
        }
        val funAsr1 = cache.acquire(LocalVoiceModelOption.FunAsrNano, listOf("alpha")) {
            FakeRecognizer("fun1")
        }
        assertTrue(senseVoice.released)
        assertFalse(funAsr1.released)

        val funAsr2 = cache.acquire(LocalVoiceModelOption.FunAsrNano, listOf("beta")) {
            FakeRecognizer("fun2")
        }
        assertTrue(funAsr1.released)
        assertFalse(funAsr2.released)
    }

    @Test
    fun `idle timeout releases when keepAlive is false and retains when keepAlive is true`() {
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        try {
            val cache = OfflineRecognizerCache<FakeRecognizer>(
                releaseAction = { it.released = true },
                scheduler = scheduler,
                idleTimeoutMs = 30L
            )
            val kept = cache.acquire(LocalVoiceModelOption.SenseVoiceSmall, emptyList()) {
                FakeRecognizer("kept")
            }
            cache.scheduleIdleRelease(keepAlive = true)
            Thread.sleep(60L)
            assertFalse(kept.released)
            assertTrue(cache.hasCached())

            cache.scheduleIdleRelease(keepAlive = false)
            val deadline = System.currentTimeMillis() + 1000L
            while (!kept.released && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L)
            }
            assertTrue(kept.released)
            assertFalse(cache.hasCached())
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    fun `onTrimMemory releases on low memory levels`() {
        val cache = OfflineRecognizerCache<FakeRecognizer>(releaseAction = { it.released = true })
        val recognizer = cache.acquire(LocalVoiceModelOption.SenseVoiceSmall, emptyList()) {
            FakeRecognizer("sv")
        }

        cache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertFalse(recognizer.released)

        cache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        assertTrue(recognizer.released)
        assertFalse(cache.hasCached())
    }

    @Test
    fun `keepAlive is supported for all local ASR models`() {
        assertTrue(ModelKeepAliveService.canKeepAlive(LocalVoiceModelOption.Qwen))
        assertTrue(ModelKeepAliveService.canKeepAlive(LocalVoiceModelOption.SenseVoiceSmall))
        assertTrue(ModelKeepAliveService.canKeepAlive(LocalVoiceModelOption.FunAsrNano))
        assertTrue(ModelKeepAliveService.canKeepAlive(LocalVoiceModelOption.Zipformer))
        assertFalse(ModelKeepAliveService.canKeepAlive(null))
    }
}
