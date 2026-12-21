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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import java.util.concurrent.atomic.AtomicBoolean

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
        val (model, postModel) = VoiceInputPreferences.selectedModels()
        if (!VoiceInputPreferences.isModelReady(model)) {
            missingModelToast(R.string.voice_input_missing_local_model, model)
            return
        }
        val language = service.currentInputLanguage()
        val installedPostModel = postModel?.takeIf(VoiceInputPreferences::isModelReady)
        if (postModel != null && installedPostModel == null) {
            missingModelToast(R.string.voice_input_missing_post_model, postModel)
        }
        val currentGeneration = ++generation
        runCatching {
            val backend = model.backend
            val active = when (backend) {
                is LocalVoiceBackend.Streaming -> {
                    val recording = recorder.startStreaming()
                    val worker = startWorker(currentGeneration, installedPostModel, language) { postProcessor ->
                        recognizeStreaming(model, backend, recording, currentGeneration, language, postProcessor)
                    }
                    ActiveSession(currentGeneration, recording, worker, null)
                }
                is LocalVoiceBackend.Segmented -> {
                    val directory = service.cacheDir.resolve("voice-input/session-$currentGeneration")
                    val recording = recorder.start(directory, VoiceInputPreferences.segmentSilenceMs())
                    val worker = startWorker(currentGeneration, installedPostModel, language) { postProcessor ->
                        recognizeSegments(model, backend, recording, currentGeneration, language, postProcessor)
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

    private fun startWorker(
        currentGeneration: Long,
        postModel: VoicePostProcessingModel?,
        language: String,
        recognize: suspend (VoicePostProcessor) -> Unit
    ) = scope.launch(start = CoroutineStart.LAZY) {
        val postProcessor = VoicePostProcessor(postModel, language, ::showPostProcessingFailure)
        try {
            ModelKeepAliveService.recognitionSession.withLock {
                try {
                    recognize(postProcessor)
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { postProcessor.close() }
                }
            }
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
        model: LocalVoiceModelOption,
        backend: LocalVoiceBackend.Streaming,
        recording: WavRecorder.Session<FloatArray>,
        currentGeneration: Long,
        language: String,
        postProcessor: VoicePostProcessor
    ) {
        flow {
            ModelKeepAliveService.openForModel(model, backend::open).use { recognizer ->
                recognizer.recognize(recording.chunks) { emit(it) }
            }
        }.flowOn(Dispatchers.IO).collect { result ->
            if (currentGeneration != generation) return@collect
            if (result.endpoint) {
                finishTranscript(result.text, currentGeneration, language, postProcessor)
            } else {
                preview(result.text, service.getCodePointBeforeVoiceInsertion(), language)
            }
        }
    }

    private suspend fun recognizeSegments(
        model: LocalVoiceModelOption,
        backend: LocalVoiceBackend.Segmented,
        recording: WavRecorder.Session<File>,
        currentGeneration: Long,
        language: String,
        postProcessor: VoicePostProcessor
    ) {
        var local: SegmentRecognizer? = null
        try {
            withContext(Dispatchers.IO) {
                local = ModelKeepAliveService.openForModel(model, backend::open)
            }
            for (audio in recording.chunks) {
                try {
                    val segment = withContext(Dispatchers.IO) { checkNotNull(local).transcribe(audio) }
                    finishTranscript(segment.text, currentGeneration, language, postProcessor, segment.language)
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

    private suspend fun finishTranscript(
        raw: String,
        currentGeneration: Long,
        language: String,
        postProcessor: VoicePostProcessor,
        asrLanguage: String? = null
    ) {
        val transcript = VoiceTranscriptionNormalizer.normalize(raw)
        val previous = service.getCodePointBeforeVoiceInsertion()
        val finished = AtomicBoolean(false)
        var previewJob: Job? = null
        val text = try {
            postProcessor.process(transcript, asrLanguage) { partial ->
                if (finished.get()) return@process
                previewJob?.cancel()
                previewJob = scope.launch(Dispatchers.Main.immediate) {
                    if (finished.get() || currentGeneration != generation) return@launch
                    preview(partial, previous, language)
                }
            }
        } finally {
            finished.set(true)
            previewJob?.cancel()
        }
        currentCoroutineContext().ensureActive()
        commit(text, previous, language)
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

    private fun showPostProcessingFailure(error: Exception) {
        Timber.w(error, "Voice post-processing failed")
        toast(R.string.voice_input_post_processing_failed)
    }

    private fun missingModelToast(message: Int, model: DownloadableVoiceModel) {
        Toast.makeText(service, service.getString(message, service.getString(model.label)), Toast.LENGTH_SHORT).show()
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
