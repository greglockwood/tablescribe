package au.com.tablescribe.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Judges whether speech is good enough to recognise a person by, and reduces it to one embedding. */
final class VoiceSample {
    /** Seconds of clear speech: what to ask for, and the least that is accepted. */
    static final int WANTED = 30, ENOUGH = 15;
    /** Segments of one person are at least this similar to that person's average. */
    private static final double SAME_PERSON = 0.45;
    private static final double MIN_ABOVE_NOISE_DB = 10, MAX_OVERLAP = 1, MAX_CLIPPED = 0.001;

    /**
     * @param problems what is wrong, in words; empty if the sample is good
     * @param usable false if there is too little speech, or more than one person, to use it at all
     */
    record Verdict(List<String> problems, boolean usable) {}

    private VoiceSample() {}

    /**
     * Judges a recording of one person.
     *
     * @param segments the diariser's segments
     * @param voices the embeddings of those segments that have enough clear speech
     */
    static Verdict judge(float[] audio, List<Segments.Segment> segments, List<SpeakerGrouping.Voice> voices) {
        var problems = new ArrayList<String>();
        boolean usable = true;
        double seconds = seconds(voices);
        if (seconds < ENOUGH) {
            problems.add(String.format(Locale.ROOT, "Only %.0f seconds of clear speech; at least %d are needed.",
                seconds, ENOUGH));
            usable = false;
        }
        if (overlap(segments) > MAX_OVERLAP || !similar(voices)) {
            problems.add("More than one person seems to be speaking.");
            usable = false;
        }
        if (clipped(audio) > MAX_CLIPPED) problems.add("It is too loud: move the phone further away.");
        if (aboveNoise(audio, segments) < MIN_ABOVE_NOISE_DB) problems.add("There is a lot of background noise.");
        return new Verdict(problems, usable);
    }

    /**
     * The best segments of one speaker of a session for enrolling that person: up to ten of the
     * longest, without those that sound like someone else. Empty if they have less than
     * {@link #ENOUGH} seconds of clear speech together.
     */
    static List<SpeakerGrouping.Voice> best(List<SpeakerGrouping.Voice> speaker) {
        var voices = new ArrayList<>(speaker);
        voices.removeIf(voice -> voice.key().window() == VoiceData.EARLIER);
        if (voices.isEmpty()) return voices;
        float[] average = SpeakerGrouping.centroid(voices);
        voices.removeIf(voice -> SpeakerGrouping.cosine(
            SpeakerGrouping.normalised(voice.vector()), average) < SAME_PERSON);
        voices.sort(Comparator.comparingDouble(SpeakerGrouping.Voice::seconds).reversed());
        if (voices.size() > 10) voices.subList(10, voices.size()).clear();
        if (seconds(voices) < ENOUGH) voices.clear();
        return voices;
    }

    static double seconds(List<SpeakerGrouping.Voice> voices) {
        return voices.stream().mapToDouble(SpeakerGrouping.Voice::seconds).sum();
    }

    private static boolean similar(List<SpeakerGrouping.Voice> voices) {
        if (voices.isEmpty()) return true;
        float[] average = SpeakerGrouping.centroid(voices);
        // Embeddings of very short segments vary too much to conclude anything from.
        return voices.stream().filter(voice -> voice.seconds() >= 3).allMatch(voice ->
            SpeakerGrouping.cosine(SpeakerGrouping.normalised(voice.vector()), average) >= SAME_PERSON);
    }

    private static double overlap(List<Segments.Segment> segments) {
        double seconds = 0;
        for (var a : segments) for (var b : segments) {
            if (a.voice() < b.voice()) {
                seconds += Math.max(0, Math.min(a.end(), b.end()) - Math.max(a.start(), b.start()));
            }
        }
        return seconds;
    }

    private static double clipped(float[] audio) {
        int count = 0;
        for (float sample : audio) if (Math.abs(sample) >= 0.999f) count++;
        return count / (double) Math.max(1, audio.length);
    }

    /** How much louder speech is than the rest, in dB. Infinite if there is no rest to compare with. */
    private static double aboveNoise(float[] audio, List<Segments.Segment> segments) {
        var speech = new boolean[audio.length];
        for (var segment : segments) {
            int end = Math.min(audio.length, (int) (segment.end() * Segments.RATE));
            for (int i = (int) (segment.start() * Segments.RATE); i < end; i++) speech[i] = true;
        }
        double loud = 0, quiet = 0;
        int quietCount = 0;
        for (int i = 0; i < audio.length; i++) {
            if (speech[i]) loud += audio[i] * audio[i];
            else {
                quiet += audio[i] * audio[i];
                quietCount++;
            }
        }
        if (quietCount < Segments.RATE / 2 || quiet == 0) return Double.POSITIVE_INFINITY;
        return 10 * Math.log10(loud / Math.max(1, audio.length - quietCount) / (quiet / quietCount));
    }
}
