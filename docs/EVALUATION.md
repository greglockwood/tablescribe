# Evaluation

What is known about accuracy, and how. **None of this was measured on a real game session.** All conversations were simulated on a computer from single-speaker recordings, so the results only compare one way of working with another. They say little about your table: real rooms add distance, echo, laughter, dice and people who talk at once. [DEVICE_TEST_PLAN.md](DEVICE_TEST_PLAN.md) describes how to measure a real one.

## Method

Speech from [LibriSpeech](https://www.openslr.org/12) (CC BY 4.0) was mixed into conversations of five or six people with short turns, overlaps, pauses and background noise. The constants in the code were chosen on one set of conversations and the numbers below come from others ("held out"), unless stated otherwise. The same models ran on a computer; an 8-minute conversation was also run through the app on an Android 15 emulator.

"Right", "wrong" and "unassigned" are shares of the time in which one person speaks. They do not add up to 100%, because some speech (8 or 9%) is not detected as such. Each person is matched with one speaker, or with one group of speakers, in the most favourable way.

For character voices, half of the people used a second voice in about 35% of their turns. It was made by shifting pitch and formants, which is cruder than acting.

## Who speaks

| Held-out conversations | Right | Wrong | Unassigned |
| --- | --- | --- | --- |
| Version 0.1.0, limited to the number of people | 32% | 17% | 43% |
| Version 0.1.0, no limit | 35% | 55% | 2% |
| Now | 63% | 17% | 11% |

In the app on the emulator (8 minutes, share of words): version 0.1.0 had 47% right, 2% wrong and 51% unassigned in the first three minutes. Now it is 82%, 9% and 9% for all eight.

## Which speakers are one person

`People` suggests groups for the user to confirm. This table is for accepting every suggestion unchanged, with the right number of people entered. "Best possible" is what perfect grouping of the same speakers would give.

| Held-out conversations | Before | Suggested | Best possible |
| --- | --- | --- | --- |
| Session of version 0.1.0 (61 to 86 speakers) | 38% right, 40% wrong | 56% right, 21% wrong | 59% right |
| The same, with character voices | 29% right, 44% wrong | 43% right, 29% wrong | 58% right |
| Session of this version | 63% right, 17% wrong | 64% right, 17% wrong | 65% right |
| The same, with character voices | 54% right, 33% wrong | 56% right, 31% wrong | 75% right |

- 258 of 298 suggested pairs were right (87%). Of those marked "less sure", 34 of 52 were (65%).
- Joining the remaining groups by force until there were as many as people was wrong in 13 of 14 cases with character voices, so the app does not do it. A player's own voice was often not even the most similar one to their character's.
- In the app on the emulator, a session that version 0.1.0 had completed went from 54% of words right to 77% by confirming all suggestions, and to 82% by identifying the speakers again from the audio.

## Enrolled voices

A voice matches from a similarity of 0.60 with a lead of 0.08 over the next person. With 32 voices, 28 were recognised from a sample of 10 to 20 seconds and 31 from one of 30 seconds. Between 1 and 3 of 32 people who were not enrolled were taken for somebody who was.

Voices enrolled from the first half of a conversation were looked for in its second half:

| Enrolled | Own voices recognised | Character voices recognised |
| --- | --- | --- |
| Own voice only | 23 of 23 | 0 of 10 |
| Own and character's voice | 23 of 23 | 10 of 10 |

This is optimistic: it is the same recording, and a simulated character voice is always the same.

## Vocabulary

48 clips with 104 rare terms, and two hours of simulated talk without any:

| | Terms recognised, list of 25 | Terms recognised, list of 131 | Terms heard that nobody said, in 2 hours |
| --- | --- | --- | --- |
| No vocabulary | 14% | 14% | 0 |
| Version 0.1.0 (one text) | 65% | 31% | 0 |
| Now (separate phrases) | 67% | 65% | 6 |

The word error rate on ordinary LibriSpeech speech was 5.1% without vocabulary and 5.2% with it.

## Not measured

- Word and speaker accuracy on real recordings, or on the voices of any particular group.
- Time, heat, battery and peak memory on a phone, and sessions of several hours.
- Whether enrolled voices are recognised weeks later or in another room.
