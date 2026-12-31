package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

public class WaveformTest {
    private final Waveform waveform = new Waveform();

    private void add(double seconds, int value) {
        var pcm = new short[(int) (seconds * Recording.RATE)];
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (i % 2 == 0 ? value : -value);
        waveform.add(pcm, pcm.length);
    }

    @Test public void silence() {
        add(1, 0);
        assertEquals(Waveform.SILENCE_DB, waveform.peakDb(), 0.01);
        assertFalse(waveform.clipping());
    }

    @Test public void levelIsRelativeToFullScale() {
        add(1, 16384);
        assertEquals(-6.02, waveform.peakDb(), 0.05);
        add(1, 3277);
        assertEquals("only the last quarter of a second counts", -20, waveform.peakDb(), 0.05);
    }

    @Test public void clippingWarningGoesAfterTwoSeconds() {
        add(0.5, 32767);
        assertTrue(waveform.clipping());
        add(1, 1000);
        assertTrue(waveform.clipping());
        add(2, 1000);
        assertFalse(waveform.clipping());
    }

    @Test public void latestBarsComeLast() {
        add(1, 8192);
        add(1, 16384);
        var lows = new float[3 * Waveform.BARS_PER_SECOND];
        var highs = new float[lows.length];

        assertEquals(2 * Waveform.BARS_PER_SECOND, waveform.latest(lows, highs));

        assertEquals("before the start", 0, highs[0], 0);
        assertEquals(0.25, highs[Waveform.BARS_PER_SECOND + 1], 0.001);
        assertEquals(0.5, highs[highs.length - 1], 0.001);
        assertEquals(-0.5, lows[lows.length - 1], 0.001);
    }

    @Test public void staysTheSameSizeInALongRecording() {
        for (int minute = 0; minute < 10; minute++) add(60, 8192);
        var highs = new float[Waveform.SECONDS * Waveform.BARS_PER_SECOND];
        assertEquals(600 * Waveform.BARS_PER_SECOND, waveform.latest(new float[highs.length], highs));
        var expected = new float[highs.length];
        Arrays.fill(expected, 0.25f);
        org.junit.Assert.assertArrayEquals(expected, highs, 0.001f);
    }
}
