package au.com.tablescribe.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads, plays, corrects and exports one transcript. Corrections never change what was recognised
 * ({@link Corrections}). Only the turns on screen have views, so long sessions stay quick.
 */
public final class TranscriptActivity extends ScreenActivity {
    private static final int EXPORT = 1;
    /** Dark enough for text on white. Chosen by speaker number, so a speaker keeps its colour. */
    private static final int[] COLOURS = {0xff1f6f5c, 0xff8a3b12, 0xff2f4b9b, 0xff7a2e6e, 0xff5c6300, 0xff9b1c31,
        0xff0b6380, 0xff5a4a9c};
    /** Special choices for {@link #filter}; other values are speaker numbers. */
    private static final int ALL = -1, UNCERTAIN = -2;

    private SessionStore store;
    private JSONObject job;
    private File dir;
    private Transcript transcript;
    private List<Transcript.Turn> turns = List.of();
    private int filter = ALL;
    private double goTo = -1;

    private TextView summary, position;
    private ListView list;
    private Button play;
    private AudioPlayer player;
    private String exportText;
    private int highlighted = -1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            showPosition();
            handler.postDelayed(this, 300);
        }
    };

    static Intent intent(Context context, String session) {
        return new Intent(context, TranscriptActivity.class).putExtra("id", session);
    }

    static Intent intent(Context context, String session, double seconds) {
        return intent(context, session).putExtra("seconds", seconds);
    }

    /** Shows only the turns of one speaker. */
    static Intent intent(Context context, String session, int speaker) {
        return intent(context, session).putExtra("speaker", speaker);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        try {
            job = store.get(getIntent().getStringExtra("id"));
            dir = store.dir(job.getString("id"));
        } catch (IOException | JSONException | RuntimeException e) {
            toast("Cannot open the transcript");
            finish();
            return;
        }
        filter = state == null ? getIntent().getIntExtra("speaker", ALL) : state.getInt("filter");
        goTo = state == null ? getIntent().getDoubleExtra("seconds", -1) : state.getDouble("seconds");
        build();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("filter", filter);
        int first = list == null ? 0 : list.getFirstVisiblePosition();
        state.putDouble("seconds", first < turns.size() ? turns.get(first).start() : -1);
    }

    @Override protected void onStart() {
        super.onStart();
        if (transcript == null && isFinishing()) return;
        load(); // Also after coming back from the speakers.
        handler.post(ticker);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(ticker);
        if (player != null) player.release();
        player = null;
        super.onStop();
    }

    private void build() {
        LinearLayout root = column(PAPER, 0);
        fitSystemBars(root);
        LinearLayout header = column(PAPER, 16);
        add(header, label(job.optString("name"), 22, INK, true), 0);
        summary = label("Opening…", 14, MUTED, false);
        add(header, summary, 0);
        var buttons = new LinearLayout(this);
        addTool(buttons, "Speakers", () -> startActivity(SpeakersActivity.intent(this, job.optString("id"))));
        addTool(buttons, "Show…", this::chooseFilter);
        addTool(buttons, "Find and replace", this::askFind);
        addTool(buttons, "Bookmarks", () -> attempt(this::showBookmarks));
        addTool(buttons, "Export", this::askExport);
        var scroll = new HorizontalScrollView(this);
        scroll.addView(buttons);
        add(header, scroll, 4);
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        list = new ListView(this);
        list.setAdapter(adapter);
        list.setDividerHeight(0);
        list.setOnItemClickListener((parent, view, at, id) -> turnMenu(turns.get(at)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = column(WHITE, 8);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        addTool(bar, "−10 s", () -> withPlayer(p -> p.play(p.seconds() - 10)));
        play = button("Play", true, () -> withPlayer(AudioPlayer::toggle));
        bar.addView(play, new LinearLayout.LayoutParams(0, -2, 1));
        addTool(bar, "+10 s", () -> withPlayer(p -> p.play(p.seconds() + 10)));
        position = label("00:00:00", 15, INK, false);
        position.setPadding(dp(8), 0, dp(8), 0);
        bar.addView(position);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    private void addTool(LinearLayout row, String text, Runnable action) {
        var params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(dp(3), 0, dp(3), 0);
        row.addView(button(text, false, action), params);
    }

    /** Reads everything again, keeping the place in the list. */
    private void load() {
        if (goTo < 0 && !turns.isEmpty()) goTo = turns.get(list.getFirstVisiblePosition()).start();
        var read = new Transcript[1];
        inBackground(() -> read[0] = Transcript.read(dir), () -> {
            transcript = read[0];
            showTurns();
        });
    }

    private void showTurns() {
        turns = new ArrayList<>(transcript.turns());
        turns.removeIf(turn -> filter == UNCERTAIN ? !turn.uncertain() && !turn.overlap()
            : filter != ALL && turn.speaker() != filter);
        highlighted = -1;
        adapter.notifyDataSetChanged();
        int words = transcript.words.size();
        int unassigned = transcript.wordCounts().getOrDefault(0, 0);
        var text = new StringBuilder();
        if (!"Complete".equals(job.optString("state"))) text.append("Partial transcript · ");
        text.append(words).append(" words");
        if (words > 0) text.append(" · ").append(Math.round(100.0 * unassigned / words)).append("% unassigned");
        if (filter != ALL) text.append(" · showing ").append(turns.size()).append(" turns: ").append(filterName(filter));
        summary.setText(text);
        if (goTo >= 0) {
            list.setSelection(Math.max(0, turnAt(goTo)));
            goTo = -1;
        }
    }

    /** The last turn that starts by this time, or -1. */
    private int turnAt(double seconds) {
        int low = 0, high = turns.size();
        while (low < high) {
            int middle = (low + high) / 2;
            if (turns.get(middle).start() <= seconds + 0.01) low = middle + 1;
            else high = middle;
        }
        return low - 1;
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() {
            return turns.size();
        }

        @Override public Object getItem(int at) {
            return turns.get(at);
        }

        @Override public long getItemId(int at) {
            return at;
        }

        @Override public View getView(int at, View recycled, ViewGroup parent) {
            var row = (LinearLayout) recycled;
            if (row == null) {
                row = new LinearLayout(TranscriptActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(16), dp(8), dp(16), dp(8));
                row.addView(label("", 14, INK, true));
                row.addView(label("", 16, INK, false));
            }
            Transcript.Turn turn = turns.get(at);
            var heading = (TextView) row.getChildAt(0);
            heading.setText(heading(turn));
            heading.setTextColor(colour(turn.speaker()));
            ((TextView) row.getChildAt(1)).setText(turn.text());
            row.setBackgroundColor(at == highlighted ? 0xffdfece4 : 0);
            return row;
        }
    };

    /** Everything is in words too, so that nothing depends on seeing colours. */
    private String heading(Transcript.Turn turn) {
        return Transcript.timestamp(turn.start()) + "  " + transcript.name(turn.speaker())
            + (turn.overlap() ? " · several people at once" : "") + (turn.uncertain() ? " · uncertain" : "")
            + (turn.corrected() ? " · edited" : "");
    }

    private static int colour(int speaker) {
        return speaker == 0 ? MUTED : COLOURS[speaker % COLOURS.length];
    }

    private void withPlayer(java.util.function.Consumer<AudioPlayer> action) {
        attempt(() -> {
            if (player == null) {
                player = new AudioPlayer(this, store, job, () -> {
                    player = null;
                    toast("Cannot play the audio. It may have been moved or deleted.");
                });
            }
            action.accept(player);
        });
    }

    private void showPosition() {
        boolean playing = player != null && player.playing();
        String text = playing ? "Pause" : "Play";
        if (!text.contentEquals(play.getText())) play.setText(text);
        if (player == null) return;
        position.setText(Transcript.timestamp(player.seconds()));
        int at = playing ? turnAt(player.seconds()) : highlighted;
        if (at == highlighted) return;
        highlighted = at;
        adapter.notifyDataSetChanged();
    }

    private void turnMenu(Transcript.Turn turn) {
        var titles = new ArrayList<>(List.of("Play from here", "Change speaker", "Edit text"));
        if (turn.corrected()) titles.add("Undo corrections");
        choose(heading(turn), titles, which -> {
            if (which == 0) withPlayer(p -> p.play(turn.start()));
            else if (which == 1) changeSpeaker(turn);
            else if (which == 2) editText(turn);
            else correct(() -> transcript.corrections.undo(turn.positions()));
        });
    }

    /** Applies a correction, saves it and shows the result. */
    private void correct(Task change) {
        attempt(() -> {
            change.run();
            transcript.corrections.write(dir);
            sessionChanged(store, job.getString("id"));
            load();
        });
    }

    private void changeSpeaker(Transcript.Turn turn) {
        List<Integer> speakers = transcript.speakers();
        speakers.add(0);
        speakers.add(transcript.newSpeaker());
        var titles = new ArrayList<String>();
        for (int speaker : speakers) titles.add(transcript.name(speaker));
        titles.set(titles.size() - 1, "Someone else (new speaker)");
        choose("Who says this?", titles, which -> correct(() ->
            transcript.corrections.setSpeaker(turn.positions(), speakers.get(which))));
    }

    private void editText(Transcript.Turn turn) {
        EditText field = field("Text", MULTILINE);
        field.setText(turn.text());
        new AlertDialog.Builder(this).setTitle(heading(turn)).setView(field).setNegativeButton("Cancel", null)
            .setPositiveButton("Save", (d, b) -> correct(() -> setText(turn, field.getText().toString()))).show();
    }

    private void setText(Transcript.Turn turn, String text) throws JSONException {
        var current = new ArrayList<String>();
        for (Transcript.Word word : turn.words()) current.add(word.text());
        transcript.corrections.setText(turn.positions(), current, text);
    }

    private void chooseFilter() {
        if (transcript == null) return;
        var filters = new ArrayList<>(List.of(ALL, 0, UNCERTAIN));
        filters.addAll(transcript.speakers());
        var titles = new ArrayList<String>();
        for (int choice : filters) titles.add(filterName(choice));
        choose("Show", titles, which -> {
            filter = filters.get(which);
            showTurns();
        });
    }

    private String filterName(int choice) {
        return choice == ALL ? "Everything" : choice == UNCERTAIN ? "Uncertain or several at once" : transcript.name(choice);
    }

    private void askFind() {
        if (transcript == null) return;
        LinearLayout form = column(WHITE, 16);
        EditText find = field("Find", TEXT | UNCORRECTED), replacement = field("Replace with", TEXT | UNCORRECTED);
        add(form, find, 0);
        add(form, replacement, 8);
        new AlertDialog.Builder(this).setTitle("Find and replace").setView(form).setNegativeButton("Cancel", null)
            .setPositiveButton("Preview", (d, b) -> previewReplacing(find.getText().toString().trim(),
                replacement.getText().toString().trim())).show();
    }

    /** Whole words only, in any case, so that replacing "Ann" leaves "Anne" alone. */
    private void previewReplacing(String find, String replacement) {
        if (find.isEmpty()) return;
        Pattern pattern = Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(find) + "(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        var found = new ArrayList<Transcript.Turn>();
        var replaced = new ArrayList<String>();
        var previews = new ArrayList<String>();
        for (Transcript.Turn turn : transcript.turns()) {
            String after = pattern.matcher(turn.text()).replaceAll(Matcher.quoteReplacement(replacement));
            if (after.equals(turn.text())) continue;
            found.add(turn);
            replaced.add(after);
            previews.add(Transcript.timestamp(turn.start()) + "  " + after);
        }
        if (found.isEmpty()) {
            toast("“" + find + "” does not occur");
            return;
        }
        var ticked = new boolean[found.size()];
        java.util.Arrays.fill(ticked, true);
        new AlertDialog.Builder(this).setTitle("These turns would become")
            .setMultiChoiceItems(previews.toArray(new String[0]), ticked, (d, which, on) -> ticked[which] = on)
            .setNegativeButton("Cancel", null).setPositiveButton("Replace ticked", (d, b) -> correct(() -> {
                for (int i = 0; i < ticked.length; i++) if (ticked[i]) setText(found.get(i), replaced.get(i));
            })).show();
    }

    private void showBookmarks() throws IOException, JSONException {
        List<Bookmark> bookmarks = store.bookmarks(job);
        if (bookmarks.isEmpty()) {
            toast(job.has("recording") ? "No bookmarks" : "Bookmarks are made while recording in the app");
            return;
        }
        var titles = new ArrayList<String>();
        for (Bookmark bookmark : bookmarks) {
            titles.add(Transcript.timestamp(bookmark.seconds()) + "  " + bookmark.label());
        }
        choose("Bookmarks", titles, which -> {
            filter = ALL;
            goTo = bookmarks.get(which).seconds();
            showTurns();
            withPlayer(p -> p.play(bookmarks.get(which).seconds()));
        });
    }

    private void askExport() {
        if (transcript == null) return;
        LinearLayout form = column(WHITE, 16);
        var group = new RadioGroup(this);
        var formats = Exports.Format.values();
        for (int i = 0; i <= formats.length; i++) {
            var option = new RadioButton(this);
            option.setId(View.generateViewId());
            option.setText(i < formats.length ? formats[i].title : "Names and terms heard (Markdown)");
            option.setMinHeight(dp(48));
            group.addView(option);
        }
        group.check(group.getChildAt(0).getId());
        add(form, group, 0);
        CheckBox names = new CheckBox(this), times = new CheckBox(this);
        names.setText("Include speakers");
        times.setText("Include times (Markdown and plain text)");
        names.setChecked(true);
        times.setChecked(true);
        add(form, names, 8);
        add(form, times, 0);
        add(form, label("You choose where the file goes. Some places, such as cloud drives, send it on.",
            13, MUTED, false), 8);
        var scroll = new android.widget.ScrollView(this);
        scroll.addView(form);
        new AlertDialog.Builder(this).setTitle("Export").setView(scroll).setNegativeButton("Cancel", null)
            .setPositiveButton("Choose place", (d, b) -> attempt(() ->
                export(group.indexOfChild(group.findViewById(group.getCheckedRadioButtonId())), names.isChecked(), times.isChecked()))).show();
    }

    private void export(int choice, boolean names, boolean times) throws IOException, JSONException {
        String title = job.getString("name");
        boolean complete = "Complete".equals(job.optString("state"));
        List<Bookmark> bookmarks = store.bookmarks(job);
        boolean mentions = choice == Exports.Format.values().length;
        Exports.Format format = mentions ? Exports.Format.MARKDOWN : Exports.Format.values()[choice];
        exportText = mentions
            ? Mentions.markdown(title, complete, transcript, bookmarks, vocabulary())
            : Exports.export(format, transcript, bookmarks, new Exports.Options(title, complete, names, times));
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(format.mime)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE, Names.file(title) + "." + format.extension), EXPORT);
    }

    /** The session's terms, with the categories that its vocabulary lists give them now. */
    private Map<String, List<String>> vocabulary() throws IOException, JSONException {
        var text = new StringBuilder();
        Library library = Library.open(this);
        var lists = job.optJSONArray("vocabularyLists");
        for (int i = 0; library != null && lists != null && i < lists.length(); i++) {
            text.append(library.readList(lists.getString(i))).append('\n');
        }
        return Vocabulary.categories(text + "# Other terms\n" + job.optString("vocabulary"));
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT || result != RESULT_OK || data == null || data.getData() == null) return;
        if (exportText == null) { // Android ended the app while the file picker was open.
            toast("Please export again");
            return;
        }
        Uri target = data.getData();
        String text = exportText;
        exportText = null;
        inBackground(() -> {
            try (var out = getContentResolver().openOutputStream(target, "wt")) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        }, () -> toast("Finished exporting"));
    }
}
