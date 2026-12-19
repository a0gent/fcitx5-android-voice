/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.ComponentCallbacks2
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import java.io.Closeable
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class SherpaCacheKey(
    val model: LocalVoiceModelOption,
    val hotwords: List<String> = emptyList()
) {
    companion object {
        fun forModel(model: LocalVoiceModelOption, hotwords: List<String>) =
            SherpaCacheKey(model, if (model == LocalVoiceModelOption.FunAsrNano) hotwords.toList() else emptyList())
    }
}

internal class SherpaRecognizerCache<T : Any>(
    private val releaseAction: (T) -> Unit,
    private val scheduler: ScheduledExecutorService = idleScheduler,
    private val idleTimeoutMs: Long = 180_000L
) {
    private class Entry<T>(val key: SherpaCacheKey, val recognizer: T) {
        var leases = 0
    }

    class Lease<T> internal constructor(val recognizer: T, private val onClose: () -> Unit) : Closeable {
        override fun close() = onClose()
    }

    private val lock = Any()
    private var cached: Entry<T>? = null
    private var idleFuture: ScheduledFuture<*>? = null
    private var idleGeneration = 0L

    fun acquire(key: SherpaCacheKey, keepReady: () -> Boolean, factory: () -> T): Lease<T> =
        synchronized(lock) {
            val entry = getOrCreateLocked(key, factory)
            entry.leases++
            var closed = false
            Lease(entry.recognizer) {
                synchronized(lock) {
                    if (!closed) {
                        closed = true
                        entry.leases--
                        if (entry.leases == 0) {
                            if (cached !== entry) releaseAction(entry.recognizer)
                            else if (!keepReady()) scheduleIdleLocked()
                        }
                    }
                }
            }
        }

    fun prewarm(key: SherpaCacheKey, factory: () -> T) {
        synchronized(lock) { getOrCreateLocked(key, factory) }
    }

    fun release(model: LocalVoiceModelOption) {
        synchronized(lock) {
            if (cached?.key?.model == model) evictLocked()
        }
    }

    fun releaseExcept(models: Set<LocalVoiceModelOption>) {
        synchronized(lock) {
            if (cached?.key?.model !in models) evictLocked()
        }
    }

    private fun getOrCreateLocked(key: SherpaCacheKey, factory: () -> T): Entry<T> {
        cancelIdleLocked()
        cached?.takeIf { it.key == key }?.let { return it }
        evictLocked()
        return Entry(key, factory()).also { cached = it }
    }

    private fun scheduleIdleLocked() {
        cancelIdleLocked()
        val generation = idleGeneration
        idleFuture = scheduler.schedule({
            synchronized(lock) {
                if (generation == idleGeneration) evictLocked()
            }
        }, idleTimeoutMs, TimeUnit.MILLISECONDS)
    }

    private fun evictLocked() {
        cancelIdleLocked()
        val previous = cached
        cached = null
        // A running session owns its native recognizer until it closes, even after eviction.
        if (previous?.leases == 0) releaseAction(previous.recognizer)
    }

    private fun cancelIdleLocked() {
        idleGeneration++
        idleFuture?.cancel(false)
        idleFuture = null
    }

    companion object {
        private val idleScheduler = ScheduledThreadPoolExecutor(1) { runnable ->
            Thread(runnable, "sherpa-recognizer-cache-idle").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }
}

internal object SherpaRecognizerCaches {
    val offline = SherpaRecognizerCache<OfflineRecognizer>(OfflineRecognizer::release)
    val online = SherpaRecognizerCache<OnlineRecognizer>(OnlineRecognizer::release)

    fun releaseExcept(models: Set<LocalVoiceModelOption>) {
        offline.releaseExcept(models)
        online.releaseExcept(models)
    }

    fun release(model: LocalVoiceModelOption) {
        offline.release(model)
        online.release(model)
    }

    @Suppress("DEPRECATION") // Older Android versions still send running-pressure levels.
    fun shouldReleaseOnTrimMemory(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
}
