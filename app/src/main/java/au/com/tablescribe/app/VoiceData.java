package au.com.tablescribe.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The voice embeddings of one session, which exist only to tell its speakers apart. They are
 * biometric data: each transcription window has one file in the session's app-private folder,
 * sealed by {@link VoiceCipher}, and nothing here is ever logged, exported or published.
 *
 * Version 0.1.0 instead kept one average embedding per speaker, unencrypted, in every transcript
 * checkpoint. {@link #migrate} seals the latest of those as voices of window {@link #EARLIER} and
 * removes the rest.
 */
final class VoiceData {
    /** Window number of voices migrated from version 0.1.0; their segment number is the speaker. */
    static final int EARLIER = -1;
    private static final int FORMAT = 1;
    private static final String PREFIX = "voices-", SUFFIX = ".sealed";

    private final File session;
    private final VoiceCipher cipher;

    VoiceData(File session, VoiceCipher cipher) {
        this.session = session;
        this.cipher = cipher;
    }

    /** Replaces the voices of one window. */
    void write(int window, List<SpeakerGrouping.Voice> voices) throws IOException, GeneralSecurityException {
        File file = file(window);
        JsonFile.writeBytes(file, cipher.seal(encode(voices), label(file)));
    }

    /**
     * All voices that can be read, in window order. A window that is damaged or was sealed with a
     * key that no longer exists is left out: its speakers cannot be told apart again, but its
     * words are unaffected.
     */
    List<SpeakerGrouping.Voice> read() throws IOException {
        var voices = new ArrayList<SpeakerGrouping.Voice>();
        for (File file : files(session)) {
            String name = file.getName();
            int window = name.equals(file(EARLIER).getName()) ? EARLIER
                : Integer.parseInt(name.substring(PREFIX.length(), name.length() - SUFFIX.length()));
            try {
                voices.addAll(decode(window, cipher.open(JsonFile.readBytes(file), label(file))));
            } catch (GeneralSecurityException | RuntimeException unreadable) {
                android.util.Log.w("TableScribe", "Unreadable voice data was left out");
            }
        }
        return voices;
    }

    static boolean exists(File session) {
        return !files(session).isEmpty();
    }

    static void delete(File session) throws IOException {
        for (File file : files(session)) {
            if (!file.delete()) throw new IOException("Could not delete voice data");
        }
    }

    /** For when all of the session's speakers have been identified again. */
    void deleteEarlier() throws IOException {
        File file = file(EARLIER);
        if (file.exists() && !file.delete()) throw new IOException("Could not delete voice data");
    }

    /**
     * Moves unencrypted embeddings out of a session's checkpoints. Safe to repeat after being cut
     * short: the sealed copy is made before the first checkpoint is changed.
     */
    void migrate() throws IOException, JSONException, GeneralSecurityException {
        synchronized (VoiceData.class) {
            var checkpoints = new ArrayList<File>();
            JSONArray latest = null;
            for (int i = 0; JsonFile.exists(SessionStore.chunk(session, i)); i++) {
                File file = SessionStore.chunk(session, i);
                JSONArray centroids = JsonFile.read(file).optJSONArray("centroids");
                if (centroids == null) continue;
                checkpoints.add(file);
                latest = centroids;
            }
            if (checkpoints.isEmpty()) return;
            if (!file(EARLIER).exists()) write(EARLIER, earlierVoices(latest));
            for (File file : checkpoints) {
                JSONObject checkpoint = JsonFile.read(file);
                checkpoint.remove("centroids");
                JsonFile.write(file, checkpoint);
            }
        }
    }

    private static List<SpeakerGrouping.Voice> earlierVoices(JSONArray centroids) throws JSONException {
        var voices = new ArrayList<SpeakerGrouping.Voice>();
        for (int i = 0; i < centroids.length(); i++) {
            JSONObject centroid = centroids.getJSONObject(i);
            JSONArray values = centroid.getJSONArray("vector");
            var vector = new float[values.length()];
            for (int k = 0; k < vector.length; k++) vector[k] = (float) values.getDouble(k);
            // Each count stands for one window's sample, which was between 1.5 and 12 seconds long.
            double seconds = 5.0 * centroid.getInt("count");
            var key = new SpeakerGrouping.Key(EARLIER, centroid.getInt("id"));
            // The times are unknown. Placing them apart leaves every pair free to be one speaker.
            voices.add(new SpeakerGrouping.Voice(key, i, i, seconds, vector));
        }
        return voices;
    }

    private File file(int window) {
        String name = window == EARLIER ? "earlier" : String.format(Locale.ROOT, "%05d", window);
        return new File(session, PREFIX + name + SUFFIX);
    }

    private String label(File file) {
        return session.getName() + "/" + file.getName();
    }

    private static List<File> files(File session) {
        File[] files = session.listFiles((dir, name) -> name.startsWith(PREFIX) && name.endsWith(SUFFIX));
        var sorted = new ArrayList<File>();
        if (files != null) sorted.addAll(List.of(files));
        sorted.sort(null);
        return sorted;
    }

    private static byte[] encode(List<SpeakerGrouping.Voice> voices) {
        int size = 8;
        for (var voice : voices) size += 32 + 4 * voice.vector().length;
        ByteBuffer out = ByteBuffer.allocate(size).putInt(FORMAT).putInt(voices.size());
        for (var voice : voices) {
            out.putInt(voice.key().segment()).putDouble(voice.start()).putDouble(voice.end())
                .putDouble(voice.seconds()).putInt(voice.vector().length);
            for (float x : voice.vector()) out.putFloat(x);
        }
        return out.array();
    }

    private static List<SpeakerGrouping.Voice> decode(int window, byte[] bytes) {
        ByteBuffer in = ByteBuffer.wrap(bytes);
        if (in.getInt() != FORMAT) throw new IllegalArgumentException("Unknown voice data format");
        var voices = new ArrayList<SpeakerGrouping.Voice>();
        for (int left = in.getInt(); left > 0; left--) {
            var key = new SpeakerGrouping.Key(window, in.getInt());
            double start = in.getDouble(), end = in.getDouble(), seconds = in.getDouble();
            var vector = new float[in.getInt()];
            for (int i = 0; i < vector.length; i++) vector[i] = in.getFloat();
            voices.add(new SpeakerGrouping.Voice(key, start, end, seconds, vector));
        }
        return voices;
    }
}
