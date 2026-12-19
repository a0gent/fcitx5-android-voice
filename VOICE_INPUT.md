# Fcitx5 Voice for Android

This fork adds hold-to-talk voice input to Fcitx5 for Android while keeping the
upstream keyboard and input engines intact.

## Use

1. Install the arm64 APK and enable **Fcitx5 Voice** as an Android input method.
2. Open **Keyboard settings → Voice input**. Under **Speech recognition**,
   select an **ASR model** and install its files or enter its API key.
3. Under **Post-processing**, choose **Keep the transcript** or download a
   translation model. Translation uses the current input method language and
   sub-mode. If the model is unavailable or translation fails, the keyboard
   inserts the ASR transcript.
4. Hold the space bar to dictate. Release to finish the current utterance, or
   swipe up to discard pending output. Text committed at earlier endpoints stays in the editor.

## Speech recognition

| Model | Engine and installation |
| --- | --- |
| SenseVoiceSmall | sherpa-onnx, 228 MiB INT8, default for new installations. [Model files](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) |
| Fun-ASR-Nano (2512) | sherpa-onnx, 963 MiB INT8, optional hotwords. [Model files](https://huggingface.co/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/tree/6f16bd378457e13f36ccf3910df9017f96c346fb) |
| Streaming Zipformer (zh-en) | sherpa-onnx, 189 MiB INT8, with interim composing text. [Model files](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/tree/98590b7ed6443e77b714204da2757d75e1a642f4) |
| Zhipu `glm-asr-2512` | Remote ASR, with its own API key and optional hotwords. |
| Qwen2.5-Omni-3B-MNN | MNN, 2.55 GiB, with interim composing text, optional hotwords and an optional transcription prompt. [Model files](https://huggingface.co/taobao-mnn/Qwen2.5-Omni-3B-MNN/tree/00dc2e9131a4bb325b43a47f4210dd6450116687) |
| OpenAI-compatible audio model | Remote transcription via the configured Base URL and API key. Defaults to `gpt-audio-1.5`. Supports hotwords and an optional transcription prompt. |

Existing installations retain their ASR selection. **Keep local model ready**
preloads the selected installed local ASR model and runs a foreground service
to help keep it in memory.

**Auto-split silence interval** controls Silero VAD segmentation for WAV-based
routes. It offers 500, 800, 1200, 1500 and 2000 ms and defaults to 800 ms. WAV
recording has a 30-second limit and cached recordings are deleted after use.
Zipformer records PCM in memory, uses its own endpoint detector, and has no
session duration cap.

## Text post-processing

| Model | Quantization | Download |
| --- | --- | ---: |
| plamo-3-translate-0.8b | Q4_K_M | 546.6 MiB ([Preferred Networks](https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF/tree/437115d67f543bcf630eac1cdc0735f8cdee4b2e)) |
| Hy-MT3-1.8B | i1-IQ3_XS | 801.2 MiB ([mradermacher](https://huggingface.co/mradermacher/Hy-MT3-1.8B-i1-GGUF/tree/cd6e3cb93f4c2d90bcc474d1f2fd95ec2d52c2af)) |
| Hy-MT3-1.8B | Q4_K_M | 1286.0 MiB ([Tencent](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/tree/02969629feae5b30a9c084179517a5de188f8862)) |
| Index-Translate-2B | Q4_K_M | 1251.4 MiB ([IndexTeam](https://huggingface.co/IndexTeam/Index-Translate-2B-GGUF/tree/3a0eca6ce931d88d00614d427ab3ed8ff0743902)) |

Both stages are independently selectable. After an ASR segment or streaming
endpoint finalizes, the optional translator receives its transcript and the
active keyboard language. The app runs translation locally on CPU via
llama.cpp and releases the model at the end of the recording session.
Interim composing text shows ASR output while recording. The app normalizes
the transcript and applies the existing insertion punctuation before
committing the result.

Model downloads resume into the app's `files/models/` directory. The app
checks the file size and the pinned SHA-256 where available.

## Build

Clone with submodules, install the Android SDK/NDK versions declared by the
project, then use the upstream Gradle build:

```sh
git clone --recursive <repository-url>
cd fcitx5-android-voice
BUILD_ABI=arm64-v8a ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

MNN and llama.cpp are pinned Git submodules. The application fork remains
LGPL-2.1-or-later, MNN retains its Apache-2.0 license, and llama.cpp retains its
MIT license. Gradle downloads and verifies the pinned
[sherpa-onnx v2.0.4 Android AAR](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4).
