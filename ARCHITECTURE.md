# Architecture

TableScribe is a native Android app in Java 17 without third-party Java libraries. A small C++ adapter (`bridge.cpp`) connects it to TinyASR, which recognises words, and sherpa-onnx, which finds and describes voices.

## Data flow

```mermaid
flowchart TD
    mic([Microphone]) --> rec[RecorderService]
    file([Your audio file]) --> dec[AudioDecoder]
    subgraph app [App storage: private to TableScribe]
        recording[(recording.pcm)]
        pcm[(audio.pcm, deleted when complete)]
        chunks[(Checkpoints: words and times)]
        voices[(Voice data, encrypted)]
        enrolled[(Enrolled voices, encrypted)]
        fixes[(Corrections, names, speakers)]
        index[(Search index)]
    end
    rec --> recording
    dec --> pcm
    recording --> asr[TinyASR]
    pcm --> asr
    recording --> sherpa[sherpa-onnx]
    pcm --> sherpa
    asr --> chunks
    sherpa --> voices
    voices --> grouping[SpeakerGrouping and People]
    enrolled --> grouping
    grouping --> fixes
    chunks --> transcript[Transcript]
    fixes --> transcript
    transcript --> index
    transcript --> folder([TableScribe folder])
    transcript --> exports([Exports])
```

The trust boundary is the edge of app storage. Only a `Transcript` crosses it, to the TableScribe folder and to exports. Voice data and audio have no path out, except that you can save your own recording as a file.

## Life of voice data

```mermaid
stateDiagram-v2
    state "Numbers in memory" as memory
    state "Encrypted, per session" as session
    state "Encrypted, enrolled person" as person
    [*] --> memory: speech in a session
    [*] --> memory: voice sample (sound never stored)
    memory --> session: before the window's checkpoint
    session --> person: after consent
    memory --> person: after consent
    session --> [*]: Delete voice data, or delete session
    person --> [*]: delete person or campaign
```

## Recording

`RecorderService` is a foreground service of the microphone type. A thread of its own reads 0.1 s blocks and appends them to `recording.pcm`: 16 kHz, mono, 16 bit, 115 MB an hour. The file has no header and is never rewritten, so whatever reached it before a crash is a valid recording. `recording.json` has the parts, bookmarks and silent stretches. The rate is what the models use.

The screen only draws. `Waveform` keeps the last 60 seconds as 20 bars a second in a fixed buffer, and nothing slows down the thread that records. Recording stops in good order when 200 MB of storage are left.

Android does not let an app restart its microphone in the background. After a crash or reboot, the session shows "Interrupted" and can be continued.

## Transcribing

`TranscriptionService` works through one queue, in windows of 60 seconds with 5 seconds of context on either side. A word belongs to the window that its middle falls in. For each window:

1. TinyASR gives words and times.
2. pyannote segmentation finds segments: who speaks when, within the window.
3. Each segment with enough clear speech gets a voice embedding of 512 numbers.
4. The encrypted voices are written, then the checkpoint (`chunk-00000.json`). It marks the window as done.

All files are written to a temporary file, synced and renamed. Pausing, a crash or Android's limit of six hours a day loses at most one window. Checksums of the models are kept with the session, and other models are refused when it is resumed.

Vocabulary terms go to TinyASR as separate phrases, with a small bonus for each token that continues one. `patches/tinyasr-explicit-phrases.patch` adds this, because the free-text context that TinyASR offers stops working with long lists.

## Who speaks

**Speakers.** `SpeakerGrouping` compares the segments of the whole session, every ten windows and at the end. The most similar are joined until none are similar enough; segments that overlap within a window never are. Every segment then goes to its nearest speaker, or stays unassigned if two are about equally near. Numbers stay with the speech they stood for, so names survive.

**People.** A speaker is one voice, and a person can have several. So the number of people does not limit speakers. `People` suggests which speakers are one person by how alike they sound, and never goes below the number of people. Brief ones join whom they resemble and are marked "less sure". What remains apart is not forced together, because that was nearly always wrong for character voices. The screen then says that there are more voices than people and asks you to link them.

**Enrolled voices.** A person has one or more samples, each marked as their own voice or a character's. A speaker gets a name only if one person is clearly nearest, and it is shown as a voice match until you confirm it.

**Corrections** are a layer of their own: changed words, changed speakers, merged speakers and speakers kept apart. What was recognised never changes, so everything can be undone.

## Sessions of version 0.1.0

Their checkpoints hold a speaker number for each word and one average voice for each number, unencrypted. On first start the averages are encrypted and removed from the checkpoints. `People` can group these speakers as they are.

"Identify speakers again" runs steps 2 to 4 on the original audio and adds segments to the existing words. The old numbers stay in the checkpoints, so names and merges carry over.

## Storage

| Path in app storage | Content |
| --- | --- |
| `sessions/<id>/session.json` | Name, campaign, state, vocabulary, people, model checksums |
| `sessions/<id>/chunk-*.json` | Checkpoints |
| `sessions/<id>/voices-*.sealed` | Voice data |
| `sessions/<id>/speakers.json` | Speaker of each segment, matches with enrolled voices |
| `sessions/<id>/corrections.json`, `aliases.json` | Corrections and names |
| `recordings/<id>/` | `recording.pcm`, `recording.json` |
| `enrolled-voices.sealed` | Enrolled voices of all campaigns |

Campaigns and vocabulary lists live in the TableScribe folder only, which `SafFolder` reaches through Android's Storage Access Framework. A damaged `campaigns.json` is reported and never replaced.

`VoiceCipher` encrypts with AES-256-GCM and a key from Android Keystore. Sealed data is bound to its session and window. If the key is lost, transcripts still work and voice data is ignored.

The search index is an SQLite FTS4 table, which the oldest supported Android has. It can always be rebuilt from the sessions.

## Recaps

There are none yet, and the app does not pretend otherwise. A useful recap needs a language model on the phone. What stands in the way:

- **No evidence that it would be right.** Models small enough for a phone invent things. Judging this needs transcripts of real sessions, with consent, and none were available. A transcript in which some words and speakers are wrong makes it harder.
- **Size.** Several gigabytes of model and memory, next to a transcript far longer than a small model can read at once.
- **Terms.** Several well-known small models have licences that F-Droid would not accept.

The place for it is next to `Mentions`, which lists the names and terms heard with their times. A recap would read a `Transcript`, its bookmarks and the vocabulary, give text with times, and be kept in a file of its own: never in the transcript, marked as generated, editable and deletable. It would have to run on the phone as everything else does.

## Trade-offs

- 16 kHz audio is enough for the models and keeps files small, but it is not a hi-fi recording.
- Recordings are not encrypted by the app. Android's storage encryption covers them, and an append-only plain file is easiest to recover.
- The key works while the phone is locked, or transcription could not go on.
- Speakers are grouped with simple averages, not a trained model. That is fast and easy to explain, but not the best there is.
