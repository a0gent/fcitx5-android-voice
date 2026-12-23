# Qingyu IME for Android

This fork adds hold-to-talk voice input to Fcitx5 for Android while keeping the
upstream keyboard and input engines intact.

## Use

1. Use the setup wizard to enable and select the keyboard.
2. Allow microphone access and download SenseVoiceSmall for offline dictation.
   To share models with other apps, grant storage access before downloading.
3. Optionally download a translation model. You can finish setup without it
   and manage downloads later under **Voice input**. Translation targets the
   current keyboard language and sub-mode. Until the model is ready, the
   keyboard silently inserts the original transcript.
4. Hold the space bar to dictate. Release to finish the current utterance, or
   swipe up to discard pending output. Text committed from earlier segments stays in the editor.

## Speech recognition

| Model | Engine and installation |
| --- | --- |
| SenseVoiceSmall | sherpa-onnx, 228 MiB INT8, default for new installations. [Model files](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) |

Older speech recognition selections migrate to SenseVoiceSmall. **Keep speech
model ready** preloads the installed model and runs a foreground service
to help keep it in memory.

**Pause between segments** controls sherpa-onnx Silero VAD segmentation for SenseVoiceSmall. It offers 500, 800, 1200, 1500 and 2000 ms and defaults to 800 ms. WAV
recording has a 30-second limit and cached recordings are deleted after use.

## Voice translation

Hy-MT3-1.8B is selected by default. Upgrades retain an existing supported
selection, including **Translation off (keep transcript)**.

| Model | Quantization | Download |
| --- | --- | ---: |
| Hy-MT3-1.8B | Q4_K_M | 1286.0 MiB ([Tencent](https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/tree/02969629feae5b30a9c084179517a5de188f8862)) |
| plamo-3-translate-0.8b | Q4_K_M | 546.6 MiB ([Preferred Networks](https://huggingface.co/pfnet/plamo-3-translate-0.8b-GGUF/tree/437115d67f543bcf630eac1cdc0735f8cdee4b2e)) |
| Index-Translate-2B | Q4_K_M | 1251.4 MiB ([IndexTeam](https://huggingface.co/IndexTeam/Index-Translate-2B-GGUF/tree/3a0eca6ce931d88d00614d427ab3ed8ff0743902)) |

After each speech segment, the optional translator receives the transcript
and the active keyboard language. Translation runs locally on CPU via llama.cpp.
The keyboard previews the translation token by token before committing it.
If translation fails, the original transcript is inserted. The model is
released at the end of the recording session.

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
**Voice input → Model storage** shows the storage mode and lets you request
shared access. The speech and translation sections let you download, pause,
resume and delete models used by this keyboard.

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
