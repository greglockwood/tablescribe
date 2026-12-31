# Changelog

## 0.2.0-alpha (unreleased)

### Added

- Recording in the app, also with the screen locked, with a live waveform, pause, bookmarks and recovery after a crash.
- Speakers screen: speakers who sound alike are suggested as one person, with samples to listen to. Confirm, name, merge or split them.
- Number of people, taken from the campaign. It no longer limits how many voices are told apart, because one person can have several.
- Enrolled voices: people who agree are recognised in later sessions, in their own and their characters' voices.
- Correcting text and speakers, find and replace, and playback from any turn.
- Search across sessions.
- Export as plain text, SRT and WebVTT, and a list of the names and terms heard.
- Players in campaigns; archiving campaigns; importing and exporting vocabulary lists.
- "Transcribe again" with other vocabulary, as a new session.
- A lasting notification when a transcript is ready or has failed.
- A privacy check of the built app, and continuous integration.

### Changed

- Speakers are compared over the whole session instead of minute by minute. Far fewer words stay unassigned.
- Vocabulary terms are given to TinyASR one by one, so long lists work.
- Progress notifications are updated at most every two seconds. Android used to drop them.
- JSON exports have format version 2, with bookmarks and uncertain words.

### Security

- Voice data is encrypted with a key from Android Keystore.
- App data is excluded from device transfer as well as from backups.
- The native adapter no longer contains Rust's unused networking code.

### Upgrading from 0.1.0

Install over the old version; sessions stay readable, and paused ones can be resumed. When the app first starts, it encrypts the voices that 0.1.0 had stored in the open.

0.1.0 kept only an average voice for each speaker. For its sessions, speakers can be suggested, merged and named, but not split or enrolled. "Identify speakers again" on the speakers screen changes that. It needs the original audio file.

## 0.1.0-alpha

First version: transcribes imported recordings, tells speakers apart, campaigns, vocabulary lists and the TableScribe folder.
