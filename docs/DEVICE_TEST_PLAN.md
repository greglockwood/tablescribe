# Device validation gate

Goal: decide if this produces genuinely useful D&D transcripts on a Galaxy S22 Ultra before attempting multi-hour use.

1. **Build and install**: Record exact Rust/Gradle/NDK/SDK and upstream revisions. Verify JNI links and all packaged shared libraries meet Android page-size alignment requirements. Test importing each model; incompatible files should produce a readable error, not a process crash. Run both models on a 10-second clear sample.
2. **Known two-voice clip**: record or obtain permitted test audio with two alternating consenting adults; verify transcript text, time offsets and stable label assignment. Include speech crossing the 60-second boundary; verify no systematic skips or duplication.
3. **Table test (15 minutes)**: Use a recorder in the centre of the table. Include five or six people, interruptions, dice, laughter, silence and character voices. Mark ~5 minutes manually with speaker/time references. Compare speaker-attributed word error rate (SA-WER) and diarisation error rate (DER), not only word recognition. Measure speaker confusion, extra/missing clusters, and false positives during noise. Tune 0.62 cross-window threshold and 0.5 local cluster threshold using a held-out excerpt.
4. **Long recording (2–4 hours)**: Include early and late appearances from each speaker, a snack break, rapid hand-offs, overlaps and long silence. Measure elapsed minutes, peak RAM, disk cache, heat, battery, and error rate per hour. Repeat with screen off; test Android 15/16 foreground processing behaviour. Do not extrapolate TinyASR's benchmark to the diariser or this phone.
5. **Checkpoint recovery**: Pause while ASR and diarising; process death/relaunch; restart while audio decoding; app background and screen off; device restart; model replacement mid-session (must refuse resume); source moved or revoked. Confirm no duplicates or missing saved windows and that export clearly reports partial.
6. **Storage & privacy**: Simulate disk full; verify no original files changed; delete an interrupted and a completed session and inspect removal of all caches/embeddings. Test airplane mode with local files. Confirm network permission absent from merged manifest and no backup.
7. **Review**: Rename, relaunch, audition sample (compare original playback time), export Markdown and JSON, open in another editor, verify long timestamps and non-ASCII text. Verify TalkBack, font scaling and small display.

## Proposed next iteration

- Offline global constrained clustering rather than a single forward greedy pass: store per-window embeddings and local cannot-link relationships, then cluster once over all windows, with explicit manual merge/split. Use overlap anchors to reconcile boundaries.
- Enrolled player profiles: opt-in 10–30 seconds of normal speech per player, optional profiles for common role-play voices; delete/retrain locally. Name ID confidence must be calibrated for room and model.
- Speech-turn corrections, per-word editing, export SRT/VTT, ability to replay a turn at timestamp.
- Capture diarisation-only benchmark on real room audio; optional multichannel support (individual microphone streams outperform a single mixed mic when people speak simultaneously).
- Add disk-space preflight, stronger audio resampling/PTS-aware decoding, fallback on supported codecs, model manifests, more resilient background scheduling and signed reproducible release.
- Only after accuracy validated: generate session recaps from the transcript, ideally with an optional separate local model rather than corrupting the verbatim source.
