/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import timber.log.Timber
import java.util.concurrent.Executors

class ModelKeepAliveService : Service() {

    private val scope = MainScope()
    private var prewarmJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Timber.d("ModelKeepAliveService onStartCommand: action=%s flags=%d startId=%d", intent?.action, flags, startId)
        if (intent?.action == ACTION_RELEASE) {
            disableRetention()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (VoiceInputPreferences.readyLocalModel() == null || !VoiceInputPreferences.keepModelReady()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        ensureChannel()
        val releaseIntent = Intent(this, ModelKeepAliveService::class.java).apply {
            action = ACTION_RELEASE
        }
        val releasePending = PendingIntent.getService(
            this, 0, releaseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_baseline_keyboard_voice_24)
            .setContentTitle(getString(R.string.voice_input_keep_model_ready))
            .setContentText(getString(R.string.voice_input_model_keeping_ready))
            .setOngoing(true)
            .addAction(0, getString(R.string.voice_input_release_model), releasePending)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        prewarmJob?.cancel()
        prewarmJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    recognitionSession.withLock {
                        synchronized(modelLock) {
                            if (VoiceInputPreferences.keepModelReady()) {
                                val model = VoiceInputPreferences.readyLocalModel()
                                releaseUnusedModels(model)
                                model?.let(::prewarmModel)
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Timber.e(failure, "ModelKeepAliveService prewarm failed")
                if (stopSelfResult(startId)) disableRetention()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.voice_input_model_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "voice_model_keep_alive"
        private const val NOTIFICATION_ID = 2001
        private const val ACTION_RELEASE = "org.fcitx.fcitx5.android.action.RELEASE_VOICE_MODEL"
        private val executor = Executors.newSingleThreadExecutor()
        private val modelLock = Any()

        // A previous IME instance can still be closing its native session.
        internal val recognitionSession = Mutex()

        internal fun isKeepingReady(model: LocalVoiceModelOption) =
            VoiceInputPreferences.keepModelReady() && model == VoiceInputPreferences.readyLocalModel()

        fun start(context: Context) {
            if (!VoiceInputPreferences.keepModelReady() || VoiceInputPreferences.readyLocalModel() == null) return
            runCatching { context.startForegroundService(Intent(context, ModelKeepAliveService::class.java)) }
                .onFailure { Timber.w(it, "Cannot start model keep-ready service") }
        }

        fun stop(context: Context) {
            disableRetention()
            stopService(context)
        }

        private fun disableRetention() {
            VoiceInputPreferences.setKeepModelReady(false)
            executor.execute {
                if (!VoiceInputPreferences.keepModelReady()) releaseUnusedModels(null)
            }
        }

        internal fun updateSelection(context: Context) {
            executor.execute { releaseUnusedModels(VoiceInputPreferences.readyLocalModel()) }
            if (VoiceInputPreferences.keepModelReady() && VoiceInputPreferences.readyLocalModel() != null) {
                start(context)
            } else {
                stopService(context)
            }
        }

        private fun stopService(context: Context) {
            context.stopService(Intent(context, ModelKeepAliveService::class.java))
        }

        internal fun <T> openForModel(model: LocalVoiceModelOption?, open: () -> T): T =
            synchronized(modelLock) {
                check(model == null || !LocalVoiceModelDownloader.isUpdating(model)) {
                    "A selected local voice model is being updated"
                }
                releaseUnusedModels(model)
                open()
            }

        private fun releaseUnusedModels(model: LocalVoiceModelOption?) {
            synchronized(modelLock) {
                if (model != LocalVoiceModelOption.Qwen) LocalMnnEngine.unload()
                SherpaRecognizerCaches.releaseExcept(model)
            }
        }

        internal fun onTrimMemory(level: Int) {
            if (SherpaRecognizerCaches.shouldReleaseOnTrimMemory(level)) releaseForMemoryPressure()
        }

        internal fun releaseForMemoryPressure() {
            executor.execute { releaseUnusedModels(null) }
        }

        internal suspend fun suspendForModelUpdate(context: Context, model: LocalVoiceModelOption) {
            if (model == VoiceInputPreferences.selectedEngine().localModel) updateSelection(context)
            recognitionSession.withLock {
                synchronized(modelLock) {
                    if (model == LocalVoiceModelOption.Qwen) LocalMnnEngine.unload()
                    else SherpaRecognizerCaches.release(model)
                }
            }
        }

        private fun prewarmModel(model: LocalVoiceModelOption) {
            when (model) {
                LocalVoiceModelOption.Qwen -> LocalMnnEngine.prewarm(
                    LocalMnnEngine.systemPrompt(VoiceInputPreferences.hotwords(), VoiceInputPreferences.qwenPrompt())
                )
                LocalVoiceModelOption.SenseVoiceSmall -> SherpaRecognizerCaches.offline.prewarm(
                    SherpaCacheKey(model),
                    SenseVoiceSmallVoiceBackend::createRecognizer
                )
                LocalVoiceModelOption.FunAsrNano -> {
                    val hotwords = VoiceInputPreferences.hotwords()
                    SherpaRecognizerCaches.offline.prewarm(SherpaCacheKey.forModel(model, hotwords)) {
                        FunAsrNanoVoiceBackend.createRecognizer(hotwords)
                    }
                }
                LocalVoiceModelOption.Zipformer -> SherpaRecognizerCaches.online.prewarm(
                    SherpaCacheKey(model),
                    ZipformerVoiceBackend::createRecognizer
                )
            }
        }
    }
}
