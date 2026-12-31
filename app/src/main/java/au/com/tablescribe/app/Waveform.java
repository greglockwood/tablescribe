package au.com.tablescribe.app;

/**
 * The recent audio for the recording screen, reduced to the lowest and highest sample of each
 * twentieth of a second. It covers {@link #SECONDS} and takes the same memory however long the
 * recording is. Fed by the capture thread and read by the screen.
 */
final class Waveform {
    static final int SECONDS = 60, BARS_PER_SECOND = 20;
    /** Level shown for digital silence. */
    static final double SILENCE_DB = -90;
    private static final int BAR = Recording.RATE / BARS_PER_SECOND;
    private static final int FULL_SCALE = 32768, CLIPPED = 32760;
    /** How long a clipping warning stays up. */
    private static final int WARN_BARS = 2 * BARS_PER_SECOND;

    private final short[] low = new short[SECONDS * BARS_PER_SECOND];
    private final short[] high = new short[low.length];
    private long bars;
    private int filled, lowest, highest;
    private long clippedAt = -1;

    synchronized void add(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            if (filled == 0) {
                lowest = pcm[i];
                highest = pcm[i];
            }
            lowest = Math.min(lowest, pcm[i]);
            highest = Math.max(highest, pcm[i]);
            if (++filled < BAR) continue;
            int at = (int) (bars % low.length);
            low[at] = (short) lowest;
            high[at] = (short) highest;
            if (Math.max(-lowest, highest) >= CLIPPED) clippedAt = bars;
            bars++;
            filled = 0;
        }
    }

    /**
     * Fills the arrays with the latest bars, oldest first, as fractions of full scale from -1 to
     * 1. Bars from before the start of the recording are 0. Returns the number of bars since the
     * start, which tells how far the picture has moved.
     */
    synchronized long latest(float[] lows, float[] highs) {
        for (int i = 0; i < lows.length; i++) {
            long bar = bars - lows.length + i;
            boolean known = bar >= 0 && bar >= bars - low.length;
            lows[i] = known ? low[(int) (bar % low.length)] / (float) FULL_SCALE : 0;
            highs[i] = known ? high[(int) (bar % low.length)] / (float) FULL_SCALE : 0;
        }
        return bars;
    }

    /** The peak of the last quarter of a second in dBFS: 0 is the loudest that can be recorded. */
    synchronized double peakDb() {
        int peak = 0;
        for (long bar = Math.max(0, bars - BARS_PER_SECOND / 4); bar < bars; bar++) {
            int at = (int) (bar % low.length);
            peak = Math.max(peak, Math.max(-low[at], high[at]));
        }
        return peak == 0 ? SILENCE_DB : Math.max(SILENCE_DB, 20 * Math.log10(peak / (double) FULL_SCALE));
    }

    /** Whether the input was too loud to record cleanly in the last two seconds. */
    synchronized boolean clipping() {
        return clippedAt >= 0 && bars - clippedAt <= WARN_BARS;
    }

    synchronized void clear() {
        bars = 0;
        filled = 0;
        clippedAt = -1;
    }
}
