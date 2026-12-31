package au.com.tablescribe.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import au.com.tablescribe.app.SpeakerGrouping.Key;
import au.com.tablescribe.app.SpeakerGrouping.Voice;

/** Writes a small session: in each window, Anna talks from 0 to 10 s and Ben from 20 to 30 s. */
final class TestSession {
    static final int ANNA = 0, BEN = 1;
    private static final float[][] VECTORS = {{1, 0, 0}, {0, 1, 0}};

    private TestSession() {}

    static JSONObject word(String text, double start, int segment) throws JSONException {
        return new JSONObject().put("text", text).put("start", start).put("end", start + 0.5)
            .put("segment", segment).put("overlap", false).put("join", false);
    }

    static void window(File session, int window, JSONObject... words) throws IOException, JSONException {
        JsonFile.write(SessionStore.chunk(session, window), new JSONObject().put("index", window)
            .put("start", window * 60).put("end", window * 60 + 60).put("words", new JSONArray(List.of(words))));
    }

    static List<Voice> voices(int window) {
        double start = window * 60;
        return List.of(new Voice(new Key(window, ANNA), start, start + 10, 10, VECTORS[ANNA]),
            new Voice(new Key(window, BEN), start + 20, start + 30, 10, VECTORS[BEN]));
    }

    /** Anna is speaker 1 and Ben speaker 2. */
    static Map<Integer, float[]> group(File session, List<Voice> voices) throws IOException, JSONException {
        Speakers speakers = Speakers.read(session);
        Map<Integer, float[]> heard = new HashMap<>(speakers.regroup(voices, Transcript.read(session).earlierNumbers(), List.of()));
        speakers.write(session);
        return heard;
    }

    /** "Who goes there" by Anna, "It is Strahd" by Ben. */
    static void conversation(File session) throws IOException, JSONException {
        window(session, 0, word("Who", 1, ANNA), word("goes", 1.5, ANNA), word("there", 2, ANNA),
            word("It", 21, BEN), word("is", 21.5, BEN), word("Strahd", 22, BEN));
        group(session, voices(0));
    }
}
