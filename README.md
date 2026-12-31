# TableScribe

An Android app that records tabletop roleplaying sessions and turns them into searchable transcripts that say who spoke. Everything happens on the phone. The app has no internet permission, so recordings and voices cannot be uploaded; see [PRIVACY.md](PRIVACY.md).

**Status: alpha.** Every feature below has been tried on an Android 15 emulator with simulated conversations, unless it is listed under "Not verified yet".

## What it does

- **Records** for hours with the screen locked: live waveform, pause, bookmarks, and recovery of everything up to a crash. Or it takes an existing audio file.
- **Transcribes** English with [TinyASR](https://github.com/dkaraush/tinyasr). It can be paused, and continues after an interruption.
- **Tells speakers apart**, suggests which speakers are the same person, and recognises people in later sessions if they agree to that.
- **Knows your words**: vocabulary lists and character names help it to spell names.
- **Lets you correct** text and speakers, play any passage, search all sessions and export Markdown, text, JSON or subtitles.
- **Organises** sessions by campaign in a folder you can browse.

### Not verified yet

- This version on a real phone or with a real game session.
- Real sound from a microphone, for recordings and for voice samples. The emulator's microphone is silent.
- Accuracy at a real table. All measurements used simulated conversations; see [docs/EVALUATION.md](docs/EVALUATION.md).
- Sessions of several hours: time, heat, battery and memory. [docs/DEVICE_TEST_PLAN.md](docs/DEVICE_TEST_PLAN.md) says how to test this.
- Phone calls during a recording, and running out of storage.

### Limitations

- English only, and only phones with a 64-bit ARM processor and Android 8 or later.
- When several people talk at once, usually only one of them is transcribed.
- It cannot tell whose character voice it hears until you say so once.
- Android 15 and later stop background transcription after six hours a day. Open the app to continue.
- No session recaps; [ARCHITECTURE.md](ARCHITECTURE.md#recaps) says why. A list of the names and terms heard can be exported instead.

## Build and install

You need JDK 17, [rustup](https://rustup.rs), CMake, Git, wget, Python 3 and the Android SDK with `platforms;android-35`, `build-tools;35.0.0` and `ndk;28.2.13676358`. macOS and Linux work.

```bash
export ANDROID_HOME="$HOME/Library/Android/sdk" # Linux: often ~/Android/Sdk
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
scripts/fetch-native.sh # TinyASR and sherpa-onnx at pinned revisions, into deps/
scripts/build-native.sh # takes a while the first time
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Install a new version over the old one. Uninstalling deletes all recordings and sessions, except what is in your TableScribe folder. Android refuses an update that was signed with another key, such as an APK from GitHub Actions.

Then check what you built:

```bash
./gradlew testDebugUnitTest lintDebug
scripts/check-privacy.py app/build/outputs/apk/debug/app-debug.apk
```

## Install the models once

The app cannot download anything, so get these four files on a computer, copy them to the phone and import them under "Offline models". Gzip files can be imported as they are; extract the `.tar.bz2` first. The app says if a file is not the version it was tested with.

| Model | File |
| --- | --- |
| TinyASR | [`en-es-it-pt.tzf.gz`](https://huggingface.co/TelegramMessenger/TinyASR/tree/main/models) |
| Silero VAD | [`silero_vad.onnx.gz`](https://huggingface.co/TelegramMessenger/TinyASR/tree/main/models) |
| Segmentation | `model.onnx` from [`sherpa-onnx-pyannote-segmentation-3-0.tar.bz2`](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2) |
| Voice embedding | [`3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx`](https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx) |

Checksums are in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md#models).

## Use

1. **Choose a TableScribe folder**, such as `Documents/TableScribe`. Under "Campaigns and sessions", enter who plays. That gives names for speakers and the number of people to expect.
2. **Start a session.** Tell everyone that you want to record. Then tap "Record a new session", or "Use an audio file…". Put the phone in the middle of the table and plug it in.
3. **Transcribe.** You can lock the phone or use other apps. A notification says when the transcript is ready.
4. **Say who is who** under "Speakers". Speakers who sound alike are suggested as one person. Listen, untick who does not belong, and confirm. If somebody put on a voice for a character, link it with "Same person as…".
5. **Recognise people next time**, if they agree: "More…", then "Recognise this person in later sessions…". For a linked character voice, both voices are remembered.
6. **Correct and export** under "Read and correct transcript". Tap a turn to play it, change its text or say who spoke.

### Sessions from version 0.1.0

They stay readable, and paused ones can be resumed. Their speakers can be suggested, merged and named at once. To split speakers, enrol them or give unassigned words a speaker automatically, use "Identify speakers again" on the speakers screen, which needs the original audio file.

## The TableScribe folder

```
campaigns.json               folder name -> campaign name, details, players and characters
vocabulary/<list name>.txt   one word or phrase per line; # starts a heading
<campaign>/<session>/        session.json, transcript.md, transcript.json
```

The app picks up edits to `campaigns.json` and the vocabulary lists. Session files are copies and get overwritten. Renaming a campaign or session keeps its folder name.

Any app with access to this folder can read the names and transcripts in it, including a sync app. Recordings and voice data are never put there.

## More

[Architecture](ARCHITECTURE.md) · [Privacy](PRIVACY.md) · [Security](SECURITY.md) · [Evaluation](docs/EVALUATION.md) · [Third-party software and models](docs/THIRD_PARTY.md) · [F-Droid](docs/FDROID.md) · [Contributing](CONTRIBUTING.md) · [Changelog](CHANGELOG.md)

TableScribe is licensed under [Apache-2.0](LICENSE). The models and libraries have their own licences.
