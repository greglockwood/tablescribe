package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;
import java.util.Map;

public class ExportsTest {
    private static final List<Bookmark> BOOKMARKS = List.of(new Bookmark(21, "Strahd appears"));

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File session;

    @Before public void setUp() throws Exception {
        session = folder.newFolder("session");
        TestSession.conversation(session);
        Transcript.saveNames(session, Map.of(1, "Anna <DM>"));
    }

    private String export(Exports.Format format, boolean complete, boolean names, boolean times) throws Exception {
        return Exports.export(format, Transcript.read(session), BOOKMARKS,
            new Exports.Options("Session 1", complete, names, times));
    }

    @Test public void markdownHasNamesTimesAndBookmarks() throws Exception {
        String text = export(Exports.Format.MARKDOWN, true, true, true);
        assertTrue(text, text.startsWith("# Session 1\n"));
        assertTrue(text, text.contains("[00:00:21] Strahd appears"));
        assertTrue(text, text.contains("[00:00:01] Anna <DM>:"));
        assertTrue(text, text.contains("It is Strahd"));
    }

    @Test public void namesAndTimesAreOptional() throws Exception {
        String text = export(Exports.Format.TEXT, true, false, false);
        assertFalse(text, text.contains("Anna"));
        assertFalse(text, text.contains("Speaker"));
        assertFalse(text, text.contains("00:00:01"));
        assertTrue(text, text.contains("Who goes there"));
    }

    @Test public void everyFormatMarksAPartialTranscript() throws Exception {
        for (Exports.Format format : Exports.Format.values()) {
            String partial = export(format, false, true, true), complete = export(format, true, true, true);
            if (format == Exports.Format.JSON) {
                assertFalse(new JSONObject(partial).getBoolean("complete"));
                assertTrue(new JSONObject(complete).getBoolean("complete"));
            } else {
                assertTrue(format.name(), partial.substring(0, 80).contains("Partial"));
                assertFalse(format.name(), complete.contains("Partial"));
            }
        }
    }

    @Test public void jsonHasEveryWordWithItsTime() throws Exception {
        var json = new JSONObject(export(Exports.Format.JSON, true, true, true));
        assertEquals(2, json.getInt("formatVersion"));
        assertEquals("Session 1", json.getString("name"));
        assertEquals("Anna <DM>", json.getJSONObject("speakers").getString("1"));
        assertEquals(6, json.getJSONArray("words").length());
        var word = json.getJSONArray("words").getJSONObject(5);
        assertEquals("Strahd", word.getString("text"));
        assertEquals(22, word.getDouble("start"), 0.001);
        assertEquals(2, word.getInt("speaker"));
        assertEquals("Strahd appears", json.getJSONArray("bookmarks").getJSONObject(0).getString("label"));
    }

    @Test public void jsonWithoutNamesHasNoSpeakers() throws Exception {
        var json = new JSONObject(export(Exports.Format.JSON, true, false, true));
        assertFalse(json.has("speakers"));
        assertFalse(json.getJSONArray("words").getJSONObject(0).has("speaker"));
    }

    @Test public void srtIsNumberedWithCommasInTimes() throws Exception {
        assertEquals("1\n00:00:01,000 --> 00:00:02,500\nAnna <DM>: Who goes there\n\n"
            + "2\n00:00:21,000 --> 00:00:22,500\nSpeaker 2: It is Strahd\n\n",
            export(Exports.Format.SRT, true, true, true));
    }

    @Test public void vttEscapesMarkup() throws Exception {
        String text = export(Exports.Format.VTT, true, true, true);
        assertTrue(text, text.startsWith("WEBVTT\n\n"));
        assertTrue(text, text.contains("00:00:01.000 --> 00:00:02.500\n<v Anna &lt;DM&gt;>Who goes there"));
    }

    @Test public void longTurnBecomesSeveralSubtitles() throws Exception {
        var words = new JSONObject[60];
        for (int i = 0; i < words.length; i++) words[i] = TestSession.word("word" + i, i * 0.5, 0);
        TestSession.window(session, 0, words);

        String text = export(Exports.Format.SRT, true, false, true);

        String[] cues = text.trim().split("\n\n");
        assertTrue("" + cues.length, cues.length > 3);
        for (String cue : cues) assertTrue(cue, cue.split("\n", 3)[2].length() <= 100);
        assertTrue(text.contains("word59"));
    }

    @Test public void mentionsFindWholeTermsUnderTheirCategories() throws Exception {
        String page = Mentions.markdown("Session 1", true, Transcript.read(session), BOOKMARKS,
            Vocabulary.categories("# NPCs\nstrahd\nStrah\n# Places\nBarovia"));
        assertTrue(page, page.contains("## NPCs"));
        assertTrue(page, page.contains("strahd: 00:00:21"));
        assertFalse(page, page.contains("Strah:"));
        assertFalse("nothing to show", page.contains("## Places"));
        assertTrue(page, page.contains("not a summary"));
    }
}
