package au.com.tablescribe.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Suggests which speakers of a session are the same person, for the user to confirm.
 *
 * A speaker is one voice; a person can have several, such as a player's own and a character's.
 * So the number of people limits neither the speakers nor the groups:
 *
 * <ol>
 * <li>Speakers with the same name are together. Speakers with different names, whom the user kept
 *     apart, or who often talk at the same time never are.
 * <li>The most similar groups are joined while they sound alike, but not below the number of
 *     people.
 * <li>Those who were only heard briefly join whom they resemble most. They are marked as less sure.
 * </ol>
 *
 * More groups than people can remain. They are not forced together: a character's voice was hardly
 * ever most similar to the player's own when this was tried (docs/EVALUATION.md), so only the user
 * can tell whose it is. The constants were tuned on the simulated conversations described there.
 */
final class People {
    /** Average similarity from which two speakers sound alike, and from which a brief one is joined at all. */
    private static final double ALIKE = 0.40, RESEMBLES = 0.25;
    /** Share of all words that makes someone count as a person rather than as heard briefly. */
    private static final double SUBSTANTIAL = 0.02;
    /** Two voices that are heard together for so many seconds belong to two people. */
    private static final double TOGETHER = 3;

    /** The sound of a voice, and the seconds of speech it is based on. */
    record Sound(float[] vector, double seconds) {}

    /**
     * @param name given by the user or an enrolled voice, or null
     * @param sounds one for each voice; none if there is no voice data
     */
    record Speaker(int number, String name, int words, List<Sound> sounds) {}

    /** {@code sure} is false if the speaker does not clearly sound like the others. */
    record Member(int speaker, boolean sure) {}

    private People() {}

    /**
     * Suggests groups for a session's transcript.
     *
     * @param voices all the voice data the session has
     * @param people the number of people, or 0 if unknown
     */
    static List<List<Member>> suggest(Transcript transcript, List<SpeakerGrouping.Voice> voices, int people) {
        var speakers = new ArrayList<Speaker>();
        var bySpeaker = new HashMap<Integer, List<SpeakerGrouping.Voice>>();
        transcript.wordCounts().forEach((number, words) -> {
            if (number == 0) return;
            var own = transcript.voicesOf(number, voices);
            bySpeaker.put(number, own);
            speakers.add(new Speaker(number, transcript.personName(number), words, sounds(transcript, own)));
        });
        Set<Set<Integer>> apart = new HashSet<>(transcript.corrections.apart());
        for (int a : bySpeaker.keySet()) for (int b : bySpeaker.keySet()) {
            if (a < b && together(bySpeaker.get(a), bySpeaker.get(b)) > TOGETHER) apart.add(Set.of(a, b));
        }
        return suggest(speakers, people, apart);
    }

    /** How many of the groups say enough to count as somebody who was there. */
    static long count(List<List<Member>> groups, Map<Integer, Integer> wordCounts) {
        double enough = SUBSTANTIAL * wordCounts.values().stream().mapToInt(Integer::intValue).sum();
        return groups.stream().filter(group -> group.stream()
            .mapToInt(member -> wordCounts.getOrDefault(member.speaker(), 0)).sum() >= enough).count();
    }

    /** One sound for each recognised speaker in these voices: more than one after merging. */
    private static List<Sound> sounds(Transcript transcript, List<SpeakerGrouping.Voice> voices) {
        var sounds = new ArrayList<Sound>();
        for (var voice : transcript.byRecognisedSpeaker(voices)) {
            sounds.add(new Sound(SpeakerGrouping.centroid(voice), VoiceSample.seconds(voice)));
        }
        return sounds;
    }

    private static double together(List<SpeakerGrouping.Voice> a, List<SpeakerGrouping.Voice> b) {
        double seconds = 0;
        for (var x : a) for (var y : b) {
            if (x.key().window() != y.key().window()) continue;
            seconds += Math.max(0, Math.min(x.end(), y.end()) - Math.max(x.start(), y.start()));
        }
        return seconds;
    }

    /**
     * Suggests groups, starting with the one that says most. Each group starts with its speaker
     * who says most.
     *
     * @param people the number of people, or 0 if unknown
     * @param apart pairs of speakers who are not the same person
     */
    static List<List<Member>> suggest(List<Speaker> speakers, int people, Set<Set<Integer>> apart) {
        var drafts = new ArrayList<Draft>();
        for (Speaker speaker : speakers) drafts.add(new Draft(speaker));
        double enough = SUBSTANTIAL * speakers.stream().mapToInt(Speaker::words).sum();
        var pairs = new Pairs(drafts, apart);

        pairs.joinSameNames();
        while (true) {
            boolean few = people > 0 && substantial(drafts, enough) <= people;
            Pair next = pairs.mostSimilar((a, b) -> !(few && a.words >= enough && b.words >= enough));
            if (next == null || next.similarity() < ALIKE) break;
            pairs.join(next, true);
        }
        while (true) {
            Pair next = pairs.mostSimilar((a, b) -> a.words >= enough != b.words >= enough);
            if (next == null || next.similarity() < RESEMBLES) break;
            pairs.join(next, false);
        }

        drafts.sort(Comparator.comparingInt((Draft draft) -> draft.words).reversed());
        var groups = new ArrayList<List<Member>>();
        for (Draft draft : drafts) groups.add(draft.members);
        return groups;
    }

