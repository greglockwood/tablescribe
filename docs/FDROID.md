# F-Droid distribution

This is an F-Droid-oriented design, **not an accepted or fully reproducible F-Droid build**.

The app itself is Apache 2.0, has no network permission, non-free SDKs, Play Services or telemetry, and no bundled model weights. Model imports are manual. The upstream native build helper may fetch prebuilt ONNX Runtime and other dependencies; this is a development convenience, not proof of F-Droid compliance.

Before submission to the main F-Droid repository:

- Publish the app source in a public Git repository with clear build instructions and releases; choose final application ID.
- Pin TinyASR and sherpa-onnx exact commits (with lockfiles), Rust and Android toolchain revisions; pin all transitive source archives and verified checksums. Ensure clean, offline build following fetch stage.
- Inspect and replace any disallowed binary dependencies (particularly ORT) with source builds or explicitly allowed F-Droid sources. Confirm native libraries actually build from documented source with no proprietary extensions, and verify 16 KiB page-size compatibility.
- Audit each software and model licence separately; preserve notices, dataset attributions and conversion provenance. Confirm acceptable terms for the exact downloaded model weights before any bundled distribution. Manual imports do not eliminate the need to review the app's intended dependencies.
- Add app icon, screenshots, descriptions, privacy documentation, Fastlane metadata, automated tests, and initial release tag; test signed APK install/update and ARM64 support.
- Submit a Request For Packaging or a packaging merge request; review the current F-Droid inclusion policy and build tools. A private F-Droid repository or a signed GitHub release could be used for early builds if desired.
- Do not advertise F-Droid availability until published.

Links: https://f-droid.org/docs/Inclusion_Policy/ ; https://f-droid.org/en/docs/Building_Applications/
