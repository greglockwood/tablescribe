# TableScribe — complete implementation brief

Act as a senior Android engineer with expertise in embedded machine learning, audio processing, software architecture, security and privacy.

Extend the existing TableScribe Android application into a robust, open-source tool for recording and transcribing multi-hour tabletop role-playing sessions, particularly Dungeons & Dragons. The application must operate entirely on the Android device and identify recurring speakers without requiring participants to trust any third-party cloud AI provider.

## 1. Existing project and baseline

Inspect the repository, documentation, tests, and applicable AGENTS.md or CLAUDE.md instructions before making changes. Preserve the existing creative and technical workflow unless a change is justified.

The app uses native Android application code, TinyASR for speech recognition, sherpa-onnx for diarisation and speaker embeddings, overlapping processing windows, persistent transcription checkpoints and Markdown/JSON exports. It imports audio recordings; it does not yet have a full-session recorder.

Since the initial alpha it has gained a build setup (Gradle wrapper, NDK version and pinned TinyASR and sherpa-onnx commits in README.md), launcher and notification icons, campaigns, vocabulary lists and a user-picked TableScribe folder.

Verified so far: the app has been built, installed on a Galaxy S22 Ultra (Android 16) and a transcription has been started there. Completion and output quality of that transcription have **not** been verified. The campaign and vocabulary list screens have been exercised only on an API 35 emulator. Establish a working baseline and fix build issues as necessary. Verify external API assumptions against the actual pinned upstream libraries, particularly because TinyASR is new. Do not invent APIs or claim a feature is tested when it is not.

Upstream references:
- TinyASR: https://github.com/dkaraush/tinyasr
- TinyASR model files: https://huggingface.co/TelegramMessenger/TinyASR
- sherpa-onnx: https://github.com/k2-fsa/sherpa-onnx
- Android foreground service types: https://developer.android.com/develop/background-work/services/fgs/service-types
- F-Droid inclusion policy: https://f-droid.org/docs/Inclusion_Policy/

## 2. Non-negotiable privacy and security requirements

A regular D&D player is concerned about recordings being uploaded to third-party AI providers and potentially being used for voice cloning or other unauthorised purposes. The relevant guarantee is architectural, not just a policy statement.

- All recording, speech recognition, diarisation, speaker identification, voice enrolment, search, waveform processing, summarisation and other ML inference must happen locally on the Android device.
- Do not introduce internet permissions, network clients, cloud APIs, analytics, telemetry, advertisements, proprietary cloud SDKs or remote crash reporting.
- Do not transmit recordings, voice embeddings, transcripts, campaign information or other user data. Do not introduce a cloud-backed fallback, even as an optional feature.
- The owner has decided that `campaigns.json`, vocabulary lists and session transcripts are kept in the TableScribe folder: a folder the user picks, outside app-private storage, so that it can be browsed with a file manager. Keep this. Voice embeddings, checkpoints, audio and the recording's URI stay app-private and must never be written there. Explain that any app with access to the folder, including a sync app, can read the names and transcripts in it. The owner accepts a cloud-synced TableScribe folder, since syncing it is the user's own choice and the concern is third-party AI providers receiving recordings: do not block, restrict or warn against cloud-backed folder providers.
- Do not expose sensitive data via exported Android components, unintended content providers, broadcasts, intents, clipboard operations, logs, diagnostic files or caches.
- Disable cloud backups and exclude sensitive app data from device transfers where supported; configure backup rules appropriate to the supported Android versions.
- Keep all recordings, embeddings, temporary PCM, transcripts, campaign details and enrolment samples out of the public repository, build artifacts, CI, test fixtures and diagnostic logs.
- Use synthetic or appropriately licensed, non-sensitive public test data. Never upload actual session recordings or enrolled profiles to an AI coding assistant, CI or external service for testing.
- Keep runtime model installation separate from network access: obtain models externally using trustworthy official sources, verify hashes against a reviewed/pinned manifest where available and import locally. Reject incompatible or corrupt models safely.
- The fully provisioned app must be functional in aeroplane mode.
- Treat voice embeddings as sensitive biometric information. Encrypt persistent and checkpointed embeddings using authenticated encryption backed by Android Keystore. Minimise biometric retention.
- Keep sensitive application data private, apart from what the TableScribe folder deliberately holds. Assess whether additional encryption at rest for recordings, app-private transcript data and local search indices is appropriate without compromising long-recording recovery; document the threat model and any limitations.
- Permit only non-biometric content to leave app-private storage, and only by explicit, user-initiated export or into the TableScribe folder the user picked. Clearly explain that a chosen external file provider may have its own network behaviour. Never export embeddings.
- Obtain informed consent for recordings and reusable voice enrolment. Provide a clear indication of active recording and locally enforce deletion and opt-out choices.