    private static long substantial(List<Draft> drafts, double enough) {
        return drafts.stream().filter(draft -> draft.words >= enough).count();
    }

    static boolean alike(Sound a, Sound b) {
        return similarity(a, b) >= ALIKE;
    }

    /**
     * How similar single segments of the two would be on average. An average over much speech has
     * less chance in it, so that two such averages are more similar than two short stretches of
     * the same people. This makes them comparable.
     */
    private static double similarity(Sound a, Sound b) {
        return SpeakerGrouping.cosine(a.vector(), b.vector()) * steadiness(a) * steadiness(b);
    }

    private static double steadiness(Sound sound) {
        final double onePerson = 0.55; // Average similarity of two segments of the same person.
        final double segment = 5; // Seconds.
        return Math.sqrt(onePerson + (1 - onePerson) / Math.max(1, sound.seconds() / segment));
    }

    /** A group while it is being put together. */
    private static final class Draft {
        final List<Member> members = new ArrayList<>();
        final List<Sound> sounds;
        String name;
        int words;

        Draft(Speaker speaker) {
            members.add(new Member(speaker.number(), true));
            sounds = new ArrayList<>(speaker.sounds());
            name = speaker.name();
            words = speaker.words();
        }

        /** Two sounds that are alike become one. Otherwise the group keeps both: it has two voices. */
        void add(Draft other, boolean sure) {
            for (Member member : other.members) members.add(new Member(member.speaker(), member.sure() && sure));
            if (name == null) name = other.name;
            words += other.words;
            var added = new ArrayList<>(other.sounds);
            if (sure && !sounds.isEmpty() && !added.isEmpty()) {
                int mine = 0, theirs = 0;
                for (int i = 0; i < sounds.size(); i++) for (int k = 0; k < added.size(); k++) {
                    if (similarity(sounds.get(i), added.get(k)) > similarity(sounds.get(mine), added.get(theirs))) {
                        mine = i;
                        theirs = k;
                    }
                }
                sounds.set(mine, average(sounds.get(mine), added.remove(theirs)));
            }
            sounds.addAll(added);
        }

        private static Sound average(Sound a, Sound b) {
            var sum = new float[a.vector().length];
            for (int i = 0; i < sum.length; i++) {
                sum[i] = (float) (a.vector()[i] * a.seconds() + b.vector()[i] * b.seconds());
            }
            return new Sound(SpeakerGrouping.normalised(sum), a.seconds() + b.seconds());
        }
    }

    private record Pair(Draft a, Draft b, double similarity) {}

    private interface Filter {
        boolean allows(Draft a, Draft b);
    }

    /** The similarities between all drafts, kept because comparing voices is slow. */
    private static final class Pairs {
        private final List<Draft> drafts;
        private final Set<Set<Integer>> apart;
        private final Map<Set<Draft>, Double> similarities = new HashMap<>();

        Pairs(List<Draft> drafts, Set<Set<Integer>> apart) {
            this.drafts = drafts;
            this.apart = apart;
        }

        void joinSameNames() {
            for (int i = 0; i < drafts.size(); i++) {
                for (int k = drafts.size() - 1; k > i; k--) {
                    Draft a = drafts.get(i), b = drafts.get(k);
                    if (a.name == null || !a.name.equalsIgnoreCase(b.name) || !mayJoin(a, b)) continue;
                    a.add(b, true);
                    drafts.remove(k);
                }
            }
        }

        /** Null if no pair may be joined. */
        Pair mostSimilar(Filter filter) {
            Pair best = null;
            for (int i = 0; i < drafts.size(); i++) for (int k = 0; k < i; k++) {
                Draft a = drafts.get(i), b = drafts.get(k);
                if (!filter.allows(a, b)) continue;
                double similarity = similarities.computeIfAbsent(Set.of(a, b), pair -> similarity(a, b));
                if (similarity > (best == null ? Double.NEGATIVE_INFINITY : best.similarity())) {
                    best = new Pair(a, b, similarity);
                }
            }
            return best;
        }

        void join(Pair pair, boolean sure) {
            Draft into = pair.a().words >= pair.b().words ? pair.a() : pair.b();
            Draft other = into == pair.a() ? pair.b() : pair.a();
            into.add(other, sure);
            drafts.remove(other);
            similarities.keySet().removeIf(drafts -> drafts.contains(into) || drafts.contains(other));
        }

        /** Of their most similar voices. Negative infinity if they are not the same person. */
        private double similarity(Draft a, Draft b) {
            double best = Double.NEGATIVE_INFINITY;
            if (!mayJoin(a, b)) return best;
            for (Sound x : a.sounds) for (Sound y : b.sounds) best = Math.max(best, People.similarity(x, y));
            return best;
        }

        private boolean mayJoin(Draft a, Draft b) {
            if (a.name != null && b.name != null && !a.name.equalsIgnoreCase(b.name)) return false;
            for (Member x : a.members) for (Member y : b.members) {
                if (apart.contains(Set.of(x.speaker(), y.speaker()))) return false;
            }
            return true;
        }
    }
}
