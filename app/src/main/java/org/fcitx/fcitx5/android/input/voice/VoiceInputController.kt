/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import timber.log.Timber
import java.io.File

class VoiceInputController(
    private val service: FcitxInputMethodService,
    private val scope: CoroutineScope
) {
    private data class ActiveSession(
        val generation: Long,
        val recording: WavRecorder.Session<*>,
        val worker: Job,
        val directory: File?
    )

    private val recorder = WavRecorder(scope)
    private val client = VoiceTranscriptionClient()
    private var session: ActiveSession? = null
    private var generation = 0L
    private var processing = false
    private var previewText = ""

    var voiceState: VoiceState = VoiceState.Idle
        private set(value) {
            field = value
            service.onVoiceStateChanged(value)
        }

    init {
        scope.launch(Dispatchers.IO) {
            runCatching(recorder::prewarm)
                .onFailure { Timber.e(it, "Silero VAD prewarm failed") }
        }
    }

    fun start() {
        if (session != null || processing) return
        if (ContextCompat.checkSelfPermission(service, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            toast(R.string.voice_input_missing_permission)
            return
        }
        val model = VoiceInputPreferences.readyLocalModel()
        if (model == null && !VoiceInputPreferences.hasRemoteKey()) return
        val hotwords = VoiceInputPreferences.hotwords()
        if (model == LocalVoiceModelOption.Qwen) {
            scope.launch(Dispatchers.IO) {
                runCatching { LocalMnnEngine.prewarm(hotwords) }
                    .onFailure { Timber.e(it, "MNN prewarm failed") }
            }
        }
        val currentGeneration = ++generation
        val language = service.currentInputLanguage()
        runCatching {
            val backend = model?.backend
            val active = when (backend) {
                is LocalVoiceBackend.Streaming -> {
                    val recording = recorder.startStreaming()
                    val worker = startWorker(currentGeneration) {
                        recognizeStreaming(backend, recording, currentGeneration, language)
                    }
                    ActiveSession(currentGeneration, recording, worker, null)
                }
                null, is LocalVoiceBackend.Segmented -> {
                    val directory = service.cacheDir.resolve("voice-input/session-$currentGeneration")
                    val recording = recorder.start(directory)
                    val worker = startWorker(currentGeneration) {
                        recognizeSegments(backend, recording, hotwords, language)
                    }
                    ActiveSession(currentGeneration, recording, worker, directory)
                }
            }
            session = active
            voiceState = VoiceState.Recording
            active.worker.start()
        }.onFailure(::showFailure)
    }

    fun finish(cancel: Boolean) {
        val active = session ?: return
        if (cancel) {
            session = null
            cancel(active)
            return
        }
        if (processing) return

        processing = true
        voiceState = VoiceState.Processing
        scope.launch {
            withContext(Dispatchers.IO) { recorder.requestStop(active.recording) }
            awaitCleanup(active)
            if (active.generation == generation) {
                session = null
                processing = false
                voiceState = VoiceState.Idle
            }
        }
    }

    fun cancel(clearPreview: Boolean = true) {
        val active = session ?: return
        session = null
        cancel(active, clearPreview)
    }

    private fun startWorker(currentGeneration: Long, recognize: suspend () -> Unit) =
        scope.launch(start = CoroutineStart.LAZY) {
            try {
                recognize()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (currentGeneration == generation) showFailure(failure)
            } finally {
                if (currentGeneration == generation) {
                    clearPreviewText()
                    // Covers recorder errors, recognizer initialization failures and the WAV duration limit.
                    if (!processing) finish(cancel = false)
                }
            }
        }

    private suspend fun recognizeStreaming(
        backend: LocalVoiceBackend.Streaming,
        recording: WavRecorder.Session<FloatArray>,
        currentGeneration: Long,
        language: String
    ) = withContext(Dispatchers.IO) {
        ModelKeepAliveService.releaseBeforeSwitch(LocalVoiceModelOption.Zipformer)
        backend.open().use { recognizer ->
            recognizer.recognize(recording.chunks) { result ->
                withContext(Dispatchers.Main.immediate) update@{
                    if (currentGeneration != generation) return@update
                    val previous = service.getCodePointBeforeVoiceInsertion()
                    if (result.endpoint) commit(VoiceTranscriptionNormalizer.normalize(result.text), previous, language)
                    else preview(result.text, previous, language)
                }
            }
        }
    }

    private suspend fun recognizeSegments(
        backend: LocalVoiceBackend.Segmented?,
        recording: WavRecorder.Session<File>,
        hotwords: List<String>,
        language: String
    ) {
        var local: SegmentRecognizer? = null
        try {
            withContext(Dispatchers.IO) {
                val targetModel = LocalVoiceModelOption.entries.firstOrNull { it.backend == backend }
                ModelKeepAliveService.releaseBeforeSwitch(targetModel)
                local = backend?.open(hotwords, language)
            }
            for (audio in recording.chunks) {
                try {
                    val previous = service.getCodePointBeforeVoiceInsertion()
                    suspend fun transcribe(retry: Boolean): String {
                        currentCoroutineContext().ensureActive()
                        if (retry) {
                            Timber.d("Voice segment language retry: file=%s language=%s", audio.absolutePath, language)
                            clearPreviewText()
                        }
                        return transcribeSegment(audio, local, hotwords, previous, language, retry)
                    }
                    val raw = if (backend == null || backend.retryLanguage) {
                        VoiceTranscriptionRetry.generate(language) { retry ->
                            VoiceTranscriptionNormalizer.normalize(transcribe(retry))
                        }
                    } else {
                        VoiceTranscriptionNormalizer.normalize(transcribe(retry = false))
                    }
                    withContext(Dispatchers.IO) { local?.finishChunk() }
                    val text = commit(raw, previous, language)
                    if (text.isNotBlank()) {
                        Timber.d("Voice segment committed: file=%s text=%s", audio.absolutePath, text)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    showFailure(failure)
                } finally {
                    if (currentCoroutineContext().isActive) clearPreviewText()
                    withContext(NonCancellable + Dispatchers.IO) { audio.delete() }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { local?.close() }
        }
    }

    private suspend fun transcribeSegment(
        audio: File,
        local: SegmentRecognizer?,
        hotwords: List<String>,
        previous: Int?,
        language: String,
        retry: Boolean
    ): String = coroutineScope {
        val updates = Channel<String>(Channel.CONFLATED)
        val reader = launch {
            var firstPreview = true
            for (raw in updates) {
                preview(raw, previous, language)
                if (firstPreview && previewText.isNotBlank()) {
                    firstPreview = false
                    Timber.d("Voice segment first preview: file=%s text=%s", audio.absolutePath, previewText)
                }
            }
        }
        try {
            withContext(Dispatchers.IO) {
                local?.transcribe(audio, retry) { updates.trySend(it) }
                    ?: client.transcribe(audio, hotwords, language)
            }
        } finally {
            updates.close()
            withContext(NonCancellable) { reader.join() }
        }
    }

    private fun commit(raw: String, previous: Int?, language: String): String {
        val text = VoiceTranscriptionNormalizer.forInsertion(raw, previous, language)
        if (text.isNotBlank()) {
            service.commitText(text)
            previewText = ""
        } else {
            clearPreviewText()
        }
        return text
    }

    private fun preview(raw: String, previous: Int?, language: String) {
        val text = VoiceTranscriptionNormalizer.forInsertion(
            VoiceTranscriptionNormalizer.preview(raw), previous, language
        )
        if (previewText == text) return
        service.previewVoiceText(text)
        previewText = text
    }

    private fun clearPreviewText() {
        if (previewText.isNotEmpty()) service.previewVoiceText("")
        previewText = ""
    }

    private fun cancel(active: ActiveSession, clearPreview: Boolean = true) {
        processing = true
        voiceState = VoiceState.Idle
        ++generation
        if (clearPreview) clearPreviewText() else previewText = ""
        active.worker.cancel()
        recorder.abort(active.recording)
        scope.launch {
            awaitCleanup(active)
            processing = false
        }
    }

    private suspend fun awaitCleanup(active: ActiveSession) {
        active.recording.writer.join()
        active.worker.join()
        active.recording.chunks.cancel()
        withContext(Dispatchers.IO) { active.directory?.deleteRecursively() }
    }

    private fun showFailure(error: Throwable) {
        Timber.e(error, "Voice input failed")
        Toast.makeText(
            service,
            service.getString(R.string.voice_input_failed, error.message ?: error.javaClass.simpleName),
            Toast.LENGTH_LONG
        ).show()
    }

    private fun toast(message: Int) {
        Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
    }
}
