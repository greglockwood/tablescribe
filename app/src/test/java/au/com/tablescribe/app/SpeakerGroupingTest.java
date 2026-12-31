package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import au.com.tablescribe.app.SpeakerGrouping.Key;
import au.com.tablescribe.app.SpeakerGrouping.Voice;

public class SpeakerGroupingTest {
    private static final float[] ANNA = {1, 0.05f, 0, 0}, BEN = {0, 1, 0.05f, 0}, CLEO = {0.05f, 0, 1, 0};

    /** A segment of {@code seconds} seconds in the given minute. Segments never overlap. */
    private static Voice voice(int window, int segment, double seconds, float... vector) {
        double start = window * 60 + segment * 15;
        return new Voice(new Key(window, segment), start, start + seconds, seconds, vector);
    }

    private static Map<Key, SpeakerGrouping.Label> labels(List<Voice> voices) {
        return SpeakerGrouping.group(voices, Map.of(), List.of()).labels();
    }

    private static int speaker(Map<Key, SpeakerGrouping.Label> labels, int window, int segment) {
        return labels.get(new Key(window, segment)).speaker();
    }

    @Test public void segmentNumbersDoNotDecideWhoSpeaks() {
        var labels = labels(List.of(voice(0, 0, 10, ANNA), voice(0, 1, 10, BEN),
            voice(1, 0, 10, BEN), voice(1, 1, 10, ANNA)));

        assertEquals("new speakers are numbered in order of appearance", 1, speaker(labels, 0, 0));
        assertEquals(2, speaker(labels, 0, 1));
        assertEquals(2, speaker(labels, 1, 0));
        assertEquals(1, speaker(labels, 1, 1));
    }

    @Test public void segmentUnlikeAnySpeakerIsUnassigned() {
        var labels = labels(List.of(voice(0, 0, 10, ANNA), voice(0, 1, 10, BEN), voice(0, 2, 0.6, CLEO)));
        assertEquals(0, speaker(labels, 0, 2));
    }

    @Test public void shortSegmentGoesToTheMostSimilarSpeaker() {
        var labels = labels(List.of(voice(0, 0, 10, ANNA), voice(0, 1, 10, BEN), voice(0, 2, 0.6, 0.2f, 0.9f, 0, 0)));
        assertEquals(speaker(labels, 0, 1), speaker(labels, 0, 2));
    }

    @Test public void segmentBetweenTwoSpeakersIsUnassigned() {
        var labels = labels(List.of(voice(0, 0, 10, ANNA), voice(0, 1, 10, BEN), voice(0, 2, 0.6, 1, 1.02f, 0, 0)));
        assertEquals(0, speaker(labels, 0, 2));
    }

    @Test public void similarVoicesAtTheSameTimeAreDifferentPeople() {
        var labels = labels(List.of(
            new Voice(new Key(0, 0), 0, 10, 10, new float[] {1, 0.5f, 0}),
            new Voice(new Key(0, 1), 1, 11, 10, new float[] {1, -0.5f, 0})));
        assertNotEquals(speaker(labels, 0, 0), speaker(labels, 0, 1));
    }

    @Test public void speakersKeepTheirNumbersWhenMoreIsTranscribed() {
        var previous = Map.of(new Key(0, 0), 5, new Key(0, 1), 2);
        var labels = SpeakerGrouping.group(List.of(voice(0, 0, 10, ANNA), voice(0, 1, 10, BEN),
            voice(1, 0, 40, CLEO)), previous, List.of(1)).labels();

        assertEquals(5, speaker(labels, 0, 0));
        assertEquals(2, speaker(labels, 0, 1));
        assertTrue("neither used nor meaningful", !Set.of(0, 1, 2, 5).contains(speaker(labels, 1, 0)));
    }

    @Test public void numberWithANameIsPreferred() {
        var voices = List.of(voice(0, 0, 30, ANNA), voice(0, 1, 5, ANNA));
        var previous = Map.of(new Key(0, 0), 1, new Key(0, 1), 2);
        assertEquals(1, speaker(SpeakerGrouping.group(voices, previous, List.of()).labels(), 0, 0));
        assertEquals(2, speaker(SpeakerGrouping.group(voices, previous, List.of(2)).labels(), 0, 0));
    }

    @Test public void nothingToGroup() {
        assertTrue(labels(List.of()).isEmpty());
    }

    @Test public void splitFindsTheOneWhoSpeaksLess() {
        var voices = new ArrayList<Voice>();
        for (int window = 0; window < 4; window++) voices.add(voice(window, 0, 10, 1, 0.6f, 0));
        voices.add(voice(4, 0, 10, 0.6f, 1, 0));
        voices.add(voice(5, 0, 10, 0.62f, 1, 0));
        assertEquals(Set.of(new Key(4, 0), new Key(5, 0)), SpeakerGrouping.split(voices));
    }

    @Test public void oneSegmentCannotBeSplit() {
        assertTrue(SpeakerGrouping.split(List.of(voice(0, 0, 10, ANNA))).isEmpty());
        assertTrue(SpeakerGrouping.split(List.of()).isEmpty());
    }

    @Test public void centroidIsWeightedByDuration() {
        float[] centroid = SpeakerGrouping.centroid(List.of(voice(0, 0, 30, ANNA), voice(0, 1, 5, BEN)));
        assertTrue(SpeakerGrouping.cosine(centroid, SpeakerGrouping.normalised(ANNA))
            > SpeakerGrouping.cosine(centroid, SpeakerGrouping.normalised(BEN)));
    }
}
