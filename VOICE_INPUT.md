# Fcitx5 Voice for Android

This fork adds hold-to-talk voice input to Fcitx5 for Android while keeping the
upstream keyboard and input engines intact.

## Use

1. Install the arm64 APK and enable **Fcitx5 Voice** as an Android input method.
2. Open **Keyboard settings → Voice input**. Select a **Local voice model** and
   tap **Model files** to download it. For cloud fallback, configure the API key
   for the applicable provider.
3. Hold the space bar to dictate. Release to commit the current utterance, or
   swipe up to discard it. Text already committed at an endpoint stays in the editor.

The remote provider is selected from the device time zone: China time zones use
Zhipu `glm-asr-2512`; other time zones use OpenAI `gpt-audio-1.5`. Each request
contains the current WAV segment and configured hotwords. Editor text and previous
transcripts are not included in transcription requests.

Local inference is enabled by default. If the selected model is missing or local
inference is disabled, the app uses the configured regional remote provider.

| Local model | Recognition and download |
| --- | --- |
| Qwen2.5-Omni-3B-MNN (default) | 2.55 GiB, existing Silero VAD, MNN partials per segment, language retry and optional keep-ready service. [Pinned MNN files](https://huggingface.co/taobao-mnn/Qwen2.5-Omni-3B-MNN/tree/00dc2e9131a4bb325b43a47f4210dd6450116687) |
| Streaming Zipformer (bilingual-zh-en) | 189 MiB, INT8. Receives 16 kHz PCM directly and shows composing text while you speak. Endpoints commit the current result and reset the stream while recording continues. Releasing the space bar flushes the tail. No session duration cap. [Pinned Zipformer files](https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/tree/98590b7ed6443e77b714204da2757d75e1a642f4) |
| Fun-ASR-Nano (2512) | 963 MiB, INT8. Silero VAD sends complete segments to the offline recognizer, which applies the model's language context and optional hotwords within each segment. Supports Chinese, English and Japanese. [Pinned Fun-ASR-Nano files](https://huggingface.co/csukuangfj/sherpa-onnx-funasr-nano-int8-2025-12-30/tree/6f16bd378457e13f36ccf3910df9017f96c346fb) |

Both sherpa-onnx models are stored in their own subdirectories under the app's
`files/models/` directory. Downloads can resume and new model files are checked
by size and SHA-256 before installation. Zipformer and Fun-ASR-Nano transcribe
the spoken language directly. Qwen, Fun-ASR-Nano and the cloud providers use
the configured hotwords.

MNN receives the original WAV in an
`<audio>` prompt together with the configured hotwords and fixed transcription
instructions. The system message contains the transcription instruction and
configured hotwords. A user message at session startup requests the selected
Fcitx input method language, with one translation example for Chinese or English.
Each segment then adds an audio-only user message. Prewarming and session startup use the same
system prompt; changing hotwords reloads its cached prefix. Audio segments share
a local session and retain audio history, but
assistant turns are closed without storing transcript text. The fixed prompt and
audio history reuse the KV cache.

For both local and remote results, the keyboard removes only trailing `。` and
`.` characters. Before each segment's preview, it reads the character immediately
before the insertion or composing-replacement start. If that character exists
and is not Unicode punctuation, it prefixes `。` for Chinese, `. ` for English,
or `.` for other languages.
This character stays local and is never sent to a model. The prefix is part of
the composing preview and final commit, so cancelling does not insert it alone.

For Qwen and the cloud providers, the first normalized result is classified
before removing trailing full stops:
any Unicode Han character or Chinese/fullwidth symbol counts as Chinese; otherwise
it counts as English. Chinese and English modes retry the same segment once when
this classification differs from the requested language. The second result is
used without another language check, including numbers or hotwords. Other
languages do not use this retry rule. A retry clears the failed composing preview,
keeps the original insertion prefix, and commits only the accepted attempt.
Local retries restore the turn's chat/KV checkpoint and replace its audio message,
without keeping failed text or duplicating the audio turn. Remote retries reuse
the WAV with the existing request format. Errors and cancellation are not language
retries.

API keys remain in Android app preferences. Qwen, Fun-ASR-Nano and the remote
providers use Silero VAD and the 30-second recording limit. Their WAV segments
are stored in app cache and deleted after transcription. Zipformer processes
microphone samples in memory.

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
