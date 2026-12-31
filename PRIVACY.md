# Privacy

TableScribe records and transcribes people. Its promise is that recordings and voices do not leave the phone unless you send them somewhere yourself. This page says what is kept, where, and how to check it without trusting anyone.

## No network

The app does not ask for Android's internet permission, so Android refuses it any network connection. It also contains no code that would use one: no third-party Java libraries, no network classes, and no socket functions in its native libraries. `scripts/check-privacy.py` checks the built app for this on every change.

There are no accounts, no telemetry, no advertisements and no crash reports.

## What is kept, and where

"App storage" is private to TableScribe: other apps cannot read it on a phone that is not rooted.

| Data | Where | Encrypted by the app | Until |
| --- | --- | --- | --- |
| Recordings made in the app, with bookmarks | App storage, `recordings/` | No | You delete the last session that uses it |
| Decoded copy of an imported file | App storage, `sessions/…/audio.pcm` | No | The transcript is complete, or you delete the session |
| Your original audio file | Where it was; the app keeps its address | – | TableScribe never changes or deletes it |
| Transcript, corrections, names | App storage, `sessions/` | No | You delete the session |
| Voice data of a session | App storage, `sessions/…/voices-*.sealed` | **Yes** | You choose "Delete voice data" or delete the session |
| Enrolled voices | App storage, `enrolled-voices.sealed` | **Yes** | You delete the person or the campaign |
| Search index | App storage, a database | No | The session is deleted |
| Models | App storage, `models/` | No | You uninstall the app |
| Campaigns, vocabulary lists, copies of transcripts | **The TableScribe folder you choose** | No | You delete the session, or the files |
| Exports | Where you save them | No | You delete them |

Uninstalling the app removes everything in app storage. It does not remove the TableScribe folder or your exports.

Deleting removes files. Flash storage may physically keep old blocks for a while; Android's own storage encryption protects those.

## Voice data

To tell speakers apart, a model turns pieces of speech into 512 numbers that describe the voice. That is biometric data. It cannot be played back, but it can recognise a person, so:

- it is encrypted with AES-256-GCM before it is written. The key is made in Android Keystore and cannot be read out, not even by the app. It works while the phone is locked, because transcription does;
- it never goes into an export, the TableScribe folder or a log;
- deleting it does not change transcripts.

A session's voice data stays after transcription, so that speakers can be suggested, split or enrolled later. Use "More…", then "Delete voice data" once you are done.

Version 0.1.0 kept average voices unencrypted in app storage. They are encrypted when this version first starts.

## Enrolled voices

Recognising somebody in later sessions is optional and off until you enrol them. The app asks you to confirm that the person agrees. A sample is recorded into memory only: the sound is never written to storage, only the encrypted voice data is. Enrolled voices belong to one campaign, can be switched off, and are deleted with the person.

## Microphone

The app records only after you tap "Start recording" or "Start sample". While it records, Android shows its microphone indicator, and a notification with "Pause" and "Finish" stays visible, also with the screen locked. The waveform is computed in memory from the last minute and not kept.

If another app, such as a phone call, takes the microphone, Android gives TableScribe silence. The recording notes where.

Tell everyone at the table and get their agreement first. In many places the law requires it.

## The TableScribe folder

You choose this folder so that you can browse your transcripts. **Every app with access to it can read the names and transcripts in it**, and if it is synced to a cloud, that service gets them too. It never contains recordings, voice data or the address of your audio files.

The same goes for audio files and export places that Android's file picker offers: a cloud drive uses the network by itself.

## Backups

The app opts out of Android's backup and of transfer to a new phone. Manufacturers' own transfer tools may not respect this. Encrypted voice data would be unreadable on another phone, since the key stays behind. Save what you want to keep before you change phones.

## Permissions

| Permission | For |
| --- | --- |
| `RECORD_AUDIO` | Recording. Asked for when you first record |
| `POST_NOTIFICATIONS` | Showing progress and finished transcripts |
| `FOREGROUND_SERVICE`, `…_MICROPHONE`, `…_MEDIA_PROCESSING` | Recording and transcribing while the app is not on screen |
| `WAKE_LOCK` | The same with the screen off |

## What this does not protect against

- A rooted or compromised phone, or someone who has it unlocked.
- Debug builds: anyone who connects such a phone to a computer with USB debugging allowed can read app storage.
- Other apps with access to the TableScribe folder, and whoever you send an export to.
- Mistakes in Android itself. The missing internet permission is enforced by Android.

## Check it yourself

1. Build the app from source as [README.md](README.md) describes, or get an APK.
2. Run `scripts/check-privacy.py path/to.apk`. It lists each promise it checks and fails on anything unexpected.
3. On a phone, see "Permissions" in Android's app info. Then switch on aeroplane mode and use the app: everything works.
4. Read [ARCHITECTURE.md](ARCHITECTURE.md) for how data moves, and [SECURITY.md](SECURITY.md) for how to audit it. `docs/TableScribe-security-review-prompt.md` can brief an independent reviewer.
