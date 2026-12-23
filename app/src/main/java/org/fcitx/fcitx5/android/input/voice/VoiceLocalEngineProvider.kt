/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import android.os.ParcelFileDescriptor
import app.localmodel.kit.engine.LocalEngineProvider
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import java.io.InputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * In-process engines that Fcitx5 Voice hosts for local-model-kit. As the highest-priority
 * host (IME 10 < Flash Translate 20), peers reach these over
 * [app.localmodel.kit.engine.SharedEngineHostService] and reuse the IME's warm models
 * instead of loading their own copies:
 *
 * - SenseVoiceSmall ASR shares [SherpaRecognizerCaches.offline] with dictation.
 * - PLaMo-3 Translate keeps one llama.cpp context while a peer holds it prewarmed.
 */
internal object VoiceLocalEngineProvider : LocalEngineProvider {
    private val senseVoice = LocalVoiceModelOption.SenseVoiceSmall
    private val plamo = VoicePostProcessingModel.Plamo

    val supportedModelIds = setOf(senseVoice.id, plamo.id)

    /** Models a peer asked to keep warm via [prewarm] until [release]. */
    private val hostPrewarmed: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    // llama.cpp contexts are single-threaded: one translation at a time.
    private val translateLock = Any()

    @Volatile
    private var plamoTranslator: LocalLlamaEngine.Translator? = null

    override val loadedModels: List<String>
        get() = buildList {
            if (SherpaRecognizerCaches.offline.cachedModel() == senseVoice) add(senseVoice.id)
            if (plamoTranslator != null) add(plamo.id)
        }

    override fun prewarm(modelId: String): Boolean = runCatching {
        when (modelId) {
            senseVoice.id -> {
                ModelKeepAliveService.withModelLock(senseVoice) {
                    check(senseVoice.isReady()) { "SenseVoiceSmall is not installed" }
                    hostPrewarmed += modelId
                    SherpaRecognizerCaches.offline.prewarm(senseVoice, SenseVoiceSmallVoiceBackend::createRecognizer)
                }
                true
            }
            plamo.id -> {
                synchronized(translateLock) {
                    hostPrewarmed += modelId
                    openPlamoLocked()
                }
                true
            }
            else -> false
        }
    }.getOrElse {
        hostPrewarmed -= modelId
        false
    }

    override fun release(modelId: String) {
        hostPrewarmed -= modelId
        when (modelId) {
            senseVoice.id -> if (!ModelKeepAliveService.isKeepingReady(senseVoice)) {
                ModelKeepAliveService.withModelLock(senseVoice) { SherpaRecognizerCaches.offline.release(senseVoice) }
            }
            plamo.id -> synchronized(translateLock) { closePlamoLocked() }
        }
    }

    /**
     * Consumes and closes [pcmFd] (16-bit little-endian mono PCM). The shared recognizer
     * runs with SenseVoice language auto-detection, so [languageHint] does not alter decoding.
     */
    override fun transcribePcm16(
        modelId: String,
        pcmFd: ParcelFileDescriptor,
        sampleRate: Int,
        languageHint: String
    ): String {
        val samples = ParcelFileDescriptor.AutoCloseInputStream(pcmFd).use(::readPcm16)
        require(modelId == senseVoice.id) { "Unsupported ASR model: $modelId" }
        require(sampleRate > 0) { "Invalid sample rate: $sampleRate" }
        return ModelKeepAliveService.withModelLock(senseVoice) {
            SherpaRecognizerCaches.offline.acquire(
                senseVoice,
                { ModelKeepAliveService.isKeepingReady(senseVoice) || senseVoice.id in hostPrewarmed },
                SenseVoiceSmallVoiceBackend::createRecognizer
            ).use { it.recognizer.transcribe(samples, sampleRate) }
        }
    }

    override fun translateText(
        modelId: String,
        text: String,
        sourceLang: String,
        targetLang: String,
        promptPrefix: String,
        promptSuffix: String
    ): String {
        require(modelId == plamo.id) { "Unsupported translation model: $modelId" }
        if (text.isBlank()) return text
        val prompt = buildPlamoPrompt(text, sourceLang, targetLang, promptPrefix, promptSuffix)
        return synchronized(translateLock) {
            val translator = openPlamoLocked()
            try {
                translator.translate(text, prompt) { !Thread.currentThread().isInterrupted }
            } finally {
                if (plamo.id !in hostPrewarmed) closePlamoLocked()
            }
        }
    }

    internal fun <T> releaseForDeletion(model: DownloadableVoiceModel, block: () -> T): T {
        if (model == plamo) return synchronized(translateLock) {
            hostPrewarmed -= model.id
            closePlamoLocked()
            block()
        }
        if (model is LocalVoiceModelOption) {
            hostPrewarmed -= model.id
            SherpaRecognizerCaches.release(model)
        }
        return block()
    }

    fun onTrimMemory(level: Int) {
        if (SherpaRecognizerCaches.shouldReleaseOnTrimMemory(level)) releaseForMemoryPressure()
    }

    /** Frees native engines under memory pressure; peers fall back to loading on demand. */
    fun releaseForMemoryPressure() {
        hostPrewarmed.clear()
        synchronized(translateLock) { closePlamoLocked() }
    }

    private fun openPlamoLocked(): LocalLlamaEngine.Translator =
        plamoTranslator ?: LocalLlamaEngine.open(plamo).also { plamoTranslator = it }

    private fun closePlamoLocked() {
        plamoTranslator?.close()
        plamoTranslator = null
    }

    private fun OfflineRecognizer.transcribe(samples: FloatArray, sampleRate: Int) =
        recognize(samples, sampleRate).text
}

/**
 * The PLaMo prompt for an engine-host request, always carrying an explicit source language:
 * the caller's [sourceLang] when it names a language, otherwise one detected from [text].
 * A caller-supplied prefix/suffix (e.g. Flash Translate's) is kept, with the source tag
 * injected into its untagged `input` element.
 */
internal fun buildPlamoPrompt(
    text: String,
    sourceLang: String,
    targetLang: String,
    promptPrefix: String,
    promptSuffix: String
): TranslationPrompt {
    val source = sourceLang.takeIf { plamoLanguageCode(it) != null } ?: detectTranscriptLanguage(text)
    if (promptPrefix.isBlank() && promptSuffix.isBlank()) {
        return requireNotNull(VoicePostProcessingModel.Plamo.prompt(targetLang, source)) {
            "Unsupported target language: $targetLang"
        }
    }
    return TranslationPrompt(PlamoPrompt.withSourceLanguage(promptPrefix, source), promptSuffix)
}

/** Reads 16-bit little-endian mono PCM into normalized float samples. */
internal fun readPcm16(input: InputStream): FloatArray {
    val bytes = input.readBytes()
    val samples = FloatArray(bytes.size / 2)
    for (i in samples.indices) {
        val lo = bytes[2 * i].toInt() and 0xff
        val hi = bytes[2 * i + 1].toInt()
        samples[i] = ((hi shl 8) or lo).toShort() / 32768f
    }
    return samples
}
