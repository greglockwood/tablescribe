# Device test plan

What only a real phone and a real table can show. Written for a Galaxy S22 Ultra; note the phone, Android version and commit. Everyone who is recorded must agree, and recordings, transcripts and voice data stay on the phone. Write down numbers only.

Finish or pause any running transcription first, and save important recordings as files.

## 1. Upgrade (10 minutes)

1. Install over the old version with `adb install -r`. Never uninstall: that deletes all sessions.
2. Every old session opens, with the same words and names. A paused one resumes.
3. On the speakers screen of a completed old session, enter the number of people, go through the suggestions and confirm. Note how many suggestions were right.
4. Try "Identify speakers again" there. The words and names stay. Compare who says what in five passages with before.

## 2. Recorder (30 minutes)

1. Record 10 minutes with the phone locked. The length matches a clock to within a second, and there are no gaps.
2. Pause and continue from the notification on the lock screen.
3. Get a phone call. The app says that it records silence, and goes on afterwards.
4. Force-stop the app while it records. The session can be continued, and at most the last second is missing.
5. Mark moments. They are at the right places on playback.
6. Whisper, talk normally and shout from every seat. Watch the level, and note which seats are hard to hear.

## 3. A short table test (1 hour)

1. Record 15 minutes of play with everyone, including character voices.
2. For five minutes, write down who says what. Count the words that are wrong, and the words that went to the wrong speaker or to none.
3. Time how long it takes to get all speakers named. Note each suggestion you had to correct.
4. Enrol two people who agree, one of them with a character voice. Record another 10 minutes and see who is recognised.
5. Repeat the transcription with and without the vocabulary list, and compare the names.

## 4. A whole session (3 to 5 hours)

1. Record it with the phone locked and plugged in. Note battery, temperature and storage every hour.
2. Transcribe it overnight. Note the time taken, whether it paused for heat, and whether it reached Android's limit of six hours.
3. Memory while it runs: `adb shell dumpsys meminfo au.com.tablescribe.app`.
4. Check that times still match the audio in the last ten minutes.
5. Scroll, search and play in the finished transcript.

## 5. Privacy (15 minutes)

1. Android's app info shows no network permission, and the app uses no data.
2. Do a full round in aeroplane mode.
3. Look through the TableScribe folder: only names, words and times.
4. Delete an enrolled person and a session. In a debug build, `adb shell run-as au.com.tablescribe.app find files` shows that their files are gone.

## 6. Accessibility

Use the app with TalkBack, with the largest font size, and in landscape.
