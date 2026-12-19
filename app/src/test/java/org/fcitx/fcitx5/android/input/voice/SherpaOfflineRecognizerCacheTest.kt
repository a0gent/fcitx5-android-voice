/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SherpaOfflineRecognizerCacheTest {
    private val senseVoice = SherpaCacheKey(LocalVoiceModelOption.SenseVoiceSmall)
    private val keepReady = { true }

    @Test
    fun `prewarm reuses the same model and hotwords`() {
        val cache = SherpaRecognizerCache<Any>({})
        val key = SherpaCacheKey.forModel(LocalVoiceModelOption.FunAsrNano, listOf("fcitx"))
        val warmed = Any()
        cache.prewarm(key) { warmed }
        cache.acquire(key, keepReady) { error("unexpected reload") }.use {
            assertSame(warmed, it.recognizer)
        }
    }

    @Test
    fun `only Fun-ASR-Nano uses hotwords in the cache key`() {
        for (model in LocalVoiceModelOption.entries) {
            val first = SherpaCacheKey.forModel(model, listOf("a"))
            val second = SherpaCacheKey.forModel(model, listOf("b", "c"))
            assertEquals(model != LocalVoiceModelOption.FunAsrNano, first == second)
        }
    }

    @Test
    fun `model switch and hotword change release idle recognizers`() {
        val released = mutableListOf<Any>()
        val cache = SherpaRecognizerCache<Any>({ released.add(it) })
        val first = Any()
        val second = Any()
        cache.prewarm(senseVoice) { first }
        cache.prewarm(SherpaCacheKey.forModel(LocalVoiceModelOption.FunAsrNano, listOf("alpha"))) { second }
        cache.prewarm(SherpaCacheKey.forModel(LocalVoiceModelOption.FunAsrNano, listOf("beta"))) { Any() }
        assertEquals(listOf(first, second), released)
    }

    @Test
    fun `eviction releases an active recognizer only after its last lease closes`() {
        val released = mutableListOf<Any>()
        val cache = SherpaRecognizerCache<Any>({ released.add(it) })
        val first = cache.acquire(senseVoice, keepReady, ::Any)
        val second = cache.acquire(senseVoice, keepReady, ::Any)
        cache.releaseExcept(emptySet())
        val replacement = cache.acquire(senseVoice, keepReady, ::Any)
        assertSame(first.recognizer, second.recognizer)
        assertNotSame(first.recognizer, replacement.recognizer)
        first.close()
        first.close()
        assertTrue(released.isEmpty())
        second.close()
        replacement.close()
        assertEquals(listOf(first.recognizer), released)
    }

    @Test
    fun `local Qwen correction can retain the selected sherpa recognizer`() {
        val released = mutableListOf<Any>()
        val cache = SherpaRecognizerCache<Any>({ released.add(it) })
        val recognizer = Any()
        cache.prewarm(senseVoice) { recognizer }
        cache.releaseExcept(setOf(LocalVoiceModelOption.Qwen, senseVoice.model))
        cache.acquire(senseVoice, keepReady) { error("unexpected reload") }.use {
            assertSame(recognizer, it.recognizer)
        }
        cache.releaseExcept(setOf(LocalVoiceModelOption.Qwen))
        assertEquals(listOf(recognizer), released)
    }

    @Test
    fun `prewarm cancels idle eviction and idle leases release without keep-ready`() {
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        try {
            val schedulerBlocked = CountDownLatch(1)
            val released = CountDownLatch(1)
            scheduler.execute { schedulerBlocked.await() }
            val cache = SherpaRecognizerCache<Any>({ released.countDown() }, scheduler, idleTimeoutMs = 0)
            val first = cache.acquire(senseVoice, { false }, ::Any)
            first.close()
            cache.prewarm(senseVoice) { error("unexpected reload") }
            schedulerBlocked.countDown()
            scheduler.submit {}.get(1, TimeUnit.SECONDS)
            assertEquals(1L, released.count)
            cache.acquire(senseVoice, { false }) { error("unexpected reload") }.close()
            assertTrue(released.await(1, TimeUnit.SECONDS))
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `trim responds to memory pressure without clearing on UI hidden`() {
        assertFalse(SherpaRecognizerCaches.shouldReleaseOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(SherpaRecognizerCaches.shouldReleaseOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(SherpaRecognizerCaches.shouldReleaseOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(SherpaRecognizerCaches.shouldReleaseOnTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
    }

    @Test
    fun `model picker starts with SenseVoice and preserves existing id fallback`() {
        assertEquals(
            listOf("sense-voice-small-int8", "qwen-mnn", "fun-asr-nano-2512", "zipformer-zh-en"),
            LocalVoiceModelOption.entries.map { it.id }
        )
        assertEquals(LocalVoiceModelOption.Qwen, LocalVoiceModelOption.fromId(null))
    }
}
