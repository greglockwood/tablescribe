package au.com.tablescribe.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Transcribes sessions one after another, window by window. Each finished window is on disk
 * before the next one starts, so work continues from there after a pause or an unexpected end.
 */
public final class TranscriptionService extends Service {
    static volatile String runningId = null;
    static volatile String liveStatus = "";
    static volatile int liveProgress = 0;
    /** Sessions waiting for the running one. Guarded by itself. */
    private static final List<String> QUEUE = new ArrayList<>();

    private static final String PROGRESS_CHANNEL = "processing", RESULT_CHANNEL = "results";
    private static final int PROGRESS = 7, RESULT = 8;
    private static final int RATE = 16000, CORE = 60 * RATE, PAD = 5 * RATE;
    /** Android drops notification updates that come more often than about five times a second. */
    private static final long NOTIFY_MS = 2000;

    private final AtomicBoolean paused = new AtomicBoolean();
    private volatile boolean timedOut;
    private volatile long notifiedAt;
    private Thread worker;
    private PowerManager.WakeLock wake;

    static void start(Context context, String id) {
        context.startForegroundService(new Intent(context, TranscriptionService.class).putExtra("id", id));
    }

    /** Pauses at the next safe point, which can take as long as one window. Clears the queue. */
    static void pause(Context context) {
        if (runningId != null) {
            context.startService(new Intent(context, TranscriptionService.class).setAction("pause"));
        }
    }

    /**
     * Listens to the audio of a session again to identify its speakers, where version 0.1.0 did
     * so. The words stay as they are. A complete session is complete again if this is paused or
     * fails; what was identified by then is kept, and starting again goes on from there.
     */
    static void identifyAgain(Context context, SessionStore store, JSONObject job) throws IOException, JSONException {
        store.save(job.put("identifyAgain", job.getString("state")).put("state", "Ready"));
        start(context, job.getString("id"));
    }

    static boolean queued(String id) {
        synchronized (QUEUE) {
            return QUEUE.contains(id);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
            PROGRESS_CHANNEL, "Transcription progress", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(
            RESULT_CHANNEL, "Finished and failed transcriptions", NotificationManager.IMPORTANCE_DEFAULT));
        wake = getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TableScribe:processing");
        wake.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "pause".equals(intent.getAction())) {
            if (runningId == null) {
                stopSelf();
            } else {
                synchronized (QUEUE) {
                    QUEUE.clear();
                }
                paused.set(true);
                status("Pausing at the next safe checkpoint…", liveProgress, true);
            }
            return START_NOT_STICKY;
        }
        String id = intent == null ? null : intent.getStringExtra("id");
        if (id == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForeground(PROGRESS, progress(runningId == null ? "Preparing session…" : liveStatus, -1));
        getSystemService(NotificationManager.class).cancel(id, RESULT);
        synchronized (QUEUE) {
            if (!id.equals(runningId) && !QUEUE.contains(id)) QUEUE.add(id);
            if (runningId == null) {
                paused.set(false);
                runningId = QUEUE.remove(0);
                worker = new Thread(this::work, "session-worker");
                worker.start();
            }
        }
        return START_NOT_STICKY;
    }

