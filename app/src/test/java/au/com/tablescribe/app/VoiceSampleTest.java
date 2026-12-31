package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import au.com.tablescribe.app.Segments.Segment;
import au.com.tablescribe.app.SpeakerGrouping.Key;
import au.com.tablescribe.app.SpeakerGrouping.Voice;

public class VoiceSampleTest {
    private static final float[] ANNA = {1, 0, 0}, BEN = {0, 1, 0};

    /** Alternates two seconds of sound at one level with one second at another. */
    private static float[] audio(double speech, double pause) {
        var audio = new float[30 * Segments.RATE];
        for (int i = 0; i < audio.length; i++) {
            double level = i / Segments.RATE % 3 < 2 ? speech : pause;
            audio[i] = (float) (i % 2 == 0 ? level : -level);
        }
        return audio;
    }

    private static List<Segment> segments() {
        var segments = new ArrayList<Segment>();
        for (int start = 0; start < 30; start += 3) segments.add(new Segment(start, start + 2, 0));
        return segments;
    }

    private static List<Voice> voices(int count, double seconds, float[] vector) {
        var voices = new ArrayList<Voice>();
        for (int i = 0; i < count; i++) voices.add(new Voice(new Key(0, i), i, i + seconds, seconds, vector));
        return voices;
    }

    @Test public void goodSample() {
        var verdict = VoiceSample.judge(audio(0.2, 0.001), segments(), voices(10, 2, ANNA));
        assertEquals(List.of(), verdict.problems());
        assertTrue(verdict.usable());
    }

    @Test public void tooShort() {
        var verdict = VoiceSample.judge(audio(0.2, 0.001), segments(), voices(3, 2, ANNA));
        assertFalse(verdict.usable());
        assertEquals(1, verdict.problems().size());
    }

    @Test public void twoPeopleOneAfterTheOther() {
        var voices = voices(3, 5, ANNA);
        voices.add(new Voice(new Key(0, 9), 20, 25, 5, BEN));
        assertFalse(VoiceSample.judge(audio(0.2, 0.001), segments(), voices).usable());
    }

    @Test public void twoPeopleAtOnce() {
        var segments = segments();
        segments.add(new Segment(0, 2, 1));
        assertFalse(VoiceSample.judge(audio(0.2, 0.001), segments, voices(10, 2, ANNA)).usable());
    }

    @Test public void loudOrNoisySampleCanStillBeUsed() {
        var loud = VoiceSample.judge(audio(1, 0.001), segments(), voices(10, 2, ANNA));
        assertEquals(1, loud.problems().size());
        assertTrue(loud.usable());
        var noisy = VoiceSample.judge(audio(0.2, 0.1), segments(), voices(10, 2, ANNA));
        assertEquals(1, noisy.problems().size());
        assertTrue(noisy.usable());
    }

    @Test public void bestLeavesOutOtherVoicesAndMigratedOnes() {
        var voices = voices(15, 4, ANNA);
        voices.add(new Voice(new Key(1, 0), 60, 70, 10, BEN));
        voices.add(new Voice(new Key(VoiceData.EARLIER, 1), 0, 0, 100, ANNA));

        var best = VoiceSample.best(voices);

        assertEquals(10, best.size());
        assertTrue(best.stream().allMatch(voice -> voice.key().window() == 0));
    }

    @Test public void tooLittleSpeechToEnrolFromASession() {
        assertTrue(VoiceSample.best(voices(3, 4, ANNA)).isEmpty());
        assertTrue(VoiceSample.best(List.of()).isEmpty());
    }
}