Be accurate about the limits of these guarantees: a compromised OS/device, OEM backup behaviour, third-party file providers and user-initiated exports are distinct trust boundaries. No claim of absolute anonymity, secure erasure of all flash-storage remnants or complete protection against malicious OS components is warranted.

## 3. Built-in recorder — critical requirement

Implement a native, entirely offline audio recorder capable of capturing entire sessions directly within TableScribe. Retain support for imported recordings.

### Continued recording with the screen off and device locked

Once explicitly started by the user from a visible activity with microphone permission granted, recording must keep running while:

- the screen is turned off;
- the device is locked;
- the user switches to another app;
- the recording activity is destroyed and recreated; and
- Android rotates the screen or changes UI configuration.

Use a microphone foreground service independent of the activity lifecycle. Declare and request only the permissions necessary for recording and notifications, including RECORD_AUDIO and the appropriate foreground-service microphone permission/type on applicable Android versions. Handle foreground-service start restrictions and notification permission behaviour correctly.

- Never require the display to remain on.
- Use an appropriately scoped partial wake lock only if necessary and release it reliably.
- Show a clear, persistent recording notification and respect Android's microphone indicators.
- Provide pause, resume and stop controls in the notification where supported. Ensure action intents and service entry points are not available to unauthorised apps.
- Do not secretly start or restart microphone recording, including after boot. On interrupted recovery, preserve what was recorded and require an explicit user action to resume capture when appropriate.
- Handle Samsung battery-management restrictions, document any device-specific settings, and test on a Galaxy S22 Ultra where possible. Do not promise an OS or manufacturer cannot terminate the process.

### Long recording and recovery

Support recordings of at least eight hours, subject to available storage and battery.

- Write audio incrementally to disk rather than accumulating it in memory. Select an appropriate input sample rate and recording format; preserve sufficient quality for diarisation and recognition. Resample for the ASR/diarisation engines as needed without requiring a second microphone stream.
- Choose a container and/or segment strategy that supports recovery after unexpected termination. Test finalisation, incomplete files and recovery of completed segments. Maintain accurate recording-relative sample counts and a timeline that accounts for pauses, interruptions and gaps.
- Preserve the original recording; never silently discard hours of audio or present an interrupted recording as complete.
- Monitor free storage and warn before depletion. Gracefully handle permission revocation, incoming calls, microphone unavailability, competing capture, audio route changes, low battery and OS process death.
- Allow association with a campaign and a session title. Allow completed recordings to be transcribed immediately or queued for later.
- Prioritise reliable capture over simultaneous transcription. Offer live transcription only if it can be implemented locally without compromising capture, battery or thermal reliability.
- Support playback, deletion with confirmation and user-initiated local audio export where desired; explain external file-provider trust boundaries.

### Live recording screen and waveform

Build a polished, accessible recording UI inspired by the supplied recording-screen mockup (`docs/TableScribe-recording-screen.html` and `.png`; the displayed values and waveform are illustrative; use real captured data in the app).

Include:

- Session title, clear recording/paused/interrupted status and elapsed recording time.
- Smooth, scrolling visualisation of the actual captured audio, with a recent time window (e.g. 30 seconds) and optionally other window lengths or visual styles.
- Efficient downsampling using peak or min/max aggregation; bounded memory and sensible rendering frequency regardless of recording duration.
- An input-level meter with clear units (e.g. dBFS), peak/clipping warnings and no misleading automatic gain or display scaling.
- Pause/resume, finish and timestamp-bookmark controls.
- Remaining-storage or estimated remaining-recording-time information.
- An explicit indication that a recording continues while locked.

Derive waveform data from the same capture stream used to write audio. Never start a separate microphone recording for display, fake a waveform during real recording, or allow UI rendering to block the recording thread. Stop or greatly reduce rendering when the activity is hidden; restore recent data when it returns.

