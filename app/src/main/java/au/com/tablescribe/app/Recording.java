package au.com.tablescribe.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * A recording made in the app, in an app-private folder of its own.
 *
 * recording.pcm is 16 kHz mono 16-bit little-endian audio without a header. It is only ever
 * appended to and nothing needs finalising, so all audio that reached the disk before a crash is
 * usable; the file's length is what decides the duration. recording.json has the rest.
 *
 * All times are seconds of recorded audio. Pauses and interruptions take no time in the
 * recording; each stretch of uninterrupted capture is a {@link Part} with the clock time it
 * started, which is how gaps can be told.
 *
 * One thread appends audio while others may add bookmarks and read the state.
 */
final class Recording implements Closeable {
    static final int RATE = 16000;
    static final int BYTES_PER_SECOND = RATE * 2;
    /** Audio later than this has been lost rather than waiting in {@link RecorderService}'s buffer. */
    static final long LOST_MS = 12_000;

    enum State { NEW, RECORDING, PAUSED, INTERRUPTED, FINISHED }

    /** {@code clock} is in milliseconds since 1970. */
    record Part(double start, long clock) {}

    /** A stretch where another app, such as a phone call, had the microphone. It is silent. */
    record Silence(double start, double end) {}

    private final File dir;
    private final JSONObject json;
    private final List<Part> parts = new ArrayList<>();
    private final List<Bookmark> bookmarks = new ArrayList<>();
    private final List<Silence> silences = new ArrayList<>();
    private volatile State state;
    private volatile long samples;
    private double silentFrom = -1;
    private FileOutputStream audio;

    private Recording(File dir, JSONObject json) throws JSONException {
        this.dir = dir;
        this.json = json;
        state = State.valueOf(json.optString("state", State.NEW.name()));
        for (JSONObject part : objects("parts")) parts.add(new Part(part.getDouble("start"), part.getLong("clock")));
        for (JSONObject mark : objects("bookmarks")) bookmarks.add(Bookmark.of(mark));
        for (JSONObject silence : objects("silences")) {
            silences.add(new Silence(silence.getDouble("start"), silence.getDouble("end")));
        }
    }

    static Recording create(File dir) throws IOException, JSONException {
        if (!dir.mkdirs()) throw new IOException("Cannot create recording");
        var recording = new Recording(dir, new JSONObject());
        recording.save();
        return recording;
    }

    /**
     * Opens a recording that nothing is capturing to. If capture never got to pause or finish it
     * properly, its state is INTERRUPTED; everything captured is there.
     */
    static Recording open(File dir) throws IOException, JSONException {
        var recording = new Recording(dir, JsonFile.read(new File(dir, "recording.json")));
        recording.samples = audio(dir).length() / 2;
        if (recording.state == State.RECORDING || recording.state == State.PAUSED) {
            recording.state = State.INTERRUPTED;
        }
        return recording;
    }

    static File audio(File dir) {
        return new File(dir, "recording.pcm");
    }

    /** Starts or continues capture at the end of what is there, as a new part. */
    synchronized void begin(long clock) throws IOException, JSONException {
        if (state == State.FINISHED) throw new IllegalStateException("Recording is finished");
        close();
        // The process may have died halfway through writing a sample.
        try (var file = new RandomAccessFile(audio(dir), "rw")) {
            if (file.length() % 2 != 0) file.setLength(file.length() - 1);
            samples = file.length() / 2;
        }
        audio = new FileOutputStream(audio(dir), true);
        parts.add(new Part(seconds(), clock));
        state = State.RECORDING;
        save();
    }

    /**
     * Adds captured audio.
     *
     * @param clock the time now. If it is over {@link #LOST_MS} later than the audio so far
     *     accounts for, audio was lost (say the phone was suspended), and a new part starts.
     */
    synchronized void append(short[] pcm, int count, long clock) throws IOException, JSONException {
        Part part = parts.get(parts.size() - 1);
        double start = seconds();
        ByteBuffer bytes = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN);
        bytes.asShortBuffer().put(pcm, 0, count);
        audio.write(bytes.array());
        samples += count;
        long expected = part.clock() + (long) ((seconds() - part.start()) * 1000);
        if (clock - expected > LOST_MS) {
            parts.add(new Part(start, clock - count * 1000L / RATE));
            save();
        }
    }

    /** Makes sure that all audio so far survives a power failure. */
    synchronized void sync() throws IOException {
        if (audio != null) audio.getFD().sync();
    }

    synchronized void pause() throws IOException, JSONException {
        stop(State.PAUSED);
    }

    synchronized void interrupt() throws IOException, JSONException {
        stop(State.INTERRUPTED);
    }

    synchronized void finish() throws IOException, JSONException {
        stop(State.FINISHED);
    }

    private void stop(State next) throws IOException, JSONException {
        setSilenced(false);
        // Change the state first, so that a full disk cannot leave the recording open for good.
        state = next;
        close();
        save();
    }

    @Override public synchronized void close() throws IOException {
        if (audio == null) return;
        try (var closing = audio) {
            audio = null;
            closing.getFD().sync();
        }
    }

    /** Notes that another app has taken, or given back, the microphone. */
    synchronized void setSilenced(boolean silenced) throws IOException, JSONException {
        if (silenced && silentFrom < 0) {
            silentFrom = seconds();
        } else if (!silenced && silentFrom >= 0) {
            silences.add(new Silence(silentFrom, seconds()));
            silentFrom = -1;
            save();
        }
    }

    State state() {
        return state;
    }

    double seconds() {
        return samples / (double) RATE;
    }

    synchronized List<Part> parts() {
        return new ArrayList<>(parts);
    }

    synchronized List<Silence> silences() {
        return new ArrayList<>(silences);
    }

    /** In order of time. */
    synchronized List<Bookmark> bookmarks() {
        return new ArrayList<>(bookmarks);
    }

    synchronized void addBookmark(Bookmark bookmark) throws IOException, JSONException {
        int at = 0;
        while (at < bookmarks.size() && bookmarks.get(at).seconds() <= bookmark.seconds()) at++;
        bookmarks.add(at, bookmark);
        save();
    }

    synchronized void replaceBookmark(Bookmark old, Bookmark bookmark) throws IOException, JSONException {
        if (bookmarks.remove(old)) addBookmark(bookmark);
    }

    synchronized void removeBookmark(Bookmark bookmark) throws IOException, JSONException {
        if (bookmarks.remove(bookmark)) save();
    }

    private void save() throws IOException, JSONException {
        var partList = new JSONArray();
        for (Part part : parts) partList.put(new JSONObject().put("start", part.start()).put("clock", part.clock()));
        var bookmarkList = new JSONArray();
        for (Bookmark bookmark : bookmarks) bookmarkList.put(bookmark.json());
        var silenceList = new JSONArray();
        for (Silence silence : silences) {
            silenceList.put(new JSONObject().put("start", silence.start()).put("end", silence.end()));
        }
        json.put("state", state.name()).put("parts", partList).put("bookmarks", bookmarkList)
            .put("silences", silenceList);
        JsonFile.write(new File(dir, "recording.json"), json);
    }

    private List<JSONObject> objects(String key) throws JSONException {
        var out = new ArrayList<JSONObject>();
        JSONArray array = json.optJSONArray(key);
        for (int i = 0; array != null && i < array.length(); i++) out.add(array.getJSONObject(i));
        return out;
    }
}
