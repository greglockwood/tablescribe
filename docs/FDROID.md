# F-Droid

TableScribe is meant to become suitable for F-Droid. **It has not been submitted, and its builds have not been shown to be reproducible.**

## State

| Requirement | State |
| --- | --- |
| Free licence | Apache-2.0 |
| No tracking, advertisements, Play Services or proprietary Java libraries | Met; `scripts/check-privacy.py` checks the APK |
| Built from source | **Not met**: ONNX Runtime is downloaded prebuilt. Its checksum is pinned |
| Pinned tools and sources | TinyASR, sherpa-onnx, ONNX Runtime, Rust, NDK, Gradle and the Android Gradle Plugin are pinned. The plugin's own dependencies are not |
| Model licences | The terms of the 3D-Speaker weights are not confirmed. No models are bundled |
| 16 KB memory pages | Our library is linked for them. Not tested on such a device |
| Metadata | `fastlane/metadata/android/en-AU` |
| Signed release | None |

Building the native libraries twice on one Mac gave identical files. A Linux build of the same commit in GitHub Actions gave a different `libsherpa-onnx-c-api.so` and `libtablescribe.so`, so builds are **not** reproducible across machines yet. The cause has not been looked into; paths in the binaries are a likely one.

## Build

As in [README.md](../README.md). `fetch-native.sh` and the first `build-native.sh` need the network, because sherpa-onnx downloads its dependencies while it builds.

## Before submitting

1. Build ONNX Runtime from source, or use a build that F-Droid accepts.
2. Fetch every source before the build starts, and build without a network.
3. Confirm the terms of the voice embedding model, or choose another and repeat [the evaluation](EVALUATION.md).
4. Compare builds from two machines. Record which files differ and why.
5. Lock the build dependencies with checksums (`gradle/verification-metadata.xml`).
6. Finish the [device test plan](DEVICE_TEST_PLAN.md) and an independent review with [this brief](TableScribe-security-review-prompt.md).

## For each release

1. Raise `versionCode` and `versionName`, and update [CHANGELOG.md](../CHANGELOG.md) and `fastlane/metadata/android/en-AU/changelogs/<versionCode>.txt`.
2. Install it over the previous version. Check that old sessions open and paused ones resume.
3. Include the licence texts of all native libraries.
4. Build the release from a clean checkout of a signed tag, run `scripts/check-privacy.py` on it and publish the SHA-256.

To verify a release: check out its tag, build it, and compare the files inside both APKs. The signature always differs.

See F-Droid's [inclusion policy](https://f-droid.org/docs/Inclusion_Policy/) and [build documentation](https://f-droid.org/en/docs/Building_Applications/).
