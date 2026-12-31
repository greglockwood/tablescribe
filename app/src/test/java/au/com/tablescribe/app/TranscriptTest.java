package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import au.com.tablescribe.app.SpeakerGrouping.Key;

public class TranscriptTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File session;

    @Before public void setUp() throws Exception {
        session = folder.newFolder("session");
    }

    private List<String> turns() throws Exception {
        var transcript = Transcript.read(session);
        var turns = new ArrayList<String>();
        for (var turn : transcript.turns()) turns.add(transcript.name(turn.speaker()) + ": " + turn.text());
        return turns;
    }

    @Test public void wordsAreGroupedIntoTurnsBySpeaker() throws Exception {
        TestSession.conversation(session);
        assertEquals(List.of("Speaker 1: Who goes there", "Speaker 2: It is Strahd"), turns());
        assertEquals(Map.of(1, 3, 2, 3), Transcript.read(session).wordCounts());
    }

    @Test public void silenceStartsANewTurn() throws Exception {
        TestSession.window(session, 0, TestSession.word("One", 1, 0), TestSession.word("two", 8, 0));
        assertEquals(2, Transcript.read(session).turns().size());
    }

    @Test public void joinedWordsHaveNoSpace() throws Exception {
        TestSession.window(session, 0, TestSession.word("Strahd", 1, 0), TestSession.word("'s", 1.5, 0).put("join", true));
        assertEquals("Strahd's", Transcript.read(session).turns().get(0).text());
    }

    @Test public void overlapIsKeptApart() throws Exception {
        TestSession.window(session, 0, TestSession.word("One", 1, 0),
            TestSession.word("two", 1.5, -1).put("overlap", true));
        var turns = Transcript.read(session).turns();
        assertFalse(turns.get(0).overlap());
        assertTrue(turns.get(1).overlap());
    }

    @Test public void wordsWithoutASpeakerAreUnassigned() throws Exception {
        TestSession.window(session, 0, TestSession.word("Hello", 1, -1));
        assertEquals(List.of("Unassigned: Hello"), turns());
        assertEquals(Map.of(0, 1), Transcript.read(session).wordCounts());
    }

    @Test public void userNamesComeBeforeRecognisedVoices() throws Exception {
        TestSession.conversation(session);
        Speakers speakers = Speakers.read(session);
        speakers.setMatches(Map.of(1, new Speakers.Match("Anna", 0.8), 2, new Speakers.Match("Cleo", 0.7)));
        speakers.write(session);
        Transcript.saveNames(session, Map.of(2, "Ben"));

        var transcript = Transcript.read(session);
        assertTrue(transcript.name(1), transcript.name(1).startsWith("Anna ("));
        assertEquals("Ben", transcript.name(2));
    }

    @Test public void correctionsAreShown() throws Exception {
        TestSession.conversation(session);
        var turn = Transcript.read(session).turns().get(1);
        var corrections = new Corrections();
        corrections.setText(turn.positions(), List.of("It", "is", "Strahd"), "It is Ireena");
        corrections.setSpeaker(turn.positions(), 1);
        corrections.write(session);

        assertEquals(List.of("Speaker 1: Who goes there", "Speaker 1: It is Ireena"), turns());
        assertTrue(Transcript.read(session).turns().get(1).corrected());
    }

    @Test public void readsSessionsOfVersion010() throws Exception {
        JsonFile.write(SessionStore.chunk(session, 0), new JSONObject().put("index", 0).put("words", new JSONArray()
            .put(new JSONObject().put("text", "Hello").put("start", 1).put("end", 1.4).put("speaker", 2)
                .put("overlap", false).put("join", false))));
        assertEquals(List.of("Speaker 2: Hello"), turns());
    }

    @Test public void earlierWordsStayWithTheirSpeakerWhenTheSessionContinues() throws Exception {
        JsonFile.write(SessionStore.chunk(session, 0), new JSONObject().put("index", 0).put("words", new JSONArray()
            .put(new JSONObject().put("text", "Hello").put("start", 1).put("end", 1.4).put("speaker", 2)
                .put("overlap", false).put("join", false))));
        TestSession.window(session, 1, TestSession.word("again", 61, TestSession.ANNA));
        var voices = new ArrayList<>(TestSession.voices(1));
        voices.add(new SpeakerGrouping.Voice(new Key(VoiceData.EARLIER, 2), 0, 0, 12, new float[] {1, 0, 0}));
        voices.add(new SpeakerGrouping.Voice(new Key(VoiceData.EARLIER, 1), 0, 0, 12, new float[] {0, 1, 0}));

        TestSession.group(session, voices);

        assertEquals(List.of("Speaker 2: Hello", "Speaker 2: again"), turns());
    }

    /** Version 0.1.0 heard Anna as speakers 3 and 8. Then the segments were identified again. */
    @Test public void identifyingAgainKeepsNumbersWordsAndCorrections() throws Exception {
        TestSession.window(session, 0,
            TestSession.word("Who", 1, TestSession.ANNA).put("speaker", 8),
            TestSession.word("goes", 1.5, TestSession.ANNA).put("speaker", 3),
            TestSession.word("there", 2, TestSession.ANNA).put("speaker", 3),
            TestSession.word("Strahd", 22, TestSession.BEN).put("speaker", 0));
        Transcript.saveNames(session, Map.of(3, "Anna"));
        assertFalse(Transcript.read(session).hasEarlierSpeakers());

        TestSession.group(session, TestSession.voices(0));

        var turns = turns();
        assertEquals("Anna: Who goes there", turns.get(0));
        assertTrue("whom version 0.1.0 left unassigned gets an unused number",
            turns.get(1).matches("Speaker [^38]: Strahd"));
    }

    @Test public void mergedSpeakerHasSeveralVoices() throws Exception {
        TestSession.conversation(session);
        var corrections = new Corrections();
        corrections.merge(2, 1);
        corrections.write(session);

        var transcript = Transcript.read(session);
        assertEquals(2, transcript.byRecognisedSpeaker(transcript.voicesOf(1, TestSession.voices(0))).size());
    }

    @Test public void sampleIsTheLongestTurnWithoutOtherVoices() throws Exception {
        TestSession.window(session, 0, TestSession.word("Short", 1, 0), TestSession.word("A", 10, 0),
            TestSession.word("longer", 11, 0), TestSession.word("Both", 20, 0).put("overlap", true),
            TestSession.word("talk", 21, 0).put("overlap", true), TestSession.word("now", 22, 0).put("overlap", true));
        TestSession.group(session, TestSession.voices(0));
        assertEquals("A longer", Transcript.read(session).sample(1).text());
        assertEquals(null, Transcript.read(session).sample(5));
    }

    @Test public void voicesFollowCorrections() throws Exception {
        TestSession.conversation(session);
        var corrections = new Corrections();
        corrections.merge(2, 1);
        corrections.write(session);

        var transcript = Transcript.read(session);
        assertEquals(2, transcript.voicesOf(1, TestSession.voices(0)).size());
        assertEquals(0, transcript.voicesOf(2, TestSession.voices(0)).size());
    }

    @Test public void deletingVoiceDataKeepsSpeakers() throws Exception {
        TestSession.conversation(session);
        TestSession.group(session, List.of());
        assertEquals(List.of("Speaker 1: Who goes there", "Speaker 2: It is Strahd"), turns());
    }

    @Test public void timestampsGoOnAfterTenHours() {
        assertEquals("00:00:00", Transcript.timestamp(0));
        assertEquals("12:05:09", Transcript.timestamp(12 * 3600 + 5 * 60 + 9.9));
    }
}
