package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class SegmentsTest {
    private static final Segments.Segment ANNA = new Segments.Segment(0, 3, 0);
    private static final Segments.Segment BEN = new Segments.Segment(2, 4, 1);
    private static final List<Segments.Segment> OVERLAPPING = List.of(ANNA, BEN);

    @Test public void readsSegmentsWithinTheAudio() {
        assertEquals(List.of(new Segments.Segment(0, 2, 1), new Segments.Segment(3, 5, 0)),
            Segments.of(new float[] {-1, 2, 1, 3, 9, 0}, 5));
    }

    @Test public void wordBelongsToTheVoiceThatCoversIt() {
        assertEquals(new Segments.Owner(0, false), Segments.owner(0.5, 1, OVERLAPPING));
        assertEquals(new Segments.Owner(1, false), Segments.owner(3.2, 3.8, OVERLAPPING));
    }

    @Test public void wordUnderTwoVoicesIsOverlapWithoutSpeaker() {
        assertEquals(new Segments.Owner(-1, true), Segments.owner(2.2, 2.8, OVERLAPPING));
    }

    @Test public void wordJustOutsideASegmentBelongsToIt() {
        assertEquals(1, Segments.owner(4.1, 4.4, OVERLAPPING).segment());
        assertEquals(-1, Segments.owner(5, 6, OVERLAPPING).segment());
    }

    @Test public void clearSpeechLeavesOutOverlap() {
        var audio = new float[4 * Segments.RATE];
        for (int i = 0; i < audio.length; i++) audio[i] = i < 2 * Segments.RATE ? 0.1f : 0.9f;

        float[] clear = Segments.clearSpeech(audio, OVERLAPPING, 0);

        assertTrue(clear.length > Segments.RATE && clear.length < 2 * Segments.RATE);
        for (float sample : clear) assertEquals(0.1f, sample, 0);
    }

    @Test public void tooLittleClearSpeechIsNone() {
        var segments = List.of(new Segments.Segment(0, 0.4, 0));
        assertEquals(0, Segments.clearSpeech(new float[Segments.RATE], segments, 0).length);
    }

    @Test public void clearSpeechIsAtMostTwelveSeconds() {
        var segments = List.of(new Segments.Segment(0, 30, 0));
        assertTrue(Segments.clearSpeech(new float[30 * Segments.RATE], segments, 0).length <= 12 * Segments.RATE);
    }

    @Test public void wordAtABoundaryIsKeptByExactlyOneWindow() {
        assertFalse(Segments.owns(59.8, 60.2, 0, 60, false));
        assertTrue(Segments.owns(59.8, 60.2, 60, 120, false));
        assertTrue("the last window keeps a word at its very end", Segments.owns(120, 120, 60, 120, true));
    }
}
