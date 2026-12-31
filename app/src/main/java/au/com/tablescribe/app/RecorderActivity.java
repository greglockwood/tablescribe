package au.com.tablescribe.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shows and controls the recording of one session. {@link RecorderService} does the work, so this
 * screen can be left, rotated or recreated at any time.
 */
public final class RecorderActivity extends ScreenActivity {
    private static final int NIGHT = 0xff14221f, LIGHT = 0xffe9f2ed, SOFT = 0xffa9beb5, BUTTON = 0xff354742,
        RED = 0xffd94848, MINT = 0xff6bd6b2, ALARM = 0xffffa3a1;
    private static final int[] WINDOWS = {10, 30, 60};
    private static final int FRAME_MS = 50, FRAMES_PER_TEXT = 5;

    private SessionStore store;
    private JSONObject job;
    private Recording recording;
    private int window = 1, frame;
    private boolean shownCapturing;
    private Recording.State shownState;
    private int shownBookmarks;

    private TextView status, timer, windowLabel, level, space, warnings, note;
    private View meter;
    private WaveformView waveform;
    private LinearLayout controls, bookmarks;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            waveform.invalidate();
            if (frame++ % FRAMES_PER_TEXT == 0) refresh();
            handler.postDelayed(this, FRAME_MS);
        }
    };

    static Intent intent(Context context, String session) {
        // The data only makes intents for different sessions distinct.
        return new Intent(context, RecorderActivity.class).putExtra("id", session)
            .setData(Uri.fromParts("session", session, null))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        if (state != null) window = state.getInt("window", window);
        try {
            job = store.get(getIntent().getStringExtra("id"));
            recording = store.recording(job);
        } catch (IOException | JSONException | RuntimeException e) {
            toast("Cannot open the recording: " + e.getMessage());
            finish();
            return;
        }
        build();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("window", window);
    }

    @Override protected void onStart() {
        super.onStart();
        if (recording == null) return;
        frame = 0;
        handler.post(ticker);
    }

    /** Nothing is drawn while the screen is hidden; the waveform keeps collecting. */
    @Override protected void onStop() {
        handler.removeCallbacks(ticker);
        super.onStop();
    }

    private void build() {
        LinearLayout page = page(NIGHT);
        getWindow().getDecorView().setSystemUiVisibility(0); // Light icons on the dark bars.
        getWindow().setStatusBarColor(NIGHT);
        getWindow().setNavigationBarColor(NIGHT);

        status = label("", 14, ALARM, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView local = label("On-device ✓", 14, SOFT, false);
        local.setGravity(Gravity.END);
        add(page, row(status, local), 0);
        TextView title = label(job.optString("name"), 20, LIGHT, true);
        title.setGravity(Gravity.CENTER);
        add(page, title, 16);
        timer = label("00:00:00", 52, LIGHT, true);
        timer.setGravity(Gravity.CENTER);
        timer.setFontFeatureSettings("tnum");
        timer.setMaxLines(1);
        timer.setAutoSizeTextTypeUniformWithConfiguration(24, 52, 2, android.util.TypedValue.COMPLEX_UNIT_SP);
        page.addView(timer, new LinearLayout.LayoutParams(-1, dp(76)));

        waveform = new WaveformView(this);
        waveform.setContentDescription("Live waveform of the recording");
        waveform.setSeconds(WINDOWS[window]);
        var size = new LinearLayout.LayoutParams(-1, dp(120));
        size.topMargin = dp(12);
        page.addView(waveform, size);
        windowLabel = label("", 14, SOFT, false);
        windowLabel.setMinHeight(dp(48));
        windowLabel.setGravity(Gravity.CENTER_VERTICAL);
        windowLabel.setOnClickListener(v -> showWindow((window + 1) % WINDOWS.length));
        TextView scale = label("−60 to 0 dBFS", 14, SOFT, false);
        scale.setGravity(Gravity.END);
        add(page, row(windowLabel, scale), 0);
        showWindow(window);

        level = label("", 14, LIGHT, false);
        level.setGravity(Gravity.END);
        add(page, row(label("Input level", 14, SOFT, false), level), 4);
        meter = new View(this);
        meter.setBackground(meterBackground());
        meter.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // The text says it.
        page.addView(meter, new LinearLayout.LayoutParams(-1, dp(8)));
        space = label("", 14, LIGHT, false);
        space.setGravity(Gravity.END);
        add(page, row(label("Available recording time", 14, SOFT, false), space), 8);
        warnings = label("", 15, ALARM, true);
        warnings.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(page, warnings, 4);

        controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        add(page, controls, 20);
        note = label("", 14, SOFT, false);
        note.setGravity(Gravity.CENTER);
        add(page, note, 16);
        bookmarks = new LinearLayout(this);
        bookmarks.setOrientation(LinearLayout.VERTICAL);
        add(page, bookmarks, 16);
        shownState = null;
        refresh();
    }

    private LinearLayout row(View left, View right) {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
        return row;
    }

    private LayerDrawable meterBackground() {
        var track = new GradientDrawable();
        track.setColor(0xff30443e);
        track.setCornerRadius(dp(4));
        var bar = new GradientDrawable();
        bar.setColor(MINT);
        bar.setCornerRadius(dp(4));
        return new LayerDrawable(new android.graphics.drawable.Drawable[] {
            track, new ClipDrawable(bar, Gravity.START, ClipDrawable.HORIZONTAL)});
    }

    private void showWindow(int choice) {
        window = choice;
        waveform.setSeconds(WINDOWS[window]);
        windowLabel.setText("Last " + WINDOWS[window] + " seconds ▾");
    }

    /** This recording's service, or null if it is not active. */
    private RecorderService recorder() {
        RecorderService recorder = RecorderService.active;
        return recorder != null && recorder.sessionId().equals(job.optString("id")) ? recorder : null;
    }

    private void refresh() {
        RecorderService recorder = recorder();
        if (recorder != null) recording = recorder.recording();
        else if (shownCapturing) reopen();
        shownCapturing = recorder != null;

        Recording.State state = recording.state();
        boolean capturing = state == Recording.State.RECORDING;
        timer.setText(Transcript.timestamp(recording.seconds()));
        waveform.show(recorder == null ? null : recorder.waveform);
        double db = capturing && recorder != null ? recorder.waveform.peakDb() : Waveform.SILENCE_DB;
        level.setText(!capturing ? "–" : db <= Waveform.SILENCE_DB ? "Silence"
            : String.format(Locale.ROOT, "%d dBFS", Math.round(db)).replace('-', '−'));
        ((LayerDrawable) meter.getBackground()).getDrawable(1).setLevel((int) (10000 * WaveformView.fraction(db)));
        space.setText(duration(RecorderService.secondsLeft(this)));
        warnings.setText(warnings(recorder));
        warnings.setVisibility(warnings.length() == 0 ? View.GONE : View.VISIBLE);
        if (state != shownState) showState(state);
        if (recording.bookmarks().size() != shownBookmarks) showBookmarks();
    }

    private void reopen() {
        try {
            recording = store.recording(job);
        } catch (IOException | JSONException e) {
            toast("Cannot read the recording: " + e.getMessage());
        }
    }

    private String warnings(RecorderService recorder) {
        var out = new ArrayList<String>();
        if (recorder != null) {
            if (recorder.silenced()) out.add("Another app is using the microphone. Recording silence.");
            if (recorder.waveform.clipping()) out.add("Too loud: move the phone further away.");
            out.addAll(recorder.warnings());
        }
        return String.join("\n", out);
    }

    private static String duration(long seconds) {
        long hours = seconds / 3600;
        return hours >= 100 ? "Over 100 hours" : hours >= 2 ? "Approx. " + hours + " hours"
            : "Approx. " + seconds / 60 + " minutes";
    }

    private void showState(Recording.State state) {
        shownState = state;
        status.setText(switch (state) {
            case NEW -> "Not started";
            case RECORDING -> "● Recording";
            case PAUSED -> "Paused";
            case INTERRUPTED -> "Interrupted";
            case FINISHED -> "Finished";
        });
        controls.removeAllViews();
        switch (state) {
            case NEW -> {
                addControl("Start recording", R.drawable.ic_mic, true, this::start);
                note.setText("Tell everyone at the table that you want to record, and only start if they agree.");
            }
            case RECORDING -> {
                addControl("Pause", R.drawable.ic_pause, false, () -> recorder().pause());
                addControl("Finish", R.drawable.ic_stop, true, this::confirmFinish);
                addControl("Mark moment", R.drawable.ic_bookmark, false, this::mark);
                note.setText("Recording continues when the screen is locked.");
            }
            case PAUSED, INTERRUPTED -> {
                addControl("Continue", R.drawable.ic_mic, false, this::start);
                addControl("Finish", R.drawable.ic_stop, true, this::confirmFinish);
                note.setText(state == Recording.State.PAUSED ? "The microphone is off."
                    : "Recording stopped unexpectedly. Everything up to then is kept.");
            }
            case FINISHED -> {
                note.setText("");
                setResult(RESULT_OK, new Intent().putExtra("id", job.optString("id")));
                finish();
            }
        }
    }

    private void addControl(String label, int icon, boolean main, Runnable action) {
        var button = new ImageButton(this);
        button.setImageResource(icon);
        button.setContentDescription(label);
        button.setOnClickListener(v -> attempt(action::run));
        var circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(main ? RED : BUTTON);
        button.setBackground(circle);
        var column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        int size = dp(main ? 72 : 56);
        column.addView(button, new LinearLayout.LayoutParams(size, size));
        TextView text = label(label, 14, SOFT, false);
        text.setGravity(Gravity.CENTER);
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); // Same as the button's.
        column.addView(text, new LinearLayout.LayoutParams(-1, -2));
        controls.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        RecorderService recorder = recorder();
        if (recorder != null) {
            recorder.resume();
        } else if (RecorderService.active != null) {
            toast("Finish the other recording first");
        } else {
            RecorderService.start(this, job.optString("recording"), job.optString("id"), job.optString("name"));
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) start();
        else toast("TableScribe needs the microphone to record. You can allow it in Android's settings.");
    }

    private void confirmFinish() {
        confirm("Finish recording?", "You cannot add to it afterwards. It is " + Transcript.timestamp(recording.seconds())
            + " long.", "Finish", () -> attempt(() -> {
                RecorderService recorder = recorder();
                if (recorder != null) recorder.finish();
                else recording.finish();
                refresh();
            }));
    }

    private void mark() {
        attempt(() -> {
            // Saved before asking for a label, so that the moment is kept in any case.
            var bookmark = new Bookmark(recording.seconds(), "");
            recording.addBookmark(bookmark);
            showBookmarks();
            editLabel(bookmark);
        });
    }

    private void editLabel(Bookmark bookmark) {
        ask("Label for " + Transcript.timestamp(bookmark.seconds()) + " (optional)", bookmark.label(),
            text -> attempt(() -> {
                recording.replaceBookmark(bookmark, new Bookmark(bookmark.seconds(), text));
                showBookmarks();
            }));
    }

    private void showBookmarks() {
        List<Bookmark> marks = recording.bookmarks();
        shownBookmarks = marks.size();
        bookmarks.removeAllViews();
        if (marks.isEmpty()) return;
        add(bookmarks, label("Bookmarks", 16, LIGHT, true), 0);
        for (Bookmark bookmark : marks) {
            TextView line = label(Transcript.timestamp(bookmark.seconds()) + "  "
                + (bookmark.label().isEmpty() ? "No label" : bookmark.label()), 15, SOFT, false);
            line.setMinHeight(dp(48));
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setItems(new String[] {"Edit label", "Delete bookmark"}, (d, which) -> {
                    if (which == 0) editLabel(bookmark);
                    else attempt(() -> {
                        recording.removeBookmark(bookmark);
                        showBookmarks();
                    });
                }).show());
            add(bookmarks, line, 0);
        }
    }
}
