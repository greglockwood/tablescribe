# TableScribe — Android alpha (source project)

An offline transcript maker for long tabletop RPG recordings. Import an existing audio recording, transcribe with TinyASR, diarise voices with sherpa-onnx, name each voice and export Markdown or word-level JSON.

**Status:** implementation starter, not an installable APK. The pure-Java speaker matching and resampler tests pass. The Android UI, audio codecs and JNI inference have not been built or run in this environment (no Android SDK/NDK/Gradle/Rust and upstream source retrieval was unavailable). The exact native dependency revisions, JNI build and model interoperability must be validated on a development machine before release.

## Run on a Mac or Linux development machine

Use JDK 17, the bundled Gradle wrapper, Android SDK platform 35, Android NDK r28 or newer, CMake, Rust stable, Git, and the Android platform tools. This prototype targets ARM64 devices running Android 8+ (compile/target API 35). On macOS, ensure the NDK's host toolchain folder exists and the upstream sherpa-onnx Android build prerequisites are installed. ARM64 is the target CPU of the S22 Ultra; x86 emulators are not supported by this configuration.

```bash
# In the project root. The checkouts pin the upstream revisions known to build.
mkdir -p deps
git clone https://github.com/dkaraush/tinyasr.git deps/tinyasr
git clone https://github.com/k2-fsa/sherpa-onnx.git deps/sherpa-onnx
git -C deps/tinyasr checkout c2e03f26442ab2e4b9e14c3919a85eede2f86d84
git -C deps/sherpa-onnx checkout 22dbc2a3728837a5880203d713cdfa122dd39f75
rustup target add aarch64-linux-android

export ANDROID_HOME="$HOME/Library/Android/sdk" # macOS; Linux often ~/Android/Sdk
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358" # adjust to installed r28+
export TINYASR_SRC="$PWD/deps/tinyasr"
export SHERPA_SRC="$PWD/deps/sherpa-onnx"
./scripts/build-native.sh

./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Native adapter written against the TinyASR **v10** C header (one-language file recogniser, chunk feed/drain, context biasing) and sherpa-onnx's current C API. The TinyASR version guard fails rather than guessing when ABI version differs. The build script records upstream commit IDs in `deps/native-revisions.txt`. Check those commits into a future release lockfile; do not treat floating upstream branches as reproducible. If the upstream scripts change, inspect their documented Android build requirements and adjust. A complete F-Droid build also requires auditing any ONNX Runtime prebuilts used by the upstream build script.

## Install the models once

The app intentionally has **no internet permission**, does not include model weights, and does not use Play Services, analytics, ads or accounts. Download the four files separately on a trusted machine or browser and transfer to the phone. Use the matching import buttons. Gzip files are automatically decompressed on import; extract the segmentation tarball first.

| Import slot | Suggested file | Source |
| --- | --- | --- |
| TinyASR | `en-es-it-pt.tzf.gz` (English selected internally) | [TinyASR models](https://huggingface.co/TelegramMessenger/TinyASR/tree/main/models) |
| VAD | `silero_vad.onnx.gz` | [TinyASR models](https://huggingface.co/TelegramMessenger/TinyASR/tree/main/models) |
| Segmentation | `model.onnx` from `sherpa-onnx-pyannote-segmentation-3-0.tar.bz2` | [Download](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2) |
| Speaker embedding | `3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx` (language-independent voice feature candidate; English quality unverified) | [Download](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx) |

TinyASR is newly released, so retrieve the corresponding library/model versions and validate their compatibility. sherpa-onnx's docs demonstrate the selected segmentation and embedding pair. The implementation does not authenticate files against pinned hashes on initial import; download from the official sources and check upstream hashes where published. It fingerprints the installed files per session to prevent silently mixing embedding models during a resume.

## Use

1. Import models and choose a TableScribe folder (e.g. `Documents/TableScribe`). Pick a campaign, an existing recording (e.g. AAC/M4A, MP3, WAV if supported by the Android media stack) and any vocabulary lists.
2. Set maximum expected speakers (0 = automatic; otherwise an upper bound, not an assumption that everyone speaks in every minute).
3. Create a session and start. Android's foreground processing notification shows progress; you can leave the UI, pause and resume.
4. After processing, use **Review speakers and listen** to audition an excerpt and enter names. Labels apply session-wide. Two mistaken IDs can be given the same display name, but JSON still retains their original IDs. There is no per-turn correction in this alpha.
5. Export Markdown or JSON to the Android file picker. A paused transcript is explicitly marked partial. Delete a session to remove its local transcript, cached PCM and stored embeddings; the original is untouched.

Example output (illustrative, not a real transcription):

> **[00:12:31] GM:** The door is covered with strange runes.
>
> **[00:12:35] Player 1:** I check it for traps.
>
> **[00:12:38] Player 2:** And I touch the door.
>
> **[00:12:39] Unassigned (overlap):** Wait, don't—

JSON format: `formatVersion`, session name, complete flag, speaker-name map indexed by numeric ID, and array of words containing `text`, `start`, `end`, `speaker`, `overlap`, `join`. Times are recording-relative seconds. Speaker 0 = unassigned. No recording URI or biometric embedding vectors are exported.

## Campaigns and vocabulary lists

The TableScribe folder can be browsed with a file manager:

```
campaigns.json               folder name -> campaign name, details and characters
vocabulary/<list name>.txt   one word or phrase per line
<campaign>/<session>/        session.json, transcript.md, transcript.json
```

Edits to `campaigns.json` and the vocabulary lists are picked up by the app. Session files are copies and get overwritten. A session's vocabulary (chosen lists, campaign character names and extra words) is fixed when it is created. Renaming a campaign or session keeps its folder name.

Voice embeddings, checkpoints, the audio cache and the recording's location stay in app-private storage. The folder does hold names and transcripts, so any app with access to it, including a sync app, can read them.

## Implementation notes

- Native Android views + Java 17; tiny C++ JNI adapter, actual Rust TinyASR native engine and sherpa-onnx. There are no mock transcription outputs in the application.
- Android MediaExtractor/MediaCodec -> downmix -> stateful 16 kHz mono PCM16. Full-size PCM is written to app-private disk, not RAM; four hours cost 460.8 MB (approximately 440 MiB). Source stays in its original location. The PCM cache is deleted after a successful transcription.
- One-minute owned windows with up to 5 seconds of audio context on either side. TinyASR full-context file API fed in one-second chunks with beam 4. Diariser returns local voice segments. Stitch with midpoint ownership; independent recognition on boundaries can still omit/duplicate a word if timings differ.
- pyannote segmentation + neural embeddings. Select non-overlapped speech for each local voice, compute up to 12 seconds of speaker embedding, match against session centroids (cosine threshold 0.62), enforce one-to-one local/global matching, update centroids only on matches. No mathematical guarantee that IDs are correct. Short/uncertain/capped unmatched regions can remain unassigned. The centroid algorithm is an alpha baseline, not a globally optimal clusterer.
- Word-to-speaker mapping by temporal overlap. Multi-speaker overlap is flagged, not source-separated; ASR normally produces a single word stream even when multiple people speak simultaneously.
- Each completed window persists word results and centroid state atomically. On pause/process death, restart from the last finished window. If decoding itself is interrupted, restart audio preparation. Model SHA-256 fingerprints guard resume. Review can export a partial transcript for paused jobs.
- Android media-processing foreground service, partial wake lock and explicit pause; OS may end jobs (including Android 15 foreground-service limits). Resume manually from the checkpoint. Device-specific battery management, storage capacity and thermal limits need testing.
- Audio sample/time mapping assumes continuous decoded audio; unusual edits, timestamp gaps and codec priming need more validation. Box-filter resampling is inexpensive but not an ideal anti-aliasing filter.
- Model import and source audio use Storage Access Framework URIs. Only choose locally available files for completely offline use. An external file provider can have its own network behaviour. Voice embeddings can be sensitive personal data, so obtain permission from other players and keep them on device; session deletion removes them. No Android backup.

## Verify

Run `./scripts/test-core.sh` for deterministic numeric/synthetic tests. See [device test plan](docs/DEVICE_TEST_PLAN.md) and [release checklist](docs/FDROID.md). No audio benchmarks are claimed here.

## Licence

TableScribe source is Apache-2.0. Upstream model/library terms differ; see [third-party notices](docs/THIRD_PARTY.md).
