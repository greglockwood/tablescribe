package au.com.tablescribe.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Captures the microphone to a {@link Recording}, independently of any screen.
 *
 * It is only started from {@link RecorderActivity}, by a button, and never by Android: after an
 * unexpected end it stays stopped until the user continues the recording. While paused it stays
 * in the foreground without using the microphone, because Android does not let an app that is not
 * visible start using it.
 */
public final class RecorderService extends Service {
    /** The service while it has a recording, else null. */
    static volatile RecorderService active;

    /** Left free, so that a full phone stops the recording rather than the other way round. */
    static final long RESERVED_BYTES = 200_000_000;
    private static final String EXTRA_RECORDING = "recording", EXTRA_SESSION = "session", EXTRA_TITLE = "title";
    private static final String PAUSE = "pause", RESUME = "resume", FINISH = "finish";
    private static final String CHANNEL = "recording", ALERT_CHANNEL = "recording-alerts";
    private static final int ONGOING = 20, ALERT = 21;

    private static final int BLOCK = Recording.RATE / 10;
    /** Sound the system holds for us while writing to storage is slow. */
    private static final int BUFFER_BYTES = 10 * Recording.BYTES_PER_SECOND;
    private static final long CHECK_MS = 10_000;
    private static final int ATTEMPTS = 5;

    final Waveform waveform = new Waveform();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Recording recording;
    private String recordingId, sessionId, title;
    private Thread capture;
    private volatile boolean capturing;
    private volatile boolean silenced;
    private volatile String microphone = "";
    private volatile List<String> warnings = List.of();

    static void start(Context context, String recordingId, String sessionId, String title) {
        context.startForegroundService(new Intent(context, RecorderService.class)
            .putExtra(EXTRA_RECORDING, recordingId).putExtra(EXTRA_SESSION, sessionId).putExtra(EXTRA_TITLE, title));
    }

    Recording recording() {
        return recording;
    }

    String recordingId() {
        return recordingId;
    }

    String sessionId() {
        return sessionId;
    }

    /** The microphone in use, such as "Phone microphone". */
    String microphone() {
        return microphone;
    }

    /** What may spoil or stop the recording, in words. */
    List<String> warnings() {
        return warnings;
    }