Meet accessibility, contrast, touch-target, font-scale and screen-reader requirements. Avoid decorative fantasy-themed clutter.

### Timestamp bookmarks

Allow users to mark noteworthy moments without interrupting capture.

- Store bookmarks locally using accurate recording-relative timestamps.
- Support an optional short text label.
- Show them in the recording overview and completed transcript.
- Navigate from a bookmark to the corresponding audio/transcript passage.
- Preserve bookmarks through screen changes, app interruption and partial-recording recovery.

## 4. Campaign management

Campaigns exist in part. `campaigns.json` in the TableScribe folder maps a filename-safe, length-limited folder name to the campaign's name, description and characters (name and details); hand edits take effect. A default campaign is created. Each session belongs to a campaign, has its own folder inside the campaign's folder, and can be opened, renamed, moved to another campaign or deleted. Campaigns can be created, edited and, once they have no sessions and are not the only campaign, deleted.

Extend the campaign entity so that it has:

- campaign name and optional description (exists);
- roster of players, player character names, Dungeon Master and other roles (only characters exist);
- character names added automatically to each new session's vocabulary (exists);
- associated recordings and transcripts (sessions and transcripts exist); and
- optional explicitly enrolled speaker profiles (not implemented).

Allow campaigns to be created, edited, archived and deleted (archiving is not implemented). Preserve access to existing sessions after migrations. Do not hard-code the conversation engine to D&D; it should be usable for other tabletop games or group conversations.

## 5. Local, reusable speaker profiles

Keep diarisation (who spoke when) separate from identification (matching a voice to an enrolled person).

### Enrolment and consent

Provide a simple opt-in workflow where a consenting participant can supply a short voice recording or explicitly select a suitable speech segment from an existing session and associate it with their identity.

- Recommend and validate enrolment duration according to the chosen embedding model; consider multiple samples and varying conditions.
- Detect or flag insufficient speech, noise, clipping and overlapping speakers.
- Do not retain raw enrolment audio by default after successful embedding extraction. Never modify or delete an original recording without explicit user action.
- Never silently create or update reusable profiles from ordinary session recordings.
- Avoid profile contamination from incorrectly identified or overlapping speech. Require explicit consent before reuse or updates.

### Storage and lifecycle

- Store voice embeddings in app-private storage, encrypted using authenticated encryption with Android Keystore-managed keys and hardware-backed storage where supported.
- Encrypt persistent profiles and sensitive intermediate/checkpointed embeddings. Audit and migrate or safely discard legacy unencrypted embedding data.
- Include embedding model identity/version, dimension and compatibility metadata. Never silently compare incompatible vectors.
- Handle key loss, corrupt data, profile deletion and app upgrades safely; document how keys and biometric records are deleted.
- No voice-profile export or cloud sync.
- Allow renaming a participant, adding/replacing enrolment samples, disabling identification, deleting a profile and transcribing without stored profiles.
- Deleting a profile and its retained biometric data must not unnecessarily destroy historical text transcripts. Clearly document any remaining display names, historical manual attributions and records.

### Identification and uncertainty

Use neural speaker embeddings and the existing diarisation pipeline where appropriate. Improve cross-window matching, adding global clustering, overlap anchors or equivalent techniques if they demonstrably improve accuracy.

- Match against enrolled players using calibrated/configurable thresholds and reliable confidence/uncertainty indicators.
- Support an explicit unknown-speaker result and never force a match simply because a player was expected to speak.
- Maintain consistent speaker identities throughout lengthy recordings.
- Avoid mistakenly assigning distinct voices to one identity, while accommodating variation in one person's voice.
- Handle real tabletop conditions: laughter, interruptions, background noise, overlapping voices, microphone distance and role-playing voices.
- Prefer an unidentified speaker to a confidently incorrect attribution.
- Flag ambiguity and overlapping speech. Do not imply that diarisation by itself separates all overlapping simultaneous voices.

## 6. Vocabulary lists

Named vocabulary lists exist. Each is a text file in the TableScribe folder, maintained on its own screen or by hand, and shared by all campaigns. A new session starts with the lists used by the campaign's latest session, or else the only list there is; the user can tick others and add extra words. The lists, campaign character names and extra words are combined and fixed when the session is created. Keep this design.

Vocabulary lists should hold terms such as Anthony Tigris Swiftstride, Aarakocra, Feywild, Shadar-kai, NPCs, locations, factions, deities, spells, unusual fantasy words and homebrew terms.

