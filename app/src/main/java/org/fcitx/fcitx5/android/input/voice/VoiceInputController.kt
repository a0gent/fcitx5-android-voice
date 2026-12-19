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
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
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

    private data class RecognitionRequest(
        val config: VoiceRecognitionConfig,
        val language: String,
        val hotwords: List<String>,
        val openAI: OpenAIVoiceConfig,
        val zhipuKey: String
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
        val config = VoiceInputPreferences.recognitionConfig()
        val request = RecognitionRequest(
            config, service.currentInputLanguage(), VoiceInputPreferences.hotwords(),
            VoiceInputPreferences.openAIConfig(), VoiceInputPreferences.zhipuKey()
        )
        if (config.usesOpenAI && request.openAI.apiKey.isEmpty()) {
            toast(R.string.voice_input_missing_openai_key)
            return
        }
        if (config.usesZhipu && request.zhipuKey.isEmpty()) {
            toast(R.string.voice_input_missing_zhipu_key)
            return
        }
        val missingModel = config.localModels.firstOrNull { !VoiceInputPreferences.isModelReady(it) }
        if (missingModel != null) {
            Toast.makeText(
                service,
                service.getString(R.string.voice_input_missing_local_model, service.getString(missingModel.label)),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val currentGeneration = ++generation
        runCatching {
            val backend = config.captureModel?.backend
            val active = when (backend) {
                is LocalVoiceBackend.Streaming -> {
                    val recording = recorder.startStreaming()
                    val worker = startWorker(currentGeneration) {
                        recognizeStreaming(backend, recording, currentGeneration, request)
                    }
                    ActiveSession(currentGeneration, recording, worker, null)
                }
                null, is LocalVoiceBackend.Segmented -> {
                    val directory = service.cacheDir.resolve("voice-input/session-$currentGeneration")
                    val recording = recorder.start(directory, VoiceInputPreferences.segmentSilenceMs())
                    val worker = startWorker(currentGeneration) {
                        recognizeSegments(backend, recording, request)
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
                ModelKeepAliveService.recognitionSession.withLock { recognize() }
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
        request: RecognitionRequest
    ) {
        val needsCorrection = request.config.correction != null
        val results = flow {
            ModelKeepAliveService.openForModels(request.config.localModels, backend::open).use { recognizer ->
                recognizer.recognize(recording.chunks) { result ->
                    if (result.endpoint || !needsCorrection) emit(result)
                }
            }
        }.flowOn(Dispatchers.IO)

        // A text request can take longer than an utterance. Queue endpoints in order while
        // the recognizer keeps draining PCM, without queueing interim text in correction mode.
        val updates = if (needsCorrection) results.buffer(Channel.UNLIMITED) else results
        updates.collect { result ->
            if (currentGeneration != generation) return@collect
            if (result.endpoint) {
                try {
                    commitRecognized(result.text, request)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    showFailure(failure)
                }
            } else {
                preview(result.text, service.getCodePointBeforeVoiceInsertion(), request.language)
            }
        }
    }

    private suspend fun recognizeSegments(
        backend: LocalVoiceBackend.Segmented?,
        recording: WavRecorder.Session<File>,
        request: RecognitionRequest
    ) {
        var local: SegmentRecognizer? = null
        val language = request.language
        try {
            withContext(Dispatchers.IO) {
                local = ModelKeepAliveService.openForModels(request.config.localModels) {
                    backend?.open(request.hotwords, language)
                }
            }
            for (audio in recording.chunks) {
                try {
                    if (request.config.audioLlm != null) {
                        val previous = service.getCodePointBeforeVoiceInsertion()
                        val raw = VoiceTranscriptionRetry.generate(language) { retry ->
                            currentCoroutineContext().ensureActive()
                            if (retry) clearPreviewText()
                            VoiceTranscriptionNormalizer.normalize(
                                transcribeAudioLlm(audio, local, request, previous, retry)
                            )
                        }
                        withContext(Dispatchers.IO) { local?.finishChunk() }
                        commit(raw, previous, language)
                    } else {
                        val raw = withContext(Dispatchers.IO) {
                            local?.transcribe(audio, retry = false) {}
                                ?: client.transcribeWithZhipu(audio, request.hotwords, request.zhipuKey)
                        }
                        commitRecognized(raw, request)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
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

    private suspend fun transcribeAudioLlm(
        audio: File,
        local: SegmentRecognizer?,
        request: RecognitionRequest,
        previous: Int?,
        retry: Boolean
    ): String = coroutineScope {
        if (local == null) {
            return@coroutineScope withContext(Dispatchers.IO) {
                client.transcribeWithOpenAI(audio, request.hotwords, request.language, request.openAI)
            }
        }
        val updates = Channel<String>(Channel.CONFLATED)
        val reader = launch {
            for (raw in updates) preview(raw, previous, request.language)
        }
        try {
            withContext(Dispatchers.IO) {
                local.transcribe(audio, retry) { updates.trySend(it) }
            }
        } finally {
            updates.close()
            withContext(NonCancellable) { reader.join() }
        }
    }

    private suspend fun commitRecognized(raw: String, request: RecognitionRequest) {
        val provider = request.config.correction
        val text = if (provider == null) VoiceTranscriptionNormalizer.normalize(raw)
        else correctVoiceSegment(raw) { transcript ->
            val message = VoiceTextCorrection.userMessage(transcript, request.language, request.hotwords)
            withContext(Dispatchers.IO) {
                when (provider) {
                    VoiceLlmProvider.Local -> LocalMnnEngine.correctText(message)
                    VoiceLlmProvider.OpenAI -> client.correctWithOpenAI(request.openAI, message)
                }
            }
        }
        commit(text, service.getCodePointBeforeVoiceInsertion(), request.language)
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
