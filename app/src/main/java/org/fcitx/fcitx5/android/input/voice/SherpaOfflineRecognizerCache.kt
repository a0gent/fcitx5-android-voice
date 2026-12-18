/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.ComponentCallbacks2
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal data class SherpaCacheKey(
    val model: LocalVoiceModelOption,
    val hotwords: List<String>
) {
    companion object {
        fun forModel(model: LocalVoiceModelOption, hotwords: List<String>): SherpaCacheKey =
            SherpaCacheKey(
                model = model,
                hotwords = if (model == LocalVoiceModelOption.SenseVoiceSmall) emptyList() else hotwords
            )
    }
}

internal class OfflineRecognizerCache<T : Any>(
    private val releaseAction: (T) -> Unit,
    private val scheduler: ScheduledExecutorService = defaultScheduler(),
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS
) {
    private val lock = Any()
    private var cachedKey: SherpaCacheKey? = null
    private var cachedRecognizer: T? = null
    private var idleFuture: ScheduledFuture<*>? = null

    fun acquire(model: LocalVoiceModelOption, hotwords: List<String>, factory: () -> T): T =
        synchronized(lock) {
            cancelIdleLocked()
            val key = SherpaCacheKey.forModel(model, hotwords)
            val existing = cachedRecognizer
            if (existing != null && cachedKey == key) {
                return existing
            }
            releaseLocked()
            val created = factory()
            cachedKey = key
            cachedRecognizer = created
            created
        }

    fun prewarm(model: LocalVoiceModelOption, hotwords: List<String>, factory: () -> T) {
        acquire(model, hotwords, factory)
    }

    fun scheduleIdleRelease(keepAlive: Boolean) {
        if (keepAlive) return
        synchronized(lock) {
            cancelIdleLocked()
            if (cachedRecognizer == null) return
            idleFuture = scheduler.schedule({ release() }, idleTimeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    fun release() {
        val toRelease: T?
        synchronized(lock) {
            cancelIdleLocked()
            toRelease = cachedRecognizer
            cachedRecognizer = null
            cachedKey = null
        }
        toRelease?.let(releaseAction)
    }

    fun onTrimMemory(level: Int) {
        if (shouldReleaseOnTrimMemory(level)) {
            release()
        }
    }

    internal fun isCached(model: LocalVoiceModelOption, hotwords: List<String>): Boolean =
        synchronized(lock) {
            cachedRecognizer != null && cachedKey == SherpaCacheKey.forModel(model, hotwords)
        }

    internal fun hasCached(): Boolean = synchronized(lock) { cachedRecognizer != null }

    private fun releaseLocked() {
        val existing = cachedRecognizer
        cachedRecognizer = null
        cachedKey = null
        existing?.let(releaseAction)
    }

    private fun cancelIdleLocked() {
        idleFuture?.cancel(false)
        idleFuture = null
    }

    companion object {
        const val DEFAULT_IDLE_TIMEOUT_MS = 180_000L

        fun shouldReleaseOnTrimMemory(level: Int): Boolean =
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

        private fun defaultScheduler(): ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "sherpa-recognizer-cache-idle").apply { isDaemon = true }
            }
    }
}

internal object SherpaOfflineRecognizerCache {
    private val cache = OfflineRecognizerCache<OfflineRecognizer>(
        releaseAction = { it.release() }
    )

    fun acquire(model: LocalVoiceModelOption, hotwords: List<String>, factory: () -> OfflineRecognizer): OfflineRecognizer =
        cache.acquire(model, hotwords, factory)

    fun prewarm(model: LocalVoiceModelOption, hotwords: List<String>, factory: () -> OfflineRecognizer) =
        cache.prewarm(model, hotwords, factory)

    fun scheduleIdleRelease() =
        cache.scheduleIdleRelease(VoiceInputPreferences.keepModelReady())

    fun release() = cache.release()

    fun onTrimMemory(level: Int) = cache.onTrimMemory(level)
}
