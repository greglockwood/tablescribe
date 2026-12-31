package au.com.tablescribe.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Decides which voice segments of a whole session belong to the same speaker.
 *
 * <ol>
 * <li>Segments heard long enough to be reliable are clustered: the two most similar clusters
 *     (average cosine similarity, weighted by duration) are merged until none reach
 *     {@link #MERGE}. Segments of one window that overlap are different people, so their clusters
 *     are never merged.
 * <li>Each cluster is a speaker, except clusters with next to no speech. How many people there
 *     are is not considered, because one person can have several voices; see {@link People}.
 * <li>Every segment, long or short, goes to the most similar speaker. It is left unassigned
 *     (speaker 0) if the similarity is under {@link #ASSIGN}, or if another speaker is within
 *     {@link #MARGIN}: no label is better than a wrong one.
 * </ol>
 *
 * Speakers keep the number that most of their speech had before; new ones get unused numbers in
 * order of appearance. So names given to speakers survive when more of a session is transcribed.
 *
 * The constants were tuned on simulated conversations; see docs/EVALUATION.md.
 */
final class SpeakerGrouping {
    static final double MERGE = 0.45, ASSIGN = 0.40, MARGIN = 0.05;
    private static final double RELIABLE_SECONDS = 3, MIN_SPEAKER_SECONDS = 6;
    /** Bounds memory: similarities between this many segments take 36 MB. */
    private static final int MAX_CLUSTERED = 3000;

    /** Identifies a segment: the diariser's segment number within a transcription window. */
    record Key(int window, int segment) {}

    /** A segment's voice embedding. {@code seconds} is the amount of clear speech it is based on. */
    record Voice(Key key, double start, double end, double seconds, float[] vector) {}

    /** {@code similarity} is that of the segment to its (nearest) speaker, from -1 to 1. */
    record Label(int speaker, double similarity) {}

    record Result(Map<Key, Label> labels, Map<Integer, float[]> speakers) {}

    private SpeakerGrouping() {}

    /**
     * @param previous speaker numbers from an earlier grouping, or empty
     * @param meaningful numbers with a name or correction: these are kept first, and new speakers
     *     never get one
     */
    static Result group(List<Voice> voices, Map<Key, Integer> previous, Collection<Integer> meaningful) {
        List<float[]> centroids = new ArrayList<>();
        for (List<Voice> cluster : substantial(cluster(reliable(voices), MERGE, 1))) centroids.add(centroid(cluster));

        int[] nearest = new int[voices.size()];
        double[] similarity = new double[voices.size()];
        for (int i = 0; i < nearest.length; i++) {
            nearest[i] = -1;
            double best = -1, second = -1;
            for (int c = 0; c < centroids.size(); c++) {
                double value = cosine(normalised(voices.get(i).vector()), centroids.get(c));
                if (value > best) {
                    second = best;
                    best = value;
                    nearest[i] = c;
                } else {
                    second = Math.max(second, value);
                }
            }
            similarity[i] = best;
            if (best < ASSIGN || best - second < MARGIN) nearest[i] = -1;
        }

        int[] numbers = numbers(voices, nearest, centroids.size(), previous, meaningful);
        var labels = new HashMap<Key, Label>();
        for (int i = 0; i < nearest.length; i++) {
            labels.put(voices.get(i).key(),
                new Label(nearest[i] < 0 ? 0 : numbers[nearest[i]], similarity[i]));
        }
        var speakers = new TreeMap<Integer, float[]>();
        for (int c = 0; c < centroids.size(); c++) speakers.put(numbers[c], centroids.get(c));
        return new Result(labels, speakers);
    }

    /**
     * Divides the segments of a speaker who is really two people, by voice. Returns the segments
     * of the one who speaks less; empty if there are not two voices to tell apart.
     */
    static Set<Key> split(List<Voice> voices) {
        var two = substantial(cluster(reliable(voices), -1, 2));
        var second = new HashSet<Key>();
        if (two.size() < 2) return second;
        two.sort(Comparator.comparingDouble((List<Voice> cluster) -> seconds(cluster)).reversed());
        float[] a = centroid(two.get(0)), b = centroid(two.get(1));
        for (Voice voice : voices) {
            float[] vector = normalised(voice.vector());
            if (cosine(vector, b) > cosine(vector, a)) second.add(voice.key());
        }
        return second;
    }

    private static List<Voice> reliable(List<Voice> voices) {
        double longest = voices.stream().mapToDouble(Voice::seconds).max().orElse(0);
        // A very short recording may have no long segment; use what there is.
        double enough = Math.min(RELIABLE_SECONDS, longest / 2);
        return voices.stream().filter(v -> v.seconds() >= enough)
            .sorted(Comparator.comparingDouble(Voice::seconds).reversed())
            .limit(MAX_CLUSTERED).collect(Collectors.toList());
    }

    /** Merges clusters while two are at least this similar and there are more than {@code fewest}. */
    private static List<List<Voice>> cluster(List<Voice> voices, double similar, int fewest) {
        int n = voices.size();
        var clusters = new ArrayList<List<Voice>>();
        var vectors = new float[n][];
        var weight = new double[n];
        for (int i = 0; i < n; i++) {
            clusters.add(new ArrayList<>(List.of(voices.get(i))));
            vectors[i] = normalised(voices.get(i).vector());
            weight[i] = voices.get(i).seconds();
        }
        // Negative infinity marks clusters that must stay apart, and survives averaging.
        var similarity = new float[n][n];
        for (int a = 0; a < n; a++) {
            similarity[a][a] = Float.NEGATIVE_INFINITY;
            for (int b = 0; b < a; b++) {
                similarity[a][b] = similarity[b][a] = overlap(voices.get(a), voices.get(b))
                    ? Float.NEGATIVE_INFINITY : (float) cosine(vectors[a], vectors[b]);
            }
        }
        var partner = new int[n];
        for (int a = 0; a < n; a++) partner[a] = mostSimilar(similarity[a], clusters);

        for (int left = n; left > fewest; left--) {
            int a = 0;
            for (int c = 1; c < n; c++) {
                if (clusters.get(a) == null || clusters.get(c) != null
                        && similarity[c][partner[c]] > similarity[a][partner[a]]) a = c;
            }
            int b = partner[a];
            if (clusters.get(a) == null || similarity[a][b] < similar) break;
            clusters.get(a).addAll(clusters.get(b));
            clusters.set(b, null);
            for (int c = 0; c < n; c++) {
                if (c == a || clusters.get(c) == null) continue;
                similarity[a][c] = similarity[c][a] = (float) (
                    (weight[a] * similarity[a][c] + weight[b] * similarity[b][c]) / (weight[a] + weight[b]));
            }
            weight[a] += weight[b];
            for (int c = 0; c < n; c++) {
                if (clusters.get(c) == null) continue;
                if (c == a || partner[c] == a || partner[c] == b) {
                    partner[c] = mostSimilar(similarity[c], clusters);
                } else if (similarity[c][a] > similarity[c][partner[c]]) {
                    partner[c] = a;
                }
            }
        }
        clusters.removeIf(c -> c == null);
        return clusters;
    }

    private static int mostSimilar(float[] row, List<List<Voice>> clusters) {
        int best = 0;
        float value = Float.NEGATIVE_INFINITY;
        for (int c = 0; c < row.length; c++) {
            if (clusters.get(c) != null && row[c] > value) {
                value = row[c];
                best = c;
            }
        }
        return best;
    }

    private static boolean overlap(Voice a, Voice b) {
        return a.key().window() == b.key().window()
            && Math.min(a.end(), b.end()) - Math.max(a.start(), b.start()) > 0.5;
    }

    /** Without coughs and clatter, which form tiny clusters. */
    private static List<List<Voice>> substantial(List<List<Voice>> clusters) {
        double most = clusters.stream().mapToDouble(SpeakerGrouping::seconds).max().orElse(0);
        // Short recordings have little speech from anyone.
        double enough = Math.min(MIN_SPEAKER_SECONDS, most / 4);
        return clusters.stream().filter(cluster -> seconds(cluster) >= enough).collect(Collectors.toList());
    }

    private static double seconds(List<Voice> cluster) {
        return cluster.stream().mapToDouble(Voice::seconds).sum();
    }

    /** One embedding for several segments of the same person, weighted by duration. */
    static float[] centroid(List<Voice> cluster) {
        var sum = new float[cluster.get(0).vector().length];
        for (Voice voice : cluster) {
            float[] vector = normalised(voice.vector());
            for (int i = 0; i < sum.length; i++) sum[i] += (float) (vector[i] * voice.seconds());
        }
        return normalised(sum);
    }

    /** The speaker number of each cluster. */
    private static int[] numbers(List<Voice> voices, int[] nearest, int clusters,
            Map<Key, Integer> previous, Collection<Integer> meaningful) {
        record Claim(int cluster, int number, double seconds) {}
        var spoken = new HashMap<List<Integer>, Double>();
        var firstHeard = new double[clusters];
        Arrays.fill(firstHeard, Double.MAX_VALUE);
        for (int i = 0; i < nearest.length; i++) {
            if (nearest[i] < 0) continue;
            Voice voice = voices.get(i);
            firstHeard[nearest[i]] = Math.min(firstHeard[nearest[i]], voice.start());
            int before = previous.getOrDefault(voice.key(), 0);
            if (before > 0) spoken.merge(List.of(nearest[i], before), voice.seconds(), Double::sum);
        }
        var claims = new ArrayList<Claim>();
        spoken.forEach((pair, seconds) -> claims.add(new Claim(pair.get(0), pair.get(1), seconds)));
        claims.sort(Comparator.comparingDouble(Claim::seconds).reversed());
        // A number belongs with most of what it stood for, or it is not used any more.
        var claimed = new HashSet<Integer>();
        claims.removeIf(claim -> !claimed.add(claim.number()));
        claims.sort(Comparator.comparing((Claim claim) -> !meaningful.contains(claim.number())));

        var numbers = new int[clusters];
        var used = new TreeSet<>(meaningful);
        used.addAll(previous.values());
        for (Claim claim : claims) {
            if (numbers[claim.cluster()] == 0) numbers[claim.cluster()] = claim.number();
        }
        int next = used.isEmpty() ? 1 : Math.max(0, used.last()) + 1;
        var order = new ArrayList<Integer>();
        for (int c = 0; c < clusters; c++) order.add(c);
        order.sort(Comparator.comparingDouble(c -> firstHeard[c]));
        for (int c : order) if (numbers[c] == 0) numbers[c] = next++;
        return numbers;
    }

    static double cosine(float[] a, float[] b) {
        if (a.length != b.length) throw new IllegalArgumentException("Voice embeddings of different models");
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += (double) a[i] * b[i];
        return Math.max(-1, Math.min(1, sum));
    }

    static boolean usable(float[] vector) {
        double sum = 0;
        for (float x : vector) sum += (double) x * x;
        return sum > 1e-12 && Double.isFinite(sum);
    }

    /** Scaled to length 1. */
    static float[] normalised(float[] vector) {
        if (!usable(vector)) throw new IllegalArgumentException("Invalid voice embedding");
        double sum = 0;
        for (float x : vector) sum += (double) x * x;
        double length = Math.sqrt(sum);
        var out = new float[vector.length];
        for (int i = 0; i < out.length; i++) out[i] = (float) (vector[i] / length);
        return out;
    }
}
