/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.WaveReader
import java.io.File

internal object ZipformerVoiceBackend : LocalVoiceBackend.Streaming {
    override fun open(): StreamingRecognizer {
        val lease = SherpaRecognizerCaches.online.acquire(
            LocalVoiceModelOption.Zipformer,
            { ModelKeepAliveService.isKeepingReady(LocalVoiceModelOption.Zipformer) },
            ::createRecognizer
        )
        return try {
            ZipformerStream(lease)
        } catch (error: Throwable) {
            lease.close()
            throw error
        }
    }

    internal fun createRecognizer(): OnlineRecognizer {
        val model = LocalVoiceModelOption.Zipformer
        check(model.isReady()) { "Streaming Zipformer is not installed" }
        val dir = model.directory()
        return OnlineRecognizer(
            config = OnlineRecognizerConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = dir.resolve("encoder-epoch-99-avg-1.int8.onnx").absolutePath,
                        decoder = dir.resolve("decoder-epoch-99-avg-1.int8.onnx").absolutePath,
                        joiner = dir.resolve("joiner-epoch-99-avg-1.int8.onnx").absolutePath
                    ),
                    tokens = dir.resolve("tokens.txt").absolutePath,
                    modelType = "zipformer",
                    numThreads = 2
                )
            )
        )
    }

    private class ZipformerStream(
        private val lease: SherpaRecognizerCache.Lease<OnlineRecognizer>
    ) : StreamingRecognizer {
        private val recognizer = lease.recognizer
        private val stream = recognizer.createStream()

        override fun accept(samples: FloatArray): StreamingResult {
            stream.acceptWaveform(samples, WavRecorder.SampleRate)
            val text = decode()
            val endpoint = recognizer.isEndpoint(stream)
            if (endpoint) recognizer.reset(stream)
            return StreamingResult(text, endpoint)
        }

        override fun finish(): String {
            // Supply the right context needed to decode the final frames.
            stream.acceptWaveform(FloatArray(WavRecorder.SampleRate / 2), WavRecorder.SampleRate)
            stream.inputFinished()
            return decode()
        }

        private fun decode(): String {
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            return recognizer.getResult(stream).text
        }

        override fun close() {
            try {
                stream.release()
            } finally {
                lease.close()
            }
        }
    }
}

internal object SenseVoiceSmallVoiceBackend : LocalVoiceBackend.Segmented {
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
