package au.com.tablescribe.app;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the user changed in a transcript, kept in corrections.json apart from what was recognised.
 * So a correction can always be undone, and grouping the speakers again never discards one.
 */
final class Corrections {
    /** Position of a word: its transcription window and its place in that window. */
    record Position(int window, int word) {
        @Override public String toString() {
            return window + ":" + word;
        }
    }

    private final JSONObject words, merged;
    /** Keys such as "3 7", for speakers whom the user does not take for one person. */
    private final JSONObject apart;

    Corrections() {
        this(new JSONObject());
    }

    private Corrections(JSONObject json) {
        words = json.optJSONObject("words") == null ? new JSONObject() : json.optJSONObject("words");
        merged = json.optJSONObject("merged") == null ? new JSONObject() : json.optJSONObject("merged");
        apart = json.optJSONObject("apart") == null ? new JSONObject() : json.optJSONObject("apart");
    }

    static Corrections read(File session) throws IOException, JSONException {
        return new Corrections(JsonFile.readOrEmpty(file(session)));
    }

    void write(File session) throws IOException, JSONException {
        JsonFile.write(file(session), new JSONObject().put("words", words).put("merged", merged)
            .put("apart", apart));
    }

    private static File file(File session) {
        return new File(session, "corrections.json");
    }

    String text(Position position, String recognised) {
        JSONObject word = words.optJSONObject(position.toString());
        return word == null ? recognised : word.optString("text", recognised);
    }

    /** The speaker after reassignment and merging. */
    int speaker(Position position, int recognised) {
        JSONObject word = words.optJSONObject(position.toString());
        return mergedInto(word == null ? recognised : word.optInt("speaker", recognised));
    }

    boolean corrected(Position position) {
        return words.has(position.toString());
    }

    void setSpeaker(List<Position> positions, int speaker) throws JSONException {
        for (Position position : positions) word(position).put("speaker", mergedInto(speaker));
    }

    /**
     * Replaces a passage, given its positions with their current words. Words that stay the same
     * at the start and end keep their own times. If the changed part has another number of words
     * than before, its text is kept with the first changed word (or, for added words, with the
     * word before them), because the times of the new words are unknown.
     */
    void setText(List<Position> positions, List<String> current, String text) throws JSONException {
        String trimmed = text.trim();
        var changed = new ArrayList<>(trimmed.isEmpty() ? List.of() : List.of(trimmed.split("\\s+")));
        int from = 0, to = current.size(), end = changed.size();
        while (from < to && from < end && current.get(from).equals(changed.get(from))) from++;
        while (to > from && end > from && current.get(to - 1).equals(changed.get(end - 1))) {
            to--;
            end--;
        }
        if (from == to && from == end) return;
        if (from == to) { // Only added words: take a neighbour along.
            if (from > 0) from--;
            else {
                to++;
                end++;
            }
        }
        boolean sameCount = to - from == end - from;
        for (int i = from; i < to; i++) {
            String replacement = sameCount ? changed.get(i)
                : i == from ? String.join(" ", changed.subList(from, end)) : "";
            word(positions.get(i)).put("text", replacement);
        }
    }

    /** Restores what was recognised. Merged speakers stay merged. */
    void undo(List<Position> positions) {
        for (Position position : positions) words.remove(position.toString());
    }

    /** Shows one speaker's words as another's. */
    void merge(int speaker, int into) throws JSONException {
        int target = mergedInto(into);
        if (speaker == target) return;
        for (int other : mergedSpeakers()) {
            if (merged.getInt("" + other) == speaker) merged.put("" + other, target);
        }
        merged.put("" + speaker, target);
    }

    /** Undoes every merge into this speaker. */
    void unmerge(int speaker) throws JSONException {
        for (int other : mergedSpeakers()) {
            if (merged.getInt("" + other) == speaker) merged.remove("" + other);
        }
    }

    /** Notes that two speakers are not the same person. Merging them later overrules this. */
    void keepApart(int speaker, int other) throws JSONException {
        apart.put(Math.min(speaker, other) + " " + Math.max(speaker, other), true);
    }

    /** Pairs of speakers who are not the same person, as numbered after merging. */
    Set<Set<Integer>> apart() {
        var pairs = new HashSet<Set<Integer>>();
        for (Iterator<String> keys = apart.keys(); keys.hasNext();) {
            String[] pair = keys.next().split(" ");
            int a = mergedInto(Integer.parseInt(pair[0])), b = mergedInto(Integer.parseInt(pair[1]));
            if (a != b) pairs.add(Set.of(a, b));
        }
        return pairs;
    }

    boolean hasMerged(int speaker) {
        return mergedSpeakers().stream().anyMatch(other -> merged.optInt("" + other) == speaker);
    }

    private int mergedInto(int speaker) {
        return merged.optInt("" + speaker, speaker);
    }

    private Set<Integer> mergedSpeakers() {
        var speakers = new TreeSet<Integer>();
        for (Iterator<String> keys = merged.keys(); keys.hasNext();) speakers.add(Integer.parseInt(keys.next()));
        return speakers;
    }

    /** Every speaker number that a correction refers to. */
    Set<Integer> speakers() {
        Set<Integer> speakers = mergedSpeakers();
        for (int speaker : mergedSpeakers()) speakers.add(merged.optInt("" + speaker));
        for (Iterator<String> keys = words.keys(); keys.hasNext();) {
            JSONObject word = words.optJSONObject(keys.next());
            if (word.has("speaker")) speakers.add(word.optInt("speaker"));
        }
        return speakers;
    }

    private JSONObject word(Position position) throws JSONException {
        String key = position.toString();
        if (!words.has(key)) words.put(key, new JSONObject());
        return words.getJSONObject(key);
    }
}
