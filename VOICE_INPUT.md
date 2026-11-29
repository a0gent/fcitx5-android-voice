# Fcitx5 Voice for Android

This fork adds hold-to-talk voice input to Fcitx5 for Android while keeping the
upstream keyboard and input engines intact.

## Use

1. Install the arm64 APK and enable **Fcitx5 Voice** as an Android input method.
2. Open **Keyboard settings → Voice input** and configure the applicable API key.
3. Hold the space bar to record, release to transcribe and commit, or swipe up
   before releasing to cancel.

The remote provider is selected from the device time zone: China time zones use
Zhipu `glm-asr-2512`; other time zones use OpenAI `gpt-audio-1.5`. Each request
contains the current WAV segment and configured hotwords. Editor text and previous
transcripts are not included in transcription requests.

Local inference is enabled by default when the model is installed. Tap the local
model entry in Voice input settings to resume-download the 2.55 GiB input-only
subset of `taobao-mnn/Qwen2.5-Omni-3B-MNN`, pinned to model revision
`00dc2e9131a4bb325b43a47f4210dd6450116687`. MNN receives the original WAV in an
`<audio>` prompt together with the configured hotwords and fixed transcription
instructions. The system message contains the transcription instruction and
configured hotwords. A user message at session startup requests the selected
Fcitx input method language, with one translation example for Chinese or English.
Each segment then adds an audio-only user message. Prewarming and session startup use the same
system prompt; changing hotwords reloads its cached prefix. Audio segments share
a local session and retain audio history, but
assistant turns are closed without storing transcript text. The fixed prompt and
audio history reuse the KV cache. If the model is absent, the app falls back to the
regional remote provider.

For both local and remote results, the keyboard removes only trailing `。` and
`.` characters. Before each segment's preview, it reads the character immediately
before the insertion or composing-replacement start. If that character exists
and is not Unicode punctuation, it prefixes `。` for Chinese, `. ` for English,
or `.` for other languages.
This character stays local and is never sent to a model. The prefix is part of
the composing preview and final commit, so cancelling does not insert it alone.

The first normalized result is classified before removing trailing full stops:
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

API keys remain in Android app preferences. Audio is written to the app cache,
deleted after transcription, and is sent only to the selected engine.

## Build

Clone with submodules, install the Android SDK/NDK versions declared by the
project, then use the upstream Gradle build:

```sh
git clone --recursive <repository-url>
cd fcitx5-android-voice
BUILD_ABI=arm64-v8a ./gradlew :app:assembleDebug
```

MNN is pinned as a Git submodule. The application fork remains LGPL-2.1-or-later;
MNN retains its Apache-2.0 license.
