# Security

## Reporting a problem

Please use "Report a vulnerability" on the repository's Security tab if it is available there, or else open an issue that says only that you have found a security problem and asks for a private contact. Never attach recordings, transcripts or voice data of real people.

This is a hobby project in alpha: there is no promised response time, and only the latest version gets fixes.

## What must stay true

1. The app has no internet permission, no third-party Java code, and no network classes or socket functions.
2. Voice data is written only in encrypted form, and only to app storage.
3. No voice data, address of an audio file or path in app storage goes into an export, the TableScribe folder or a log.
4. Recording starts only when the user asks for it, is always visible and can be stopped from the notification.
5. Nobody's voice is enrolled without a confirmation that they agree, and samples are not kept as audio.
6. Other apps can open the home screen only.
7. App data is excluded from backup and device transfer.
8. The repository holds no recordings, models, transcripts of real people or signing keys.

`scripts/check-privacy.py` checks 1, 6, 7 and 8 on the built APK and the repository. Unit tests check 2, 3 and the deletion of enrolled voices. The rest needs a reader.

## What an attacker could be

| Attacker | Protected? |
| --- | --- |
| A third party on the network | Yes, there is no connection |
| Another app without special access | Yes, by Android's app storage |
| Another app with access to the TableScribe folder | No: it can read and change names and transcripts there. The app treats these files as untrusted input |
| A damaged or malicious audio file or model | Partly: Android's decoders and the native libraries parse them inside the app's sandbox, without network access. Import models from the official sources; the app shows whether a model is the version it was tested with |
| Someone with the unlocked phone, a rooted phone or USB debugging on a debug build | No |

## Known limitations

- Recordings and transcripts rely on Android's storage encryption; only voice data is encrypted by the app as well.
- ONNX Runtime is a prebuilt library. Its checksum is pinned, but it is not built from source here.
- No independent audit has taken place.
- There is no signed release yet. Builds from GitHub Actions are debug builds signed with a throwaway key.

## Which source an APK was built from

There are no releases yet. For a GitHub Actions build, the run shows its commit, and the step "List checksums" the SHA-256 of the APK and its native libraries. For your own build, use `git rev-parse HEAD` and a clean `git status`. Reproducible builds have not been verified; see [docs/FDROID.md](docs/FDROID.md).

## Auditing

Start with [ARCHITECTURE.md](ARCHITECTURE.md). These files hold the sensitive parts:

- `VoiceCipher`, `VoiceData`, `EnrolledVoices`: encrypted voice data
- `RecorderService`, `VoicesActivity`: everything that uses the microphone
- `Library`, `SafFolder`: everything written to the TableScribe folder
- `Exports`: everything that is exported
- `app/src/main/cpp/bridge.cpp`, `patches/`: native code of this project
