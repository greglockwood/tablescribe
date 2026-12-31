package au.com.tablescribe.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Works with the speech segments that the diariser finds in one transcription window. Its own
 * speaker numbers are used only to tell which segments are different people talking at once:
 * {@link SpeakerGrouping} decides who speaks across the session.
 */
final class Segments {
    static final int RATE = 16000;
    /** A segment needs this much clear speech for a voice embedding, in seconds. */
    static final double MIN_CLEAR = 0.5;
    private static final double MAX_CLEAR = 12, MIN_PIECE = 0.3, EDGE = 0.08;
    /** How far a word may be from a segment: recognised times are not exact. */
    private static final double NEAR = 0.3;

    /** Times are in seconds from the start of the window's audio. */
    record Segment(double start, double end, int voice) {}

    /** {@code segment} is an index into the window's segments, or -1 if it is unclear who speaks. */
    record Owner(int segment, boolean overlap) {}

    private Segments() {}

    /** From the diariser's output: start, end and voice number of each segment in turn. */
    static List<Segment> of(float[] diarised, double length) {
        var segments = new ArrayList<Segment>();
        for (int i = 0; i + 2 < diarised.length; i += 3) {
            double start = Math.max(0, diarised[i]), end = Math.min(length, diarised[i + 1]);
            if (end > start) segments.add(new Segment(start, end, (int) diarised[i + 2]));
        }
        return segments;
    }

    /**
     * The clear speech of one segment, at most 12 seconds: its audio without the edges and
     * without parts where another voice speaks too. Empty if less than {@link #MIN_CLEAR} remains.
     */
    static float[] clearSpeech(float[] audio, List<Segment> segments, int index) {
        Segment segment = segments.get(index);
        var clear = new ArrayList<double[]>();
        clear.add(new double[] {Math.max(0, segment.start() + EDGE),
            Math.min(audio.length / (double) RATE, segment.end() - EDGE)});
        for (Segment other : segments) {
            if (other.voice() == segment.voice()) continue;
            var rest = new ArrayList<double[]>();
            for (double[] piece : clear) {
                if (intersection(piece[0], piece[1], other.start(), other.end()) <= 0) {
                    rest.add(piece);
                    continue;
                }
                rest.add(new double[] {piece[0], other.start()});
                rest.add(new double[] {other.end(), piece[1]});
            }
            clear = rest;
        }
        clear.removeIf(piece -> piece[1] - piece[0] < MIN_PIECE);
        clear.sort(Comparator.comparingDouble((double[] piece) -> piece[1] - piece[0]).reversed());

        var out = new float[(int) (MAX_CLEAR * RATE)];
        int length = 0;
        for (double[] piece : clear) {
            int from = (int) Math.ceil(piece[0] * RATE);
            int count = Math.min((int) (piece[1] * RATE) - from, out.length - length);
            System.arraycopy(audio, from, out, length, count);
            length += count;
        }
        return length < MIN_CLEAR * RATE ? new float[0] : Arrays.copyOf(out, length);
    }

    /**
     * The segment a word belongs to: the one covering most of it, or else the nearest one within
     * 0.3 seconds. There is none if two voices cover the word about equally.
     */
    static Owner owner(double start, double end, List<Segment> segments) {
        end = Math.max(end, start + 0.02); // Some words are recognised as a point in time.
        int best = -1, nearest = -1;
        double most = 0, second = 0, distance = NEAR;
        for (int i = 0; i < segments.size(); i++) {
            Segment segment = segments.get(i);
            double covered = intersection(start, end, segment.start(), segment.end());
            if (covered > most) {
                if (best >= 0 && segments.get(best).voice() != segment.voice()) second = most;
                most = covered;
                best = i;
            } else if (covered > 0 && segments.get(best).voice() != segment.voice()) {
                second = Math.max(second, covered);
            }
            double gap = Math.max(segment.start() - end, start - segment.end());
            if (gap >= 0 && gap <= distance) {
                distance = gap;
                nearest = i;
            }
        }
        if (best < 0) return new Owner(nearest, false);
        boolean overlap = overlaps(start, end, segments);
        return new Owner(most - second < (end - start) * 0.12 ? -1 : best, overlap);
    }

    private static boolean overlaps(double start, double end, List<Segment> segments) {
        for (Segment a : segments) for (Segment b : segments) {
            if (a.voice() < b.voice() && intersection(Math.max(start, a.start()), Math.min(end, a.end()),
                b.start(), b.end()) > 0.02) return true;
        }
        return false;
    }

    /**
     * Whether a word belongs to a block of audio. Neighbouring windows both hear the words at
     * their boundary; the block with the word's midpoint keeps it.
     */
    static boolean owns(double start, double end, double blockStart, double blockEnd, boolean last) {
        double midpoint = (start + end) / 2;
        return midpoint >= blockStart && (midpoint < blockEnd || last && midpoint <= blockEnd);
    }

    private static double intersection(double a, double b, double c, double d) {
        return Math.max(0, Math.min(b, d) - Math.max(a, c));
    }
}
