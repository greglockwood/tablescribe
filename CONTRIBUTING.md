# Contributing

Issues and pull requests are welcome. Build the app as [README.md](README.md) describes.

## Before you open a pull request

```bash
./gradlew assembleDebug testDebugUnitTest lintDebug
scripts/check-privacy.py app/build/outputs/apk/debug/app-debug.apk
```

`scripts/test-core.sh` runs only the tests that need no native libraries. GitHub Actions runs all of the above.

## Test data

**Never commit or attach recordings, transcripts, voice data or names of real people, even with their consent.** Use synthetic values as the unit tests do, or speech with a licence that allows it, and leave audio out of the repository. Do not commit model files, native libraries or keys either.

## Code

- Prefer simple, direct Java 17 and Android's own classes. The app has no third-party Java libraries; a new one needs a very good reason and an entry in [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md).
- `minSdk` is 26. Lint tells you when something needs a newer Android.
- Comments say why, not what.
- Write tests from what a class promises in its documentation, not from its code.
- Use the words the app uses: campaign, session, speaker (one voice), person, vocabulary list, TableScribe folder, voice data, enrolled voices.
- User-facing text is in Australian English.

## Changes that need extra care

- A new permission, exported component or library fails `scripts/check-privacy.py`. Explain in the pull request why it is needed, and update the script and [PRIVACY.md](PRIVACY.md) together.
- Sessions are precious: files written by earlier versions must stay readable. Add a test with the old format.
- Changing a constant in `SpeakerGrouping`, `People` or `EnrolledVoices` needs a measurement; see [docs/EVALUATION.md](docs/EVALUATION.md).