Support:

- adding, editing and deleting terms, including multi-word phrases;
- bulk entry from pasted text;
- sensible duplicate detection without discarding meaningful spelling variants;
- optional categorisation (players, NPCs, locations, factions, spells, miscellaneous);
- named vocabulary lists picked per session, and optional session-specific additions;
- explicit local vocabulary list import/export; and
- re-transcribing an existing recording with improved vocabulary lists.

### Actual TinyASR recognition-time biasing

`app/src/main/cpp/bridge.cpp` already passes the session's vocabulary, as one string joined by "; ", to the file-recognition context API (`tinyasr_file_set_context`, as the `description` argument, score 1.5). Its effect on recognition is unverified. Investigate TinyASR's native context-biasing APIs in the pinned dependency version. Integrate custom vocabulary into actual recognition, not solely into naive find-and-replace of ASR output.

Determine how best to pass terms/phrases, whether the engine supports priorities/weighting, applicable tokenizer or context limits, how large vocabulary lists affect accuracy/performance and how to handle acoustically similar words.

Support pronunciation hints or spelling variants at recognition time only if the engine genuinely supports them. If unsupported, explain this transparently.

The effective vocabulary is persisted with each session, but has no version. Persist the effective vocabulary and its version with each transcription job so retries, pauses and resumes use consistent settings. Allow a new reprocessing job when a vocabulary list changes.

If you provide optional post-transcription spelling corrections, distinguish those from ASR biasing, preview proposed corrections and do not silently replace unrelated words. Evaluate vocabulary lists on representative non-sensitive test audio with both target words and ordinary confusable words.

## 7. Transcript review, correction and playback

Implement:

- colour-coded speaker labels and timestamped speaking turns;
- playback of original audio from a chosen transcript timestamp;
- per-turn speaker reassignment;
- speaker renaming throughout a transcript;
- merging incorrectly separated identities and splitting incorrectly combined ones;
- word/passage editing;
- find-and-replace with preview;
- uncertainty and simultaneous-speech indicators; and
- navigation to timestamp bookmarks.

Preserve original machine-generated recognition and diarisation results separately from user corrections where practical. Do not silently discard manual edits during reprocessing; document reconciliation/conflict behaviour.

Support efficient browsing of tens of thousands of words using pagination/virtualisation/appropriate local indexed storage rather than loading or rendering the full transcript unnecessarily.

## 8. Search across sessions

Provide local full-text search across sessions, filtering by campaign, session and speaker, finding mentions of people, places and terms, and navigation directly to matching transcript/audio timestamps.

Use an appropriate local index (e.g. SQLite FTS where suitable). Include the index in privacy, retention, deletion, migration and backup controls.

## 9. Local session recaps and campaign knowledge

Design and, where technically feasible, implement on-device generation of:

- session summaries and major events;
- newly introduced NPCs;
- places visited or mentioned;
- quests and unresolved objectives;
- items and loot;
- major campaign developments; and
- outstanding mysteries and decisions.

Keep generated content separate from verbatim transcripts, include supporting timestamps when practical, communicate uncertainty and permit user correction/deletion. Do not present inferred or invented campaign developments as established facts.

TinyASR is a transcription engine, not a summarisation model. Research suitable freely licensed on-device models and runtimes, taking into account model size, Android compatibility, memory, latency, thermal constraints and F-Droid suitability. If reliable local summaries are not yet feasible on the target device, create a clear extension point and document the blocker rather than using a cloud model, fake AI output or placeholders advertised as working functionality.

## 10. Long-form transcription reliability

The primary workload is multi-hour, single-room tabletop recordings, including imported and app-created audio.

Optimise for:

- bounded memory and disk usage;
- consistent cross-window speaker identification;
- efficient silence handling and speech detection;
- accurate recording-relative timestamps without systematic boundary omissions or duplicates;
- durable, atomic checkpoints that preserve the vocabulary/model versions and necessary matching state;
- manual continuation following termination, reboot or foreground-service limits;
- screen-off processing while respecting applicable Android service types and time limits;
- thermal throttling and battery consumption;
- insufficient storage; and
- incompatible, missing or corrupt model files.

Preserve source recordings and identify partial/failed transcripts. A paused or interrupted transcription must be resumable without corrupting completed work.