    @Override public void onCreate() {
        super.onCreate();
        var manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(
            new NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(
            ALERT_CHANNEL, "Recording problems", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (PAUSE.equals(action)) pause();
        else if (RESUME.equals(action)) resume();
        else if (FINISH.equals(action)) finish();
        else if (intent != null) begin(intent);
        if (active == null) stopSelf();
        return START_NOT_STICKY;
    }

    private void begin(Intent intent) {
        if (active != null) {
            showOngoing(); // Android requires this after every start.
            return;
        }
        title = intent.getStringExtra(EXTRA_TITLE);
        sessionId = intent.getStringExtra(EXTRA_SESSION);
        recordingId = intent.getStringExtra(EXTRA_RECORDING);
        showOngoing(); // Before anything that can fail: Android ends an app that takes too long.
        getSystemService(NotificationManager.class).cancel(ALERT);
        try {
            recording = Recording.open(new SessionStore(this).recordingDir(recordingId));
            if (recording.state() == Recording.State.FINISHED) {
                leave();
                return;
            }
            active = this;
            resume();
        } catch (IOException | JSONException | RuntimeException e) {
            alert("Recording did not start", String.valueOf(e.getMessage()));
            leave();
        }
    }

    void resume() {
        if (active == null || capturing || recording.state() == Recording.State.FINISHED) return;
        // Capture matters more than getting a transcript sooner.
        TranscriptionService.pause(this);
        capturing = true;
        waveform.clear();
        capture = new Thread(this::capture, "recorder");
        capture.setPriority(Thread.MAX_PRIORITY);
        capture.start();
        showOngoing();
    }

    void pause() {
        if (active == null || !capturing) return;
        endCapture();
        try {
            recording.pause();
        } catch (IOException | JSONException e) {
            stopped("Cannot write the recording: " + e.getMessage());
            return;
        }
        showOngoing();
    }

    void finish() {
        if (active == null) return;
        endCapture();
        try {
            recording.finish();
        } catch (IOException | JSONException e) {
            stopped("Cannot write the recording: " + e.getMessage());
            return;
        }
        leave();
    }

    private void endCapture() {
        capturing = false;
        if (capture == null) return;
        try {
            capture.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        capture = null;
    }

    /** Ends an interrupted recording. What was captured stays, and the user can continue it. */
    private void stopped(String reason) {
        if (active == null) return;
        endCapture();
        try {
            recording.interrupt();
        } catch (IOException | JSONException e) {
            android.util.Log.w("TableScribe", "Cannot note that the recording was interrupted", e);
        }
        alert("Recording stopped at " + Transcript.timestamp(recording.seconds()),
            reason + " Everything up to then is kept. Open TableScribe to continue.");
        leave();
    }

    private void leave() {
        active = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (active == this) stopped("Android ended the recording.");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    /** Runs on its own thread until paused, finished or stopped by a problem. */
    private void capture() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        PowerManager.WakeLock wake = getSystemService(PowerManager.class)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TableScribe:recording");
        wake.acquire(); // Without limit: a session has no fixed length. Released below in any case.
        String problem = null;
        try {
            for (int attempt = 1; capturing && attempt <= ATTEMPTS; attempt++) {
                // Another app or an audio system restart can take the microphone away briefly.
                if (attempt > 1) SystemClock.sleep(1000);
                if (captureUntilProblem()) attempt = 0;
            }
            if (capturing) problem = "The microphone is not available.";
        } catch (StorageFull e) {
            problem = "The phone's storage is almost full.";
        } catch (IOException | JSONException | RuntimeException e) {
            problem = "Recording failed: " + e.getMessage() + ".";
        } finally {
            wake.release();
        }
        if (problem != null) {
            String reason = problem;
            main.post(() -> stopped(reason));
        }
    }

    private static final class StorageFull extends IOException {}

    /** Returns whether anything was captured. */
    private boolean captureUntilProblem() throws IOException, JSONException {
        AudioRecord input = open();
        if (input == null) return false;
        AudioManager.AudioRecordingCallback silencing = watchSilencing(input);
        boolean captured = false;
        try {
            input.startRecording();
            recording.begin(System.currentTimeMillis());
            var block = new short[BLOCK];
            long checked = 0;
            while (capturing) {
                int count = input.read(block, 0, block.length);
                if (count < 0) return captured;
                if (count == 0) continue;
                captured = true;
                recording.append(block, count, System.currentTimeMillis());
                waveform.add(block, count);
                long now = SystemClock.elapsedRealtime();
                if (now - checked >= CHECK_MS) {
                    checked = now;
                    check(input);
                }
            }
            return true;
        } catch (IllegalStateException unavailable) {
            return captured;
        } finally {
            if (silencing != null) getSystemService(AudioManager.class).unregisterAudioRecordingCallback(silencing);
            input.release();
        }
    }

    private AudioRecord open() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null;
        int smallest = AudioRecord.getMinBufferSize(
            Recording.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        try {
            // This source has the least processing: no automatic gain or noise suppression.
            var input = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Recording.RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(smallest, BUFFER_BYTES));
            if (input.getState() == AudioRecord.STATE_INITIALIZED) return input;
            input.release();
        } catch (IllegalArgumentException unsupported) {
            android.util.Log.w("TableScribe", "Cannot open the microphone", unsupported);
        }
        return null;
    }

    /** Android gives a call or another recorder the microphone and leaves us with silence. */
    private AudioManager.AudioRecordingCallback watchSilencing(AudioRecord input) {
        silenced = false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        var callback = new AudioManager.AudioRecordingCallback() {
            @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> all) {
                for (AudioRecordingConfiguration one : all) {
                    if (one.getClientAudioSessionId() != input.getAudioSessionId()
                            || one.isClientSilenced() == silenced) continue;
                    silenced = one.isClientSilenced();
                    try {
                        recording.setSilenced(silenced);
                    } catch (IOException | JSONException e) {
                        android.util.Log.w("TableScribe", "Cannot note a silent stretch", e);
                    }
                    showOngoing();
                }
            }
        };
        getSystemService(AudioManager.class).registerAudioRecordingCallback(callback, main);
        return callback;
    }

    private void check(AudioRecord input) throws IOException {
        recording.sync();
        long free = getFilesDir().getUsableSpace() - RESERVED_BYTES;
        if (free <= 0) throw new StorageFull();
        var found = new ArrayList<String>();
        if (free < 3600L * Recording.BYTES_PER_SECOND) {
            found.add("Storage is low: about " + free / Recording.BYTES_PER_SECOND / 60 + " minutes left");
        }
        var battery = getSystemService(BatteryManager.class);
        int percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (percent > 0 && percent <= 15 && !battery.isCharging()) found.add("Battery is low: " + percent + "%");
        AudioDeviceInfo device = input.getRoutedDevice();
        if (device != null) {
            microphone = device.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC
                ? "Phone microphone" : "Microphone: " + device.getProductName();
        }
        boolean changed = !found.equals(warnings);
        warnings = found;
        if (changed) main.post(this::showOngoing);
    }

    /** Seconds of recording that the free storage allows. */
    static long secondsLeft(Context context) {
        return Math.max(0, context.getFilesDir().getUsableSpace() - RESERVED_BYTES) / Recording.BYTES_PER_SECOND;
    }

    boolean silenced() {
        return silenced;
    }

    private void showOngoing() {
        boolean paused = recording != null && !capturing;
        double seconds = recording == null ? 0 : recording.seconds();
        var notes = new ArrayList<String>();
        if (silenced && capturing) notes.add("Another app is using the microphone. Recording silence.");
        notes.addAll(warnings);
        String text = notes.isEmpty() ? title : String.join(" · ", notes);
        var builder = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(paused ? "Recording paused at " + Transcript.timestamp(seconds) : "Recording")
            .setContentText(text).setContentIntent(openScreen()).setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(paused ? action("Resume", RESUME) : action("Pause", PAUSE))
            .addAction(action("Finish", FINISH));
        if (!paused) {
            builder.setUsesChronometer(true).setWhen(System.currentTimeMillis() - (long) (seconds * 1000));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(ONGOING, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(ONGOING, builder.build());
        }
    }

    private Notification.Action action(String label, String action) {
        var intent = new Intent(this, RecorderService.class).setAction(action);
        return new Notification.Action.Builder(null, label,
            PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)).build();
    }

    private PendingIntent openScreen() {
        return PendingIntent.getActivity(this, 0, RecorderActivity.intent(this, sessionId),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void alert(String title, String text) {
        getSystemService(NotificationManager.class).notify(ALERT,
            new Notification.Builder(this, ALERT_CHANNEL).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openScreen()).setAutoCancel(true).build());
    }
}
