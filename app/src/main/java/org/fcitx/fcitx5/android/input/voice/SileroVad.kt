/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import org.fcitx.fcitx5.android.utils.appContext

internal class SileroVad private constructor(private val vad: Vad) {
    // compute() runs the model directly without adding the preceding audio window.
    private val input = FloatArray(ContextSamples + FrameSamples)

    fun reset() {
        input.fill(0f, toIndex = ContextSamples)
        vad.reset()
    }

    fun predict(samples: ShortArray): Float {
        require(samples.size == FrameSamples) { "Silero VAD requires $FrameSamples samples" }
        for (i in samples.indices) {
            input[ContextSamples + i] = samples[i] / 32768f
        }
        val probability = vad.compute(input)
        input.copyInto(input, endIndex = input.size, startIndex = FrameSamples)
        return probability
    }

    companion object {
        const val FrameSamples = 512
        private const val ContextSamples = 64

        fun create() = SileroVad(
            Vad(
                assetManager = appContext.assets,
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = "models/silero_vad.onnx",
                        windowSize = FrameSamples
                    ),
                    sampleRate = WavRecorder.SampleRate,
                    numThreads = 1
                )
            )
        )
    }
}