Benchmark recognition and diarisation separately, then measure total time, peak RAM, storage, battery and heat on real hardware. Do not extrapolate the published TinyASR benchmark to the entire application or the S22 Ultra. Evaluate word error and speaker-attribution/diarisation error, not just subjective quality.

## 11. Exports

Markdown and JSON export through the Android file picker exists, and the app also writes `session.json`, `transcript.md` and `transcript.json` into the session's folder in the TableScribe folder. Provide explicit user-initiated local exports of:

- Markdown;
- plain text;
- structured JSON;
- SRT and WebVTT with appropriate timestamp and speaker handling;
- session recaps; and
- vocabulary lists.

Allow optional inclusion of speaker names and timestamps. Mark partial transcripts clearly. Never include embeddings, biometric model state, internal recording URIs or private storage paths in exports or in the TableScribe folder. Apart from writing to the TableScribe folder, do not automatically share data externally.

## 12. Public documentation and independent verification

This project will be published in a public GitHub repository so a participant can independently inspect the code or ask another agent to audit its privacy guarantees.

Create or update (of these, only README.md and `docs/THIRD_PARTY.md` exist so far):

### README.md

README.md already covers the build, model setup, campaigns and vocabulary lists, but its status paragraph predates the first build and device install. Explain purpose, prerequisites, build/installation, model setup, recording and transcription, campaign management, features and limitations. Clearly distinguish implemented/tested features from planned or unverified features.

### PRIVACY.md

Document all personal and biometric data categories, exact storage locations, permissions, microphone behaviour, recording/temporary/checkpoint files, waveform processing, encryption and key handling, consent, retention/deletion, backup and transfer exclusions, model installation, exports, network prohibition, threat model, limitations and instructions for independently verifying the guarantees.

### ARCHITECTURE.md

Describe modules and data flows: recorder/service and activity lifecycle, audio format and recovery, waveform pipeline, native TinyASR and sherpa-onnx integrations, enrolment and matching, vocabulary biasing, campaign/session models and storage/indexing, encryption, checkpoint/resume, local recap extension, trade-offs and failure handling.

Include Mermaid diagrams showing the audio and biometric-data lifecycle, including what is retained, encrypted, deleted and explicitly exported. Identify trust boundaries.

### THIRD_PARTY.md

Inventory libraries, model weights and tools: purpose, upstream source, exact version/commit, licence, model/checkpoint provenance, attribution, redistribution restrictions and whether each dependency performs or enables network communication. Include transitive native dependencies relevant to the privacy and F-Droid audit.

### CONTRIBUTING.md

Document setup, coding conventions, build/testing, synthetic/non-sensitive test data policy and contribution requirements.

### SECURITY.md

Describe security/privacy invariants, supported threat model, known limitations and responsible vulnerability reporting. Include instructions for independent auditing and identifying the exact source revision corresponding to a release APK.

### CHANGELOG.md

Record meaningful release changes and migrations.

### F-Droid documentation

Update the existing release documentation with reproducibility, model licences, dependency provenance, exact build steps, outstanding requirements and how to verify release artifacts.

## 13. Automated tests and CI

So far there are only pure-Java core checks (`scripts/test-core.sh`, covering speaker matching, resampling, folder and file names, and vocabulary terms) and no CI. Add appropriate unit, integration, Android instrumentation and device-level tests for:

- recorder lifecycle, screen-off and locked-screen capture, navigation/rotation, notification controls, pause/resume and duration;
- microphone interruption, incoming calls, unexpected termination, low battery/storage, permission changes and partial recording recovery;
- live waveform accuracy, bounded memory and capture-thread isolation;
- bookmarks, timestamp mapping and recovery;
- speaker enrolment, consent, deletion, encrypted storage, incompatible models, ambiguity and known/unknown speakers;
- speaker rename/merge/split and transcript editing;
- persistence, actual ASR vocabulary propagation, session snapshots and migrations;
- long-form window boundaries, disk/RAM use and checkpoint/resume;
- source playback, search/index, exports and partial state;
- corrupt or missing application data; and
- fully provisioned, offline operation.

### Privacy regression gate

Add fail-closed checks that:

