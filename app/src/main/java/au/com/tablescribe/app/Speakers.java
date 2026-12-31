package au.com.tablescribe.app;

import au.com.tablescribe.app.SpeakerGrouping.Key;
import au.com.tablescribe.app.SpeakerGrouping.Label;
import au.com.tablescribe.app.SpeakerGrouping.Voice;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Which speaker each segment of a session belongs to, kept in speakers.json. The file holds no
 * voice data, so a transcript stays the same after its voice data is deleted.
 */
final class Speakers {
    /** An enrolled person whose voice resembles a speaker. */
    record Match(String name, double similarity) {}

    /** Labels less similar than this are shown as uncertain. */
    private static final double CERTAIN = 0.5;

    private final Map<Key, Label> labels = new HashMap<>();
    private final Map<Integer, Match> matches = new HashMap<>();

    private Speakers() {}

    /** The session's speakers so far; none if its segments have not been grouped yet. */
    static Speakers read(File session) throws IOException, JSONException {
        var speakers = new Speakers();
        JSONObject json = JsonFile.readOrEmpty(file(session));
        JSONObject segments = json.optJSONObject("segments");
        for (Iterator<String> keys = keys(segments); keys.hasNext();) {
            String key = keys.next();
            int colon = key.indexOf(':');
            JSONArray label = segments.getJSONArray(key);
            speakers.labels.put(
                new Key(Integer.parseInt(key.substring(0, colon)), Integer.parseInt(key.substring(colon + 1))),
                new Label(label.getInt(0), label.getDouble(1)));
        }
        JSONObject matches = json.optJSONObject("matches");
        for (Iterator<String> keys = keys(matches); keys.hasNext();) {
            String speaker = keys.next();
            JSONObject match = matches.getJSONObject(speaker);
            speakers.matches.put(Integer.parseInt(speaker),
                new Match(match.getString("name"), match.getDouble("similarity")));
        }
        return speakers;
    }

    private static Iterator<String> keys(JSONObject json) {
        return json == null ? new JSONObject().keys() : json.keys();
    }

    void write(File session) throws IOException, JSONException {
        var segments = new JSONObject();
        for (var label : labels.entrySet()) {
            Key key = label.getKey();
            // Two decimals: enough to show uncertainty, too little to say anything about a voice.
            segments.put(key.window() + ":" + key.segment(), new JSONArray()
                .put(label.getValue().speaker())
                .put(Math.round(label.getValue().similarity() * 100) / 100.0));
        }
        var named = new JSONObject();
        for (var match : matches.entrySet()) {
            named.put(match.getKey().toString(), new JSONObject().put("name", match.getValue().name())
                .put("similarity", Math.round(match.getValue().similarity() * 100) / 100.0));
        }
        JsonFile.write(file(session), new JSONObject().put("segments", segments).put("matches", named));
    }

    /** The speaker of a segment, or 0 if unassigned. */
    int speaker(Key key) {
        Label label = labels.get(key);
        if (label != null) return label.speaker();
        // In version 0.1.0 words had a speaker number instead of a segment.
        return key.window() == VoiceData.EARLIER ? key.segment() : 0;
    }

    boolean uncertain(Key key) {
        Label label = labels.get(key);
        return label != null && label.speaker() > 0 && label.similarity() < CERTAIN;
    }

    /** The enrolled person this speaker sounds like, or null. */
    Match match(int speaker) {
        return matches.get(speaker);
    }

    void setMatches(Map<Integer, Match> found) {
        matches.clear();
        matches.putAll(found);
    }

    /**
     * Groups the voices again and returns the voice of each speaker. Segments whose voice data is
     * gone keep the speaker they had.
     *
     * @param earlier numbers that otherwise unassigned segments had in version 0.1.0
     * @param meaningful numbers with a name or correction
     */
    Map<Integer, float[]> regroup(List<Voice> voices, Map<Key, Integer> earlier, Collection<Integer> meaningful) {
        var previous = new HashMap<Key, Integer>();
        labels.forEach((key, label) -> previous.put(key, label.speaker()));
        for (Voice voice : voices) {
            int before = speaker(voice.key());
            previous.put(voice.key(), before > 0 ? before : earlier.getOrDefault(voice.key(), 0));
        }
        var result = SpeakerGrouping.group(voices, previous, meaningful);
        result.labels().forEach((key, label) -> {
            // Version 0.1.0 may have recognised somebody whose voice is too little like the others.
            boolean lost = label.speaker() == 0 && key.window() == VoiceData.EARLIER;
            labels.put(key, lost ? new Label(previous.get(key), label.similarity()) : label);
        });
        return result.speakers();
    }

    private static File file(File session) {
        return new File(session, "speakers.json");
    }
}
