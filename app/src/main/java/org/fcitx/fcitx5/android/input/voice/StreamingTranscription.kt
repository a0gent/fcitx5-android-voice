/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.voice

import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun StreamingRecognizer.recognize(
    audio: ReceiveChannel<FloatArray>,
    emit: suspend (StreamingResult) -> Unit
) {
    var previous = ""
    for (samples in audio) {
        currentCoroutineContext().ensureActive()
        val result = accept(samples)
        if (result.endpoint || result.text != previous) emit(result)
        previous = if (result.endpoint) "" else result.text
    }
    currentCoroutineContext().ensureActive()
    emit(StreamingResult(finish(), endpoint = true))
}