- The final merged manifest and built APK do not request internet permission or introduce unexpected permissions/exported components.
- Sensitive data is excluded from backup/device transfer mechanisms where supported.
- No unexpected network-capable SDKs, telemetry or cloud dependencies are introduced.
- Persistent and checkpointed embeddings are encrypted, compatible and not leaked in logs/exports.
- Temporary enrolment audio is removed and a profile deletion removes its retained biometric data.
- Diagnostic logs, tests and CI artifacts do not contain sensitive recordings, embeddings, transcripts or campaign information.
- Recording is explicitly user-initiated, visibly indicated and stoppable.
- User-initiated exports omit biometric internals.

Inspect the built APK where possible, not merely the project manifest. Prefer executable assertions to documentation-only promises.

### GitHub Actions

Set up CI for native dependency builds, Android APK builds, tests, lint/static analysis, privacy regression checks, dependency licence/vulnerability checks and development APK artifacts.

Use pinned action versions/dependency revisions and least-privilege workflow permissions. Use only synthetic or appropriately licensed non-sensitive test data. Never introduce production signing credentials, unattended publishing or a release to an external repository without explicit authorisation.

## 14. F-Droid and reproducible builds

Keep the application suitable for eventual main-repository F-Droid inclusion.

- Prefer free/open source, source-buildable dependencies and models with verified acceptable terms. No proprietary SDKs or Google Play Services.
- Pin native dependency commits, model versions/checksums, Android SDK/NDK, Rust, Gradle and other toolchain components. TinyASR and sherpa-onnx commits (in README.md), the NDK version and the Gradle wrapper version are pinned; Rust, models and checksums are not.
- Audit and, where needed, replace native prebuilt dependencies (including ONNX Runtime, which the sherpa-onnx build script downloads prebuilt) with source builds or F-Droid-approved sources.
- Verify native-library alignment, device support and ABI compatibility.
- Preserve attribution and separately audit code and model-weight licences.
- Provide reproducible build instructions; validate release artifacts and compare independent builds where possible.
- Add appropriate Fastlane metadata, screenshots, app description, icon (launcher and notification icons exist) and release checklist.
- Do not claim F-Droid acceptance or independently reproducible builds until actually verified.

## 15. Implementation approach and priorities

Treat local-only privacy as an invariant and reliable capture as foundational. Work incrementally:

1. Audit the repository and establish a working Android/native build and test baseline.
2. Fix privacy/security issues and establish privacy regression tests.
3. Implement the independent, locked-screen microphone recorder, resilient storage/recovery, live waveform and bookmarks.
4. Complete campaign management and data migrations.
5. Complete vocabulary lists and verify actual TinyASR recognition-time integration.
6. Implement encrypted optional local voice enrolment and identification, including cross-window stability.
7. Improve transcript review, corrections, playback, search and local export.
8. Investigate and implement feasible local recaps and campaign knowledge extraction.
9. Complete transparent documentation, automated CI and F-Droid release preparation.

Prioritise building and validating the recorder and recogniser on the actual target before spending excessive effort on UI polish or summaries.

Maintain small, coherent commits where possible. Use Australian English for user-facing copy and a straightforward accessible design. Avoid unnecessary architectural rewrites, but replace unsafe or unreliable existing assumptions.

Make reasonable engineering decisions independently, document trade-offs and ask only for consequential missing information or approvals. Respect existing project instructions and never treat tests, builds or benchmarks that cannot be run as successful. If a phase is blocked by tooling or model availability, implement other useful and testable work and clearly describe the blocker.

## 16. Definition of done and delivery

Return:

- A summary of implemented features and architectural decisions.
- Exact build and test results, distinguishing actual execution from static inspection.
- Any remaining privacy/security limitations and unverified behaviour.
- Setup/model installation instructions and an APK installation procedure (provide a tested development APK if the environment allows).
- A practical local validation plan on a Samsung Galaxy S22 Ultra using consented tabletop recordings that stay on device.
- Remaining work required for a public release, independent security audit and F-Droid submission.

Acceptance priorities: reliably capture a multi-hour session with the device locked and screen off; preserve partial recordings on failure; recognise and label recurring speakers without cloud services; improve recognition of vocabulary list terms; review and correct transcripts; and demonstrate the privacy guarantees from source and build evidence. Do not claim completion of any unverified capability.

The ultimate objective is a genuinely useful, reliable and independently auditable Android application that can record and transcribe entire D&D sessions and identify recurring speakers without requiring participants to trust cloud-based AI providers.
