# Fcitx5 Voice for Android

This fork adds hold-to-talk voice input to Fcitx5 for Android while keeping the
upstream keyboard and input engines intact.

## Use

1. Install the arm64 APK and enable **Fcitx5 Voice** as an Android input method.
2. Open **Keyboard settings → Voice input**. Under **Speech recognition**,
   select an **ASR model** and install its files.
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
| Streaming Zipformer (zh-en) | sherpa-onnx, 189 MiB INT8, with interim composing text. [Model files](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/tree/98590b7ed6443e77b714204da2757d75e1a642f4) |

Existing installations retain supported model selections. Removed model selections
fall back to SenseVoiceSmall with text post-processing disabled. Both stages run
on the device after model installation. **Keep local model ready**
preloads the selected installed local ASR model and runs a foreground service
to help keep it in memory.

**Auto-split silence interval** controls sherpa-onnx Silero VAD segmentation for SenseVoiceSmall. It offers 500, 800, 1200, 1500 and 2000 ms and defaults to 800 ms. WAV
recording has a 30-second limit and cached recordings are deleted after use.
Zipformer records PCM in memory, uses its own endpoint detector, and has no
session duration cap.

## Text post-processing

| Model | Quantization | Download |
| --- | --- | ---: |
| plamo-3-translate-0.8b | Q4_K_M | 546.6 MiB ([Preferred Networks](https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF/tree/437115d67f543bcf630eac1cdc0735f8cdee4b2e)) |
| Hy-MT3-1.8B | Q4_K_M | 1286.0 MiB ([Tencent](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/tree/02969629feae5b30a9c084179517a5de188f8862)) |
| Index-Translate-2B | Q4_K_M | 1251.4 MiB ([IndexTeam](https://huggingface.co/IndexTeam/Index-Translate-2B-GGUF/tree/3a0eca6ce931d88d00614d427ab3ed8ff0743902)) |

Both stages are independently selectable. After an ASR segment or streaming
endpoint finalizes, the optional translator receives its transcript and the
active keyboard language. The app runs translation locally on CPU via
llama.cpp and releases the model at the end of the recording session.
Interim composing text shows ASR output while recording. The app normalizes
the transcript and applies the existing insertion punctuation before
committing the result.

PLaMo prompts carry an explicit source language: SenseVoiceSmall's language
label (falling back to script detection) becomes the PFML3
`input lang` attribute, e.g. `zh-hans`. This keeps Chinese place names such as
东直门 from being read as Japanese and romanized.

## Shared model storage

Models are managed by the closed-source `app.localmodel:local-model-kit`
library (resolved from `mavenLocal()`), shared with Flash Translate. With
**All files access** granted, models live in `/sdcard/LocalAIModels/<model>`;
otherwise they stay in the app's `files/models/` directory. Downloads resume,
fall back to hf-mirror.com and check the file size and pinned SHA-256.
**Voice input → Shared local models** shows the storage location, requests the
permission and opens the shared model manager.

The IME is the highest-priority engine host (IME 10 > Flash Translate 20). It
exports `SharedEngineHostService` so whitelisted peers reuse its warm
SenseVoiceSmall and PLaMo-3-Translate engines over AIDL.

## Build

Clone with submodules, install the Android SDK/NDK versions declared by the
project, then use the upstream Gradle build:

```sh
git clone --recursive <repository-url>
cd fcitx5-android-voice
BUILD_ABI=arm64-v8a ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

llama.cpp is a pinned Git submodule and retains its MIT license. The
application fork remains LGPL-2.1-or-later. Gradle downloads and verifies the pinned
[sherpa-onnx v2.0.4 Android AAR](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v2.0.4).
