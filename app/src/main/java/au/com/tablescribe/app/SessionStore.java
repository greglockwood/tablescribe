package au.com.tablescribe.app;

import android.content.Context;
import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * App-private storage: sessions, recordings and models.
 *
 * A session's session.json ("job") says what to transcribe and how far that got. Its audio is
 * either a file outside the app ("uri") or a recording made in the app ("recording").
 * Several sessions can share one, so that a recording can be transcribed again with another
 * vocabulary without touching the earlier transcript.
 */
final class SessionStore {
    static final String[] MODELS = {"asr.tzf", "vad.onnx", "segmentation.onnx", "embedding.onnx"};
    static final String EMBEDDING_MODEL = MODELS[3];

    final File root, models;
    private final File recordings;

    SessionStore(Context context) {
        root = folder(context, "sessions");
        models = folder(context, "models");
        recordings = folder(context, "recordings");
    }

    private static File folder(Context context, String name) {
        var folder = new File(context.getFilesDir(), name);
        folder.mkdirs();
        return folder;
    }

    File dir(String id) {
        return new File(root, checked(id));
    }

    File recordingDir(String id) {
        return new File(recordings, checked(id));
    }

    private static String checked(String id) {
        if (!id.matches("[0-9a-f-]{36}")) throw new IllegalArgumentException("Invalid id");
        return id;
    }

    /** A session that will transcribe an audio file the user picked. */
    JSONObject create(Uri audio, String name, String vocabulary, int people) throws IOException, JSONException {
        return create(new JSONObject().put("uri", audio.toString()), name, vocabulary, people);
    }

    /** A session with a new, empty recording. */
    JSONObject createWithRecording(String name, String vocabulary, int people) throws IOException, JSONException {
        String id = UUID.randomUUID().toString();
        Recording.create(recordingDir(id)).close();
        return create(new JSONObject().put("recording", id), name, vocabulary, people);
    }

    /** A session that transcribes another session's audio again. */
    JSONObject createAgain(JSONObject job, String name, String vocabulary) throws IOException, JSONException {
        var source = new JSONObject();
        for (String key : new String[] {"uri", "recording"}) source.putOpt(key, job.opt(key));
        return create(source, name, vocabulary, people(job));
    }

    private JSONObject create(JSONObject source, String name, String vocabulary, int people)
            throws IOException, JSONException {
        String id = UUID.randomUUID().toString();
        if (!dir(id).mkdir()) throw new IOException("Cannot create session");
        JSONObject job = source.put("id", id).put("name", name).put("vocabulary", vocabulary)
            .put("vocabularyVersion", Vocabulary.version(vocabulary)).put("people", people)
            .put("state", "Ready").put("progress", 0).put("created", System.currentTimeMillis());
        save(job);
        return job;
    }

    /** How many people were there, or 0 if unknown. */
    static int people(JSONObject job) {
        // Version 0.1.0 had a maximum number of speakers instead.
        return job.optInt("people", job.optInt("maxSpeakers"));
    }

    JSONObject get(String id) throws IOException, JSONException {
        return JsonFile.read(new File(dir(id), "session.json"));
    }

    void save(JSONObject job) throws IOException, JSONException {
        JsonFile.write(new File(dir(job.getString("id")), "session.json"), job);
    }

    /** Newest first. */
    List<JSONObject> list() {
        var out = new ArrayList<JSONObject>();
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs != null) for (File dir : dirs) {
            try {
                out.add(get(dir.getName()));
            } catch (IOException | JSONException | RuntimeException unreadable) {
                android.util.Log.w("TableScribe", "Skipped an unreadable session");
            }
        }
        out.sort(Comparator.comparingLong((JSONObject job) -> job.optLong("created")).reversed());
        return out;
    }

    /** Deletes a session, and its recording if no other session uses it. */
    void delete(String id) throws IOException, JSONException {
        String recording = get(id).optString("recording");
        deleteTree(dir(id));
        boolean shared = list().stream().anyMatch(job -> recording.equals(job.optString("recording")));
        if (!recording.isEmpty() && !shared) deleteTree(recordingDir(recording));
    }

    private static void deleteTree(File file) throws IOException {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        if (!file.delete()) throw new IOException("Could not remove " + file.getName());
    }

    /** The recording made in the app that this session uses, or null if it uses an audio file. */
    Recording recording(JSONObject job) throws IOException, JSONException {
        if (!job.has("recording")) return null;
        RecorderService recorder = RecorderService.active;
        if (recorder != null && recorder.recordingId().equals(job.getString("recording"))) {
            return recorder.recording();
        }
        return Recording.open(recordingDir(job.getString("recording")));
    }

    List<Bookmark> bookmarks(JSONObject job) throws IOException, JSONException {
        Recording recording = recording(job);
        return recording == null ? List.of() : recording.bookmarks();
    }

    static File chunk(File dir, int i) {
        return new File(dir, String.format(Locale.ROOT, "chunk-%05d.json", i));
    }

    boolean ready() {
        for (String model : MODELS) if (new File(models, model).length() == 0) return false;
        return true;
    }

    /** Identifies the exact model files, so that a session is not continued with others. */
    String fingerprints() throws IOException, GeneralSecurityException {
        var result = new StringBuilder();
        for (String model : MODELS) {
            result.append(model).append(':').append(sha256(new File(models, model))).append(';');
        }
        return result.toString();
    }

    /** The embedding model's hash from {@link #fingerprints}. */
    static String embeddingModel(String fingerprints) {
        String prefix = EMBEDDING_MODEL + ":";
        for (String model : fingerprints.split(";")) {
            if (model.startsWith(prefix)) return model.substring(prefix.length());
        }
        throw new IllegalArgumentException("No embedding model");
    }

    static String sha256(File file) throws IOException, GeneralSecurityException {
        var digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return Vocabulary.hex(digest.digest());
    }
}
