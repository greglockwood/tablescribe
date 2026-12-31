package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import au.com.tablescribe.app.Corrections.Position;

public class CorrectionsTest {
    private static final List<Position> PASSAGE =
        List.of(new Position(0, 0), new Position(0, 1), new Position(0, 2), new Position(1, 0));
    private static final List<String> WORDS = List.of("the", "castle", "raven", "loft");

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private final Corrections corrections = new Corrections();

    /** What is shown for each word of the passage. */
    private List<String> shown() {
        var texts = new ArrayList<String>();
        for (int i = 0; i < PASSAGE.size(); i++) texts.add(corrections.text(PASSAGE.get(i), WORDS.get(i)));
        return texts;
    }

    @Test public void changedWordKeepsItsPlace() throws Exception {
        corrections.setText(PASSAGE, WORDS, "the crypt raven loft");
        assertEquals(List.of("the", "crypt", "raven", "loft"), shown());
        assertFalse(corrections.corrected(PASSAGE.get(0)));
        assertTrue(corrections.corrected(PASSAGE.get(1)));
    }

    @Test public void fewerWordsGoToTheFirstChangedOne() throws Exception {
        corrections.setText(PASSAGE, WORDS, "the castle Ravenloft");
        assertEquals(List.of("the", "castle", "Ravenloft", ""), shown());
    }

    @Test public void addedWordsGoWithTheWordBefore() throws Exception {
        corrections.setText(PASSAGE, WORDS, "the castle raven loft of Barovia");
        assertEquals(List.of("the", "castle", "raven", "loft of Barovia"), shown());
    }

    @Test public void undoRestoresWhatWasRecognised() throws Exception {
        corrections.setText(PASSAGE, WORDS, "something else entirely was said here");
        corrections.setSpeaker(PASSAGE, 4);
        corrections.undo(PASSAGE);
        assertEquals(WORDS, shown());
        assertEquals(2, corrections.speaker(PASSAGE.get(0), 2));
        assertFalse(corrections.corrected(PASSAGE.get(0)));
    }

    @Test public void reassignsSingleWords() throws Exception {
        corrections.setSpeaker(List.of(PASSAGE.get(1)), 3);
        assertEquals(3, corrections.speaker(PASSAGE.get(1), 1));
        assertEquals(1, corrections.speaker(PASSAGE.get(2), 1));
    }

    @Test public void mergesFollowEachOtherAndCanBeUndone() throws Exception {
        corrections.merge(1, 2);
        corrections.merge(2, 3);
        assertEquals(3, corrections.speaker(PASSAGE.get(0), 1));
        assertEquals(3, corrections.speaker(PASSAGE.get(0), 2));
        assertTrue(corrections.hasMerged(3));

        corrections.unmerge(3);
        assertFalse(corrections.hasMerged(3));
        assertEquals(2, corrections.speaker(PASSAGE.get(0), 2));
    }

    @Test public void mergingBackAndForthEnds() throws Exception {
        corrections.merge(1, 2);
        corrections.merge(2, 1);
        assertEquals(corrections.speaker(PASSAGE.get(0), 1), corrections.speaker(PASSAGE.get(0), 2));
    }

    @Test public void speakersKeptApartFollowMerging() throws Exception {
        corrections.keepApart(7, 3);
        assertEquals(Set.of(Set.of(3, 7)), corrections.apart());
        corrections.merge(7, 9);
        assertEquals(Set.of(Set.of(3, 9)), corrections.apart());
        corrections.merge(9, 3);
        assertEquals("the user has decided otherwise", Set.of(), corrections.apart());
    }

    @Test public void surviveARestart() throws Exception {
        corrections.setText(PASSAGE, WORDS, "the crypt raven loft");
        corrections.setSpeaker(List.of(PASSAGE.get(3)), 7);
        corrections.merge(4, 5);
        corrections.keepApart(5, 7);
        corrections.write(folder.getRoot());

        Corrections read = Corrections.read(folder.getRoot());
        assertEquals("crypt", read.text(PASSAGE.get(1), "castle"));
        assertEquals(7, read.speaker(PASSAGE.get(3), 1));
        assertEquals(5, read.speaker(PASSAGE.get(0), 4));
        assertEquals(Set.of(Set.of(5, 7)), read.apart());
        assertTrue(read.speakers().containsAll(Set.of(4, 5, 7)));
    }
}
