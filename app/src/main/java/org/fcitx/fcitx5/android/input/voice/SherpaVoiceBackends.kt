/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.WaveReader
import java.io.File

internal object SenseVoiceSmallVoiceBackend : LocalVoiceBackend {
    override fun open(): SegmentRecognizer {
        val lease = SherpaRecognizerCaches.offline.acquire(
            LocalVoiceModelOption.SenseVoiceSmall,
            { ModelKeepAliveService.isKeepingReady(LocalVoiceModelOption.SenseVoiceSmall) },
            ::createRecognizer
        )
        return lease.asSegmentRecognizer()
    }

    internal fun createRecognizer(): OfflineRecognizer {
        val model = LocalVoiceModelOption.SenseVoiceSmall
        check(model.isReady()) { "SenseVoiceSmall is not installed" }
        val dir = model.directory()
        return OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = dir.resolve("model.int8.onnx").absolutePath,
                        language = "",
                        useInverseTextNormalization = true
                    ),
                    tokens = dir.resolve("tokens.txt").absolutePath,
                    numThreads = 3
                )
            )
        )
    }
}

private fun SherpaRecognizerCache.Lease<OfflineRecognizer>.asSegmentRecognizer() = object : SegmentRecognizer {
    override fun transcribe(audio: File): RecognizedSegment {
        val wave = WaveReader.readWave(audio.absolutePath)
        return recognizer.recognize(wave.samples, wave.sampleRate)
    }

    override fun close() = this@asSegmentRecognizer.close()
}

/** Decodes one utterance and keeps SenseVoice's language label for the translation prompt. */
internal fun OfflineRecognizer.recognize(samples: FloatArray, sampleRate: Int): RecognizedSegment {
    val stream = createStream()
    return try {
        stream.acceptWaveform(samples, sampleRate)
        decode(stream)
        val result = getResult(stream)
        RecognizedSegment(result.text, senseVoiceLanguage(result.lang))
    } finally {
        stream.release()
    }
}
