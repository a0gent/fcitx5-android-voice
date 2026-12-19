# Fcitx5 Voice for Android

This fork adds hold-to-talk voice input to Fcitx5 for Android while keeping the
upstream keyboard and input engines intact.

## Use

1. Install the arm64 APK and enable **Fcitx5 Voice** as an Android input method.
2. Open **Keyboard settings → Voice input** and select a recognition mode.
   Download the selected local model files or enter the credentials for the remote engines.
3. Hold the space bar to dictate. Release to finish the current utterance, or
   swipe up to discard pending output. Text committed at earlier endpoints stays in the editor.

| Recognition mode | Engines and output |
| --- | --- |
| End-to-end audio LLM | Local Qwen2.5-Omni-3B-MNN or a remote OpenAI-compatible audio model. The LLM receives each WAV segment and returns the text to insert. |
| ASR + LLM correction | SenseVoiceSmall, Fun-ASR-Nano, Zipformer or Zhipu `glm-asr-2512` first transcribes the speech. Local Qwen or a remote OpenAI-compatible text model receives each completed transcript, corrects it, and translates or smooths it for the active input method language. |
| ASR only | The same four ASR engines produce normalized text in the spoken language for direct insertion. |

The OpenAI audio and text routes share the Base URL and API key. The audio model
defaults to `gpt-audio-1.5` and the independent text model defaults to
`gpt-4.1-nano`. Use the Zhipu API key for `glm-asr-2512`. Existing settings
migrate once to the equivalent recognition mode and provider.

**Keep local model ready** preloads the selected installed local models and
runs a foreground service to help keep them in memory. The corrected ASR mode
can retain both a sherpa-onnx recognizer and Qwen. Qwen's correction prompt is
prewarmed as a fixed prefix, and each segment starts a fresh text-only chat turn.
The text model receives the current transcript, language and optional hotwords.

| Local model | Recognition and download |
| --- | --- |
| Qwen2.5-Omni-3B-MNN | 2.55 GiB. Runs audio transcription or text correction depending on the selected mode. [Pinned MNN files](https://huggingface.co/taobao-mnn/Qwen2.5-Omni-3B-MNN/tree/00dc2e9131a4bb325b43a47f4210dd6450116687) |
| SenseVoiceSmall | 228 MiB, INT8. Segment-based ASR with inverse text normalization. [Pinned SenseVoice files](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) |
| Fun-ASR-Nano (2512) | 963 MiB, INT8. Segment-based ASR with optional hotwords. [Pinned Fun-ASR-Nano files](https://huggingface.co/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/tree/6f16bd378457e13f36ccf3910df9017f96c346fb) |
| Streaming Zipformer (bilingual zh-en) | 189 MiB, INT8. Receives PCM directly and uses its own endpoint detector. ASR only shows interim composing text. With correction, endpoints queue as text while audio recognition continues. [Pinned Zipformer files](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/tree/98590b7ed6443e77b714204da2757d75e1a642f4) |

Downloads resume into the app's `files/models/` directory. Installation checks
file size and the pinned SHA-256 where available. The **Auto-split silence interval**
controls Silero VAD segmentation for WAV-based routes. It offers 500, 800, 1200,
1500 and 2000 ms with a default of 800 ms. WAV recording retains its 30-second
limit, and cached WAV files are deleted after use. Zipformer records with PCM
in memory and has no session duration cap.

The end-to-end local Qwen audio route retains incremental audio chat and the
fixed-prefix KV cache. Both end-to-end options can retry a Chinese or English
language mismatch once. ASR results are normalized before insertion or before
the optional correction request. Insertion punctuation uses the character just
before the insertion point. That character stays on the device.

## Build

Clone with submodules, install the Android SDK/NDK versions declared by the
project, then use the upstream Gradle build:

```sh
git clone --recursive <repository-url>
cd fcitx5-android-voice
BUILD_ABI=arm64-v8a ./gradlew :app:assembleDebug
```

MNN is pinned as a Git submodule. The application fork remains LGPL-2.1-or-later;
MNN retains its Apache-2.0 license. Gradle downloads and verifies the pinned
[sherpa-onnx v2.0.4 Android AAR](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4).
Its Kotlin API provides `OnlineRecognizer` for Zipformer and
`OfflineFunAsrNanoModelConfig` for Fun-ASR-Nano.
