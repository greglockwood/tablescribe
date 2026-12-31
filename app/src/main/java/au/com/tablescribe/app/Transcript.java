package au.com.tablescribe.app;

import au.com.tablescribe.app.Corrections.Position;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A session's transcript as shown and exported: the recognised words, who spoke them, the names
 * given to speakers and the user's corrections. Times are seconds from the start of the recording.
 */
final class Transcript {
    /** A new turn starts after this many seconds of silence, or of one speaker. */
    private static final double PAUSE = 2, LONGEST_TURN = 45;

    /** {@code joined} words follow the previous one without a space. */
    record Word(Position position, SpeakerGrouping.Key segment, String text, double start, double end,
            int speaker, boolean overlap, boolean uncertain, boolean joined, boolean corrected) {}

    /** Consecutive words of one speaker. */
    record Turn(List<Word> words) {
        double start() {
            return words.get(0).start();
        }

        double end() {
            return words.get(words.size() - 1).end();
        }

        int speaker() {
            return words.get(0).speaker();
        }

        /** Whether several people spoke at once. Their voices are not separated. */
        boolean overlap() {
            return words.get(0).overlap();
        }

        boolean uncertain() {
            return words.stream().anyMatch(Word::uncertain);
        }

        boolean corrected() {
            return words.stream().anyMatch(Word::corrected);
        }

        String text() {
            var text = new StringBuilder();
            for (Word word : words) {
                if (text.length() > 0 && !word.joined()) text.append(' ');
                text.append(word.text());
            }
            return text.toString();
        }

        List<Position> positions() {
            var positions = new ArrayList<Position>();
            for (Word word : words) positions.add(word.position());
            return positions;
        }
    }

    final List<Word> words;
    final Corrections corrections;
    private final Map<Integer, String> given;
    private final Speakers speakers;
    /** For segments identified again: how many of their words each speaker number had before. */
    private final Map<SpeakerGrouping.Key, Map<Integer, Integer>> earlier = new HashMap<>();

    private Transcript(List<Word> words, Corrections corrections, Map<Integer, String> given, Speakers speakers) {
        this.words = words;
        this.corrections = corrections;
        this.given = given;
        this.speakers = speakers;
    }

    static Transcript read(File session) throws IOException, JSONException {
        Speakers speakers = Speakers.read(session);
        Corrections corrections = Corrections.read(session);
        var words = new ArrayList<Word>();
        var transcript = new Transcript(words, corrections, names(session), speakers);
        for (int window = 0; JsonFile.exists(SessionStore.chunk(session, window)); window++) {
            JSONArray recognised = JsonFile.read(SessionStore.chunk(session, window)).getJSONArray("words");
            for (int i = 0; i < recognised.length(); i++) {
                JSONObject word = recognised.getJSONObject(i);
                var position = new Position(window, i);
                String text = corrections.text(position, word.getString("text"));
                if (text.isEmpty()) continue;
                // Version 0.1.0 only stored a speaker number.
                var segment = word.has("segment")
                    ? new SpeakerGrouping.Key(window, word.getInt("segment"))
                    : new SpeakerGrouping.Key(VoiceData.EARLIER, word.optInt("speaker"));
                if (word.has("segment") && word.optInt("speaker") > 0 && segment.segment() >= 0) {
                    transcript.earlier.computeIfAbsent(segment, key -> new HashMap<>())
                        .merge(word.getInt("speaker"), 1, Integer::sum);
                }
                boolean corrected = corrections.corrected(position);
                words.add(new Word(position, segment, text, word.getDouble("start"), word.getDouble("end"),
                    corrections.speaker(position, speakers.speaker(segment)), word.optBoolean("overlap"),
                    speakers.uncertain(segment) && !corrected, word.optBoolean("join"), corrected));
            }
        }
        words.sort(Comparator.comparingDouble(Word::start));
        return transcript;
    }

    /** Names the user gave to speakers. */
    static Map<Integer, String> names(File session) throws IOException, JSONException {
        var names = new HashMap<Integer, String>();
        JSONObject json = JsonFile.readOrEmpty(namesFile(session));
        for (Iterator<String> keys = json.keys(); keys.hasNext();) {
            String key = keys.next(), name = json.getString(key).trim();
            if (!name.isEmpty()) names.put(Integer.parseInt(key), name);
        }
        return names;
    }

    static void saveNames(File session, Map<Integer, String> names) throws IOException, JSONException {
        var json = new JSONObject();
        for (var name : names.entrySet()) json.put(name.getKey().toString(), name.getValue().trim());
        JsonFile.write(namesFile(session), json);
    }

