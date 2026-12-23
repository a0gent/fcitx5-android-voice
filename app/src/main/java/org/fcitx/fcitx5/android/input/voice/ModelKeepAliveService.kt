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
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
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
        if (!VoiceInputPreferences.keepModelReady()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            checkNotNull(VoiceInputPreferences.readyLocalModel())
            promoteToForeground()
        } catch (failure: RuntimeException) {
            startFailed(this, failure)
            stopSelf(startId)
            return START_NOT_STICKY
        }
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
                if (stopSelfResult(startId)) startFailed(this@ModelKeepAliveService, failure)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground() {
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
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundType(Build.VERSION.SDK_INT))
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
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

        internal fun foregroundType(sdk: Int) =
            if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0

        fun start(context: Context) {
            if (!VoiceInputPreferences.keepModelReady()) return
            try {
                checkNotNull(VoiceInputPreferences.readyLocalModel())
                // ContextCompat delegates to startService before Android O.
                val intent = Intent(context, ModelKeepAliveService::class.java)
                checkNotNull(ContextCompat.startForegroundService(context, intent))
            } catch (failure: RuntimeException) {
                startFailed(context, failure)
            }
        }

        private fun startFailed(context: Context, failure: Exception) {
            Timber.w(failure, "Cannot keep speech model ready")
            disableRetention()
            val app = context.applicationContext
            ContextCompat.getMainExecutor(app).execute {
                Toast.makeText(app, R.string.voice_keep_ready_failed, Toast.LENGTH_SHORT).show()
            }
        }

        fun stop(context: Context) {
            disableRetention()
            context.stopService(Intent(context, ModelKeepAliveService::class.java))
        }

        private fun disableRetention() {
            VoiceInputPreferences.setKeepModelReady(false)
            executor.execute {
                if (!VoiceInputPreferences.keepModelReady()) releaseUnusedModels(null)
            }
        }

        internal fun <T> openForModel(model: LocalVoiceModelOption, open: () -> T): T =
            synchronized(modelLock) {
                check(!LocalVoiceModelDownloader.isUpdating(model)) {
                    "A selected local voice model is being updated"
                }
                releaseUnusedModels(model)
                open()
            }

        /**
         * Runs [block] under the recognizer lock without evicting other cached models, for
         * engine-host requests from peer apps (see [VoiceLocalEngineProvider]).
         */
        internal fun <T> withModelLock(model: LocalVoiceModelOption, block: () -> T): T =
            synchronized(modelLock) {
                check(!LocalVoiceModelDownloader.isUpdating(model)) {
                    "A selected local voice model is being updated"
                }
                block()
            }

        private fun releaseUnusedModels(model: LocalVoiceModelOption?) {
            synchronized(modelLock) {
                SherpaRecognizerCaches.releaseExcept(model)
            }
        }

        internal fun onTrimMemory(level: Int) {
            if (SherpaRecognizerCaches.shouldReleaseOnTrimMemory(level)) releaseForMemoryPressure()
        }

        internal fun releaseForMemoryPressure() {
            executor.execute { releaseUnusedModels(null) }
        }

        // Dictation closes its recognizer and post-processor before releasing recognitionSession.
        // Keep peer engines excluded until the files have also been removed.
        internal suspend fun <T> withoutModelEngines(model: DownloadableVoiceModel, block: () -> T): T =
            recognitionSession.withLock {
                when (model) {
                    is LocalVoiceModelOption -> synchronized(modelLock) {
                        VoiceLocalEngineProvider.releaseForDeletion(model, block)
                    }
                    else -> VoiceLocalEngineProvider.releaseForDeletion(model, block)
                }
            }

        private fun prewarmModel(model: LocalVoiceModelOption) {
            SherpaRecognizerCaches.offline.prewarm(model, SenseVoiceSmallVoiceBackend::createRecognizer)
        }
    }
}