    private void work() {
        try {
            boolean more = true;
            while (more) {
                transcribe(runningId);
                publish(runningId);
                synchronized (QUEUE) {
                    more = !paused.get() && !QUEUE.isEmpty();
                    runningId = more ? QUEUE.remove(0) : null;
                }
            }
        } finally {
            runningId = null;
            wake.release();
            new Handler(Looper.getMainLooper()).post(() -> {
                if (runningId != null) return; // Started again in the meantime.
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        }
    }

    private void publish(String id) {
        var store = new SessionStore(this);
        try {
            Library.refresh(this, store, store.get(id));
        } catch (Exception e) {
            // The transcript is safe in private storage, so report this without failing the session.
            try {
                store.save(store.get(id).put("error", "Could not update your TableScribe folder: " + e.getMessage()));
            } catch (IOException | JSONException saving) {
                android.util.Log.w("TableScribe", "Cannot record publish failure", saving);
            }
        }
    }

    private void transcribe(String id) {
        var store = new SessionStore(this);
        JSONObject job = null;
        try {
            job = store.get(id);
            if ("Complete".equals(job.optString("state"))) return;
            transcribe(store, job);
            status("Grouping speakers…", 99, false);
            groupSpeakers(this, store, job);
            boolean onlySpeakers = job.remove("identifyAgain") != null;
            store.save(job.put("state", "Complete").put("progress", 100));
            if (!job.has("recording")) decoded(store, job).delete(); // The original audio stays.
            alert(id, onlySpeakers ? "Speakers identified" : "Transcript ready", job.optString("name"));
        } catch (InterruptedIOException e) {
            finish(store, job, "Paused", "");
            if (timedOut) {
                alert(id, "Transcription paused", "Android limits background work to six hours a day. Open "
                    + "TableScribe to continue " + job.optString("name") + ".");
            }
        } catch (Exception | LinkageError e) {
            finish(store, job, "Failed", String.valueOf(e.getMessage()));
            alert(id, job != null && "Complete".equals(job.optString("state")) ? "Speakers not identified"
                : "Transcription failed", "Open TableScribe for details. Finished parts are kept.");
        }
    }

    private void finish(SessionStore store, JSONObject job, String state, String error) {
        if (job == null) return;
        try {
            if ("Complete".equals(job.optString("identifyAgain"))) {
                job.remove("identifyAgain");
                job.put("progress", 100);
                state = "Complete";
                decoded(store, job).delete();
            }
            store.save(job.put("state", state).put("error", error));
            groupSpeakers(this, store, job); // A partial transcript has speakers too.
        } catch (IOException | JSONException | GeneralSecurityException | RuntimeException e) {
            android.util.Log.w("TableScribe", "Cannot tidy up a stopped session", e);
        }
    }

    private void transcribe(SessionStore store, JSONObject job)
            throws IOException, JSONException, GeneralSecurityException {
        if (!store.ready()) throw new IOException("Import all four model files first");
        Recording recording = store.recording(job);
        if (recording != null && recording.state() != Recording.State.FINISHED) {
            throw new IOException("Finish the recording first");
        }
        String hashes = store.fingerprints();
        if (job.has("modelHashes") && !hashes.equals(job.getString("modelHashes"))) {
            throw new IOException("The models have changed. Restore the original files or create a new session.");
        }
        keepAwake();
        store.save(job.put("modelHashes", hashes).put("state", "Preparing audio").put("error", ""));

        File dir = store.dir(job.getString("id"));
        var voices = new VoiceData(dir, VoiceCipher.ofDevice());
        voices.migrate();
        File pcm = recording == null ? decoded(store, job)
            : Recording.audio(store.recordingDir(job.getString("recording")));
        if (!pcm.exists()) decode(job, pcm);
        long total = pcm.length() / 2;
        if (total == 0 || pcm.length() % 2 != 0) throw new IOException("There is no usable audio");
        store.save(job.put("duration", total / (double) RATE).put("state", "Transcribing"));

        int windows = (int) ((total + CORE - 1) / CORE), done = 0;
        while (JsonFile.exists(SessionStore.chunk(dir, done))) done++;
        if (done > windows) throw new IOException("Unexpected checkpoints");
        List<String> vocabulary = Vocabulary.terms(job.optString("vocabulary"));
        try (var engine = new NativeEngine(store.models); var audio = new RandomAccessFile(pcm, "r")) {
            for (int i = job.has("identifyAgain") ? 0 : done; i < windows; i++) {
                keepAwake();
                coolDown();
                checkPaused();
                if (i < done) identifyWindow(engine, audio, total, i, windows, dir, voices);
                else transcribeWindow(engine, audio, total, i, windows, vocabulary, dir, voices);
                store.save(job.put("progress", percent(i + 1, windows)));
                // Now and then, so that the transcript so far can be read with speakers.
                if ((i + 1) % 10 == 0) groupSpeakers(this, store, job);
            }
        }
    }

    private static int percent(int done, int windows) {
        return 15 + (int) (85L * done / windows);
    }

    private static File decoded(SessionStore store, JSONObject job) {
        return new File(store.dir(job.optString("id")), "audio.pcm");
    }

    private void decode(JSONObject job, File pcm) throws IOException, JSONException {
        status("Decoding recording…", -1, true);
        var incomplete = new File(pcm.getPath() + ".incomplete");
        try {
            AudioDecoder.decode(this, Uri.parse(job.getString("uri")), incomplete, paused::get,
                (at, duration) -> {
                    keepAwake();
                    status("Decoding " + Transcript.timestamp(at / 1e6),
                        duration > 0 ? (int) Math.min(15, 15.0 * at / duration) : -1, false);
                });
            checkPaused();
            if (!incomplete.renameTo(pcm)) throw new IOException("Cannot keep the decoded audio");
        } finally {
            incomplete.delete();
        }
    }

    /** Transcribes one minute, listening a few seconds further on both sides for context. */
    private void transcribeWindow(NativeEngine engine, RandomAccessFile pcm, long total, int window, int windows,
            List<String> vocabulary, File dir, VoiceData voices)
            throws IOException, JSONException, GeneralSecurityException {
        long start = (long) window * CORE, end = Math.min(total, start + CORE);
        long left = Math.max(0, start - PAD), right = Math.min(total, end + PAD);
        double offset = left / (double) RATE;
        float[] audio = AudioDecoder.read(pcm, left, right);

        status("Transcribing " + Transcript.timestamp(start / (double) RATE) + " / "
            + Transcript.timestamp(total / (double) RATE), percent(window, windows), false);
        JSONArray recognised = engine.transcribe(audio, vocabulary);
        checkPaused();

        status("Identifying speakers · part " + (window + 1) + " of " + windows, percent(window, windows), false);
        List<Segments.Segment> segments = Segments.of(engine.diarise(audio), audio.length / (double) RATE);
        checkPaused();
        List<SpeakerGrouping.Voice> heard = engine.voices(audio, segments, window, offset);

        var words = new JSONArray();
        for (int n = 0; n < recognised.length(); n++) {
            JSONObject word = recognised.getJSONObject(n);
            String text = word.getString("text");
            double from = word.getDouble("start"), to = word.getDouble("end");
            if (text.trim().isEmpty() || !Double.isFinite(from) || !Double.isFinite(to) || to < from) continue;
            double absoluteFrom = Math.max(0, from + offset);
            double absoluteTo = Math.min(total / (double) RATE, to + offset);
            if (absoluteTo < absoluteFrom || !Segments.owns(absoluteFrom, absoluteTo, start / (double) RATE,
                end / (double) RATE, window + 1 == windows)) continue;
            Segments.Owner owner = Segments.owner(from, to, segments);
            words.put(new JSONObject().put("text", text).put("start", absoluteFrom).put("end", absoluteTo)
                .put("segment", owner.segment()).put("overlap", owner.overlap()).put("join", word.optBoolean("join")));
        }
        // The checkpoint marks the window as done, so its voices have to be on disk first.
        voices.write(window, heard);
        JsonFile.write(SessionStore.chunk(dir, window), new JSONObject().put("index", window)
            .put("start", start / (double) RATE).put("end", end / (double) RATE).put("words", words));
    }

    /** Finds the segments of a window that version 0.1.0 transcribed, and which words belong to them. */
    private void identifyWindow(NativeEngine engine, RandomAccessFile pcm, long total, int window, int windows,
            File dir, VoiceData voices) throws IOException, JSONException, GeneralSecurityException {
        JSONObject checkpoint = JsonFile.read(SessionStore.chunk(dir, window));
        JSONArray words = checkpoint.getJSONArray("words");
        if (words.length() == 0 || words.getJSONObject(0).has("segment")) return;
        long start = (long) window * CORE;
        long left = Math.max(0, start - PAD), right = Math.min(total, start + CORE + PAD);
        double offset = left / (double) RATE;
        float[] audio = AudioDecoder.read(pcm, left, right);

        status("Identifying speakers · part " + (window + 1) + " of " + windows, percent(window, windows), false);
        List<Segments.Segment> segments = Segments.of(engine.diarise(audio), audio.length / (double) RATE);
        checkPaused();
        List<SpeakerGrouping.Voice> heard = engine.voices(audio, segments, window, offset);
        for (int n = 0; n < words.length(); n++) {
            JSONObject word = words.getJSONObject(n);
            Segments.Owner owner = Segments.owner(
                word.getDouble("start") - offset, word.getDouble("end") - offset, segments);
            // "speaker" stays: it tells which number, and so which name, a speaker had before.
            word.put("segment", owner.segment()).put("overlap", owner.overlap());
        }
        voices.write(window, heard);
        JsonFile.write(SessionStore.chunk(dir, window), checkpoint);
    }

    /**
     * Decides again who speaks where in the whole session, and who those speakers sound like if
     * the session is to use the campaign's enrolled voices.
     */
    static void groupSpeakers(Context context, SessionStore store, JSONObject job)
            throws IOException, JSONException, GeneralSecurityException {
        File dir = store.dir(job.getString("id"));
        var data = new VoiceData(dir, VoiceCipher.ofDevice());
        data.migrate();
        Transcript transcript = Transcript.read(dir);
        // Once every word has its segment, what version 0.1.0 knew of the voices is superseded.
        if (!transcript.words.isEmpty() && !transcript.hasEarlierSpeakers()) data.deleteEarlier();
        List<SpeakerGrouping.Voice> voices = data.read();
        if (voices.isEmpty()) return;
        var meaningful = new ArrayList<Integer>(transcript.corrections.speakers());
        meaningful.addAll(Transcript.names(dir).keySet());
        Speakers speakers = Speakers.read(dir);
        Map<Integer, float[]> heard = speakers.regroup(voices, transcript.earlierNumbers(), meaningful);
        speakers.setMatches(job.optBoolean("identify") ? identify(context, store, job, heard) : Map.of());
        speakers.write(dir);
    }

    private static Map<Integer, Speakers.Match> identify(Context context, SessionStore store, JSONObject job,
            Map<Integer, float[]> speakers) throws IOException, JSONException {
        try {
            String model = SessionStore.sha256(new File(store.models, SessionStore.EMBEDDING_MODEL));
            return EnrolledVoices.match(
                speakers, EnrolledVoices.open(context).people(job.optString("campaign")), model);
        } catch (GeneralSecurityException unreadable) {
            // Numbered speakers are still useful; the enrolled voices screen explains the problem.
            android.util.Log.w("TableScribe", "Enrolled voices cannot be read");
            return Map.of();
        }
    }

    private void checkPaused() throws InterruptedIOException {
        if (paused.get()) throw new InterruptedIOException("Paused");
    }

    /** Waits while the phone is hot enough that Android is about to intervene. */
    private void coolDown() throws InterruptedIOException {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        var power = getSystemService(PowerManager.class);
        while (power.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE) {
            checkPaused();
            status("Waiting for the phone to cool down…", liveProgress, false);
            SystemClock.sleep(5000);
        }
    }

    /** Renewed with every step, so that the lock cannot outlive the work for long. */
    private void keepAwake() {
        wake.acquire(15 * 60 * 1000L);
    }

    private void status(String text, int progress, boolean important) {
        liveStatus = text;
        liveProgress = progress;
        long now = SystemClock.elapsedRealtime();
        if (!important && now - notifiedAt < NOTIFY_MS) return;
        notifiedAt = now;
        getSystemService(NotificationManager.class).notify(PROGRESS, progress(text, progress));
    }

    private Notification progress(String message, int percent) {
        var pause = PendingIntent.getService(this, 1, new Intent(this, TranscriptionService.class).setAction("pause"),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, PROGRESS_CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("TableScribe").setContentText(message).setContentIntent(open(null))
            .setOnlyAlertOnce(true).setOngoing(true).setProgress(100, percent, percent < 0)
            .addAction(new Notification.Action.Builder(null, "Pause", pause).build()).build();
    }

    /** Stays until dismissed, unlike the progress notification, which goes when the work ends. */
    private void alert(String id, String title, String text) {
        getSystemService(NotificationManager.class).notify(id, RESULT,
            new Notification.Builder(this, RESULT_CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open(id)).setAutoCancel(true).build());
    }

    private PendingIntent open(String id) {
        // The data only makes intents for different sessions distinct.
        var intent = new Intent(this, MainActivity.class).putExtra("id", id)
            .setData(id == null ? null : Uri.fromParts("session", id, null))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Android 15 and later limit this kind of service to six hours in 24. The last window is on disk. */
    @Override public void onTimeout(int startId, int type) {
        timedOut = true;
        paused.set(true);
        stopSelf();
    }

    @Override public void onDestroy() {
        paused.set(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