    private static File namesFile(File session) {
        return new File(session, "aliases.json");
    }

    /**
     * The name given by the user, else that of the enrolled person the voice resembles, marked
     * as a guess, else a number. Words without a speaker are "Unassigned".
     */
    String name(int speaker) {
        if (speaker == 0) return "Unassigned";
        if (given.containsKey(speaker)) return given.get(speaker);
        Speakers.Match match = speakers.match(speaker);
        return match == null ? "Speaker " + speaker : match.name() + " (voice match)";
    }

    /** The person's name from the user or from an enrolled voice, or null. */
    String personName(int speaker) {
        if (given.containsKey(speaker)) return given.get(speaker);
        Speakers.Match match = speakers.match(speaker);
        return match == null ? null : match.name();
    }

    /** All speakers with words or a name. */
    List<Integer> speakers() {
        var numbers = new TreeSet<>(wordCounts().keySet());
        numbers.addAll(given.keySet());
        numbers.remove(0);
        return new ArrayList<>(numbers);
    }

    /** A number for someone who has none yet. */
    int newSpeaker() {
        int highest = 0;
        for (int speaker : speakers()) highest = Math.max(highest, speaker);
        for (int speaker : corrections.speakers()) highest = Math.max(highest, speaker);
        return highest + 1;
    }

    /** The turn to judge a speaker's voice by: the longest without other voices. Null if there is none. */
    Turn sample(int speaker) {
        Turn best = null;
        for (Turn turn : turns()) {
            if (turn.speaker() != speaker || turn.overlap()) continue;
            if (best == null || turn.end() - turn.start() > best.end() - best.start()) best = turn;
        }
        return best;
    }

    /** Whether version 0.1.0 decided who speaks in some of the session. */
    boolean hasEarlierSpeakers() {
        return words.stream().anyMatch(word -> word.segment().window() == VoiceData.EARLIER);
    }

    /** For segments identified again after version 0.1.0: the speaker number most of their words had. */
    Map<SpeakerGrouping.Key, Integer> earlierNumbers() {
        var numbers = new HashMap<SpeakerGrouping.Key, Integer>();
        earlier.forEach((segment, counts) -> numbers.put(segment,
            Collections.max(counts.entrySet(), Map.Entry.comparingByValue()).getKey()));
        return numbers;
    }

    /** Of all the session's voices, those of segments that are this speaker's after corrections. */
    List<SpeakerGrouping.Voice> voicesOf(int speaker, List<SpeakerGrouping.Voice> all) {
        var owners = new HashMap<SpeakerGrouping.Key, Integer>();
        for (Word word : words) if (!word.overlap()) owners.put(word.segment(), word.speaker());
        var voices = new ArrayList<>(all);
        voices.removeIf(voice -> owners.getOrDefault(voice.key(), 0) != speaker);
        return voices;
    }

    /**
     * Divides voices by the speaker they were recognised as before any corrections, starting with
     * the one with most speech. A merged speaker has several, such as a player's own voice and a
     * character's.
     */
    List<List<SpeakerGrouping.Voice>> byRecognisedSpeaker(List<SpeakerGrouping.Voice> voices) {
        var divided = new TreeMap<Integer, List<SpeakerGrouping.Voice>>();
        for (var voice : voices) {
            divided.computeIfAbsent(speakers.speaker(voice.key()), number -> new ArrayList<>()).add(voice);
        }
        var sorted = new ArrayList<>(divided.values());
        sorted.sort(Comparator.comparingDouble(VoiceSample::seconds).reversed());
        return sorted;
    }

    /** Speaker numbers with their number of words, including unassigned words (0) if there are any. */
    Map<Integer, Integer> wordCounts() {
        var counts = new TreeMap<Integer, Integer>();
        for (Word word : words) counts.merge(word.speaker(), 1, Integer::sum);
        return counts;
    }

    List<Turn> turns() {
        var turns = new ArrayList<Turn>();
        List<Word> turn = new ArrayList<>();
        for (Word word : words) {
            if (!turn.isEmpty()) {
                Word first = turn.get(0), previous = turn.get(turn.size() - 1);
                if (word.speaker() != first.speaker() || word.overlap() != first.overlap()
                        || word.start() - previous.end() > PAUSE || word.start() - first.start() > LONGEST_TURN) {
                    turns.add(new Turn(turn));
                    turn = new ArrayList<>();
                }
            }
            turn.add(word);
        }
        if (!turn.isEmpty()) turns.add(new Turn(turn));
        return turns;
    }

    static String timestamp(double seconds) {
        long s = Math.max(0, (long) seconds);
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }
}
