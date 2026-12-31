package au.com.tablescribe.app;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Home screen: the selected session, a form for new ones and the way to everything else. */
public final class MainActivity extends ScreenActivity {
    private static final int PICK_AUDIO = 20, PICK_FOLDER = 50, PICK_SESSION = 60, SAVE_AUDIO = 70;
    private static final int MAX_PEOPLE = 30;

    private SessionStore store;
    private Library library;
    private String selectedId;

    private TextView status;
    private ProgressBar progress;
    private Button record, start, pause, read, speakers, more;
    private LinearLayout newSession;

    private String campaignId;
    private Uri pendingAudio;
    private String pendingName;
    /** Ticked vocabulary lists, or null to use the campaign's default. */
    private ArrayList<String> chosenLists;
    private String typedName = "", extraWords = "";
    /** As typed, or null to use the number that the campaign has. */
    private String people;
    private boolean identify = true, identifyOffered;
    private EditText nameField, wordsField, peopleField;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 900);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        if (state != null) {
            selectedId = state.getString("selected");
            campaignId = state.getString("campaign");
            String audio = state.getString("pendingAudio");
            if (audio != null) pendingAudio = Uri.parse(audio);
            pendingName = state.getString("pendingName");
            chosenLists = state.getStringArrayList("lists");
            typedName = state.getString("name", "");
            extraWords = state.getString("extraWords", "");
            people = state.getString("people");
            identify = state.getBoolean("identify", true);
        } else {
            protectEarlierSessions();
        }
        select(getIntent());
        if (selectedId == null && !store.list().isEmpty()) selectedId = store.list().get(0).optString("id");
        build();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    /** From a notification about a session. */
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        select(intent);
    }

    private void select(Intent intent) {
        String id = intent.getStringExtra("id");
        if (id == null) return;
        selectedId = id;
        if (status != null) status.requestRectangleOnScreen(new Rect(0, 0, 1, 1)); // It may be scrolled out of view.
    }

    /** Version 0.1.0 kept voice embeddings unencrypted. See {@link VoiceData#migrate}. */
    private void protectEarlierSessions() {
        inBackground(() -> {
            for (JSONObject job : store.list()) {
                new VoiceData(store.dir(job.getString("id")), VoiceCipher.ofDevice()).migrate();
            }
        }, () -> {});
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        rememberTyped();
        state.putString("selected", selectedId);
        state.putString("campaign", campaignId);
        if (pendingAudio != null) state.putString("pendingAudio", pendingAudio.toString());
        state.putString("pendingName", pendingName);
        state.putStringArrayList("lists", chosenLists);
        state.putString("name", typedName);
        state.putString("extraWords", extraWords);
        state.putString("people", people);
        state.putBoolean("identify", identify);
    }

    @Override protected void onResume() {
        super.onResume();
        showNewSession();
        handler.post(ticker);
    }

    @Override protected void onPause() {
        rememberTyped();
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    private void build() {
        LinearLayout page = page();
        add(page, label("TableScribe", 32, INK, true), 0);
        add(page, label("Records and transcribes your sessions, only on this phone", 16, MUTED, false), 0);

        LinearLayout session = column(WHITE, 16);
        add(page, session, 20);
        add(session, label("Selected session", 19, INK, true), 0);
        status = label("", 15, MUTED, false);
        add(session, status, 6);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        add(session, progress, 8);
        record = button("Open recording", true, () -> startActivity(RecorderActivity.intent(this, selectedId)));
        add(session, record, 14);
        start = button("Start / resume transcription", true, this::startSelected);
        add(session, start, 8);
        pause = button("Pause after current window", false, () -> TranscriptionService.pause(this));
        add(session, pause, 8);
        speakers = button("Speakers", false, () -> startActivity(SpeakersActivity.intent(this, selectedId)));
        read = button("Read and correct transcript", false, () ->
            startActivity(TranscriptActivity.intent(this, selectedId)));
        add(session, read, 8);
        add(session, speakers, 8);
        more = button("More…", false, () -> attempt(this::showMore));
        add(session, more, 8);

        newSession = column(WHITE, 16);
        add(page, newSession, 16);

        LinearLayout links = column(WHITE, 16);
        add(page, links, 16);
        add(links, label("Library", 19, INK, true), 0);
        add(links, button("Campaigns and sessions", false, () -> openScreen(CampaignsActivity.class)), 8);
        add(links, button("Search transcripts", false, () -> startActivity(new Intent(this, SearchActivity.class))), 8);
        add(links, button("Vocabulary lists", false, () -> openScreen(VocabularyActivity.class)), 8);
        add(links, button("Choose TableScribe folder", false, () ->
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER)), 8);
        add(links, button("Offline models", false, () -> startActivity(new Intent(this, ModelsActivity.class))), 8);
    }

    private void openScreen(Class<?> screen) {
        if (library == null) toast("Choose a TableScribe folder first");
        else startActivityForResult(new Intent(this, screen), PICK_SESSION);
    }

    private JSONObject selected() {
        if (selectedId == null) return null;
        try {
            return store.get(selectedId);
        } catch (IOException | JSONException deleted) {
            return null;
        }
    }

    private void refresh() {
        JSONObject job = selected();
        boolean running = job != null && selectedId.equals(TranscriptionService.runningId);
        boolean queued = job != null && TranscriptionService.queued(selectedId);
        Recording recording = null;
        try {
            if (job != null) recording = store.recording(job);
        } catch (IOException | JSONException missing) {
            // The state below then comes from the session alone.
        }
        boolean recorded = recording == null || recording.state() == Recording.State.FINISHED;
        String state = job == null ? "" : job.optString("state");
        boolean complete = state.equals("Complete");

        status.setText(job == null ? "No session selected" : describe(job, recording, running, queued));
        int percent = running ? TranscriptionService.liveProgress : job == null ? 0 : job.optInt("progress");
        progress.setIndeterminate(percent < 0);
        if (percent >= 0) progress.setProgress(percent);

        show(progress, job != null && recorded);
        show(record, !recorded);
        show(start, job != null && recorded && !running && !queued && !complete);
        start.setText(!store.ready() ? "Import the offline models first"
            : TranscriptionService.runningId != null ? "Transcribe after the current one"
            : state.equals("Ready") ? "Start transcription" : "Resume transcription");
        start.setEnabled(RecorderService.active == null);
        show(pause, running);
        show(read, job != null && JsonFile.exists(SessionStore.chunk(store.dir(selectedId), 0)));
        show(speakers, read.getVisibility() == View.VISIBLE);
        show(more, job != null);
        more.setEnabled(!running && !queued);
    }

    private static void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private static String describe(JSONObject job, Recording recording, boolean running, boolean queued) {
        var lines = new ArrayList<String>();
        lines.add(job.optString("name"));
        String state = job.optString("state");
        if (recording != null && recording.state() != Recording.State.FINISHED) {
            lines.add(switch (recording.state()) {
                case NEW -> "Not recorded yet";
                case RECORDING -> "Recording";
                case PAUSED -> "Recording paused";
                default -> "Recording interrupted. What was recorded is kept.";
            } + "  ·  " + Transcript.timestamp(recording.seconds()));
            return String.join("\n", lines);
        }
        if (running) state = TranscriptionService.liveStatus;
        else if (queued) state = "Waiting for the current transcription";
        else if (state.equals("Transcribing") || state.equals("Preparing audio")) state = "Interrupted. You can resume.";
        double seconds = recording != null ? recording.seconds() : job.optDouble("duration", 0);
        lines.add(state + (seconds > 0 ? "  ·  " + Transcript.timestamp(seconds) : ""));
        int people = SessionStore.people(job);
        if (people > 0) lines.add(people + (people == 1 ? " person" : " people"));
        String error = job.optString("error");
        if (!error.isEmpty()) lines.add(error);
        return String.join("\n", lines);
    }

    private void startSelected() {
        if (!store.ready()) {
            startActivity(new Intent(this, ModelsActivity.class));
        } else if (selectedId != null && RecorderService.active == null) {
            TranscriptionService.start(this, selectedId);
        }
    }

    private void showMore() throws IOException, JSONException {
        JSONObject job = store.get(selectedId);
        var titles = new ArrayList<String>();
        var actions = new ArrayList<Task>();
        titles.add("Transcribe again with other vocabulary");
        actions.add(() -> transcribeAgain(job));
        if (job.has("recording")) {
            titles.add("Save recording as a file");
            actions.add(() -> startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("audio/x-wav")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, Names.file(job.optString("name")) + ".wav"), SAVE_AUDIO));
        }
        if (VoiceData.exists(store.dir(selectedId))) {
            boolean identified = job.optBoolean("identify");
            titles.add(identified ? "Stop recognising enrolled voices" : "Recognise enrolled voices");
            actions.add(() -> {
                store.save(job.put("identify", !identified));
                groupAgain(job);
            });
            titles.add("Delete voice data");
            actions.add(() -> confirm("Delete voice data?", "The transcript and its speakers stay, but speakers "
                + "who sound alike can no longer be suggested, split or enrolled from this session.",
                "Delete", () -> attempt(() -> VoiceData.delete(store.dir(job.getString("id"))))));
        }
        titles.add("Delete session");
        actions.add(() -> confirmDelete(job));
        new AlertDialog.Builder(this).setTitle(job.optString("name"))
            .setItems(titles.toArray(new String[0]), (d, which) -> attempt(actions.get(which))).show();
    }

    private void groupAgain(JSONObject job) {
        var context = getApplicationContext();
        toast("Grouping speakers…");
        inBackground(() -> {
            TranscriptionService.groupSpeakers(context, store, job);
            Library.refresh(context, store, job);
        }, () -> toast("Finished grouping speakers"));
    }

    /** A typed number of people; 0 for nothing. */
    static int number(String typed) {
        int people = typed.trim().isEmpty() ? 0 : Integer.parseInt(typed.trim());
        if (people < 0 || people > MAX_PEOPLE) throw new IllegalArgumentException("Enter 0 to " + MAX_PEOPLE + " people");
        return people;
    }

    /** Makes a new session, so that the earlier transcript and its corrections stay as they are. */
    private void transcribeAgain(JSONObject job) throws Exception {
        if (library == null) throw new IOException("Choose a TableScribe folder first");
        List<String> lists = library.listNames();
        var ticked = new boolean[lists.size()];
        var used = strings(job.optJSONArray("vocabularyLists"));
        for (int i = 0; i < ticked.length; i++) ticked[i] = used.contains(lists.get(i));
        new AlertDialog.Builder(this).setTitle("Vocabulary lists for the new transcript")
            .setMultiChoiceItems(lists.toArray(new String[0]), ticked, (d, which, on) -> ticked[which] = on)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create session", (d, b) -> attempt(() -> {
                var chosen = new ArrayList<String>();
                for (int i = 0; i < ticked.length; i++) if (ticked[i]) chosen.add(lists.get(i));
                // Version 0.1.0 did not note which words were typed, so keep them all.
                String extra = job.optString("extraWords", job.optString("vocabulary"));
                JSONObject again = store.createAgain(job, job.getString("name") + " (again)",
                    vocabulary(job.optString("campaign"), chosen, extra));
                finishCreating(again.putOpt("campaign", job.opt("campaign"))
                    .put("identify", job.optBoolean("identify")).put("extraWords", extra), chosen);
            })).show();
    }

    private void confirmDelete(JSONObject job) {
        confirm("Delete session?", deletionMessage(job), "Delete", () -> attempt(() -> {
            if (job.getString("id").equals(TranscriptionService.runningId)) return;
            var context = getApplicationContext();
            inBackground(() -> Library.delete(context, store, job), () -> {
                selectedId = null;
                refresh();
                toast("Session deleted");
            });
        }));
    }

    static String deletionMessage(JSONObject job) {
        return "Deletes its transcript, corrections, voice data and files in your TableScribe folder. "
            + (job.has("recording")
                ? "The recording is deleted too, unless another session uses it. Save it as a file first if you want to keep it."
                : "The original audio file is not deleted.");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == PICK_SESSION) {
            select(data);
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        if (request == PICK_FOLDER) {
            attempt(() -> {
                Library.choose(this, uri);
                var library = Library.open(this);
                showNewSession();
                toast("Copying your sessions to the TableScribe folder…");
                inBackground(() -> library.adopt(store), () -> {
                    attempt(this::showNewSession);
                    toast("Finished copying to the TableScribe folder");
                });
            });
        } else if (request == PICK_AUDIO) {
            attempt(() -> {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                pendingAudio = uri;
                pendingName = displayName(uri);
                showNewSession();
            });
        } else if (request == SAVE_AUDIO) {
            String id = selectedId;
            toast("Saving the recording…");
            inBackground(() -> {
                try (var out = getContentResolver().openOutputStream(uri, "wt")) {
                    Wav.write(Recording.audio(store.recordingDir(store.get(id).getString("recording"))), out);
                }
            }, () -> toast("Finished saving"));
        }
    }

    private String displayName(Uri uri) {
        String[] columns = {OpenableColumns.DISPLAY_NAME};
        try (var cursor = getContentResolver().query(uri, columns, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        }
        return "Recording";
    }

    private void rememberTyped() {
        if (nameField != null) typedName = nameField.getText().toString();
        if (wordsField != null) extraWords = wordsField.getText().toString();
        if (peopleField != null) people = peopleField.getText().toString();
    }

    private void showNewSession() {
        rememberTyped();
        nameField = wordsField = peopleField = null;
        library = Library.open(this);
        newSession.removeAllViews();
        add(newSession, label("New session", 19, INK, true), 0);
        attempt(this::showSessionForm);
    }

    private void showSessionForm() throws IOException, JSONException {
        if (library == null) {
            add(newSession, label("Choose a TableScribe folder below, such as Documents/TableScribe, to keep "
                + "campaigns, vocabulary lists and transcripts. You can record without one.", 14, MUTED, false), 6);
        } else {
            showCampaign();
        }
        nameField = field("Session name (optional)", TEXT);
        nameField.setText(typedName);
        add(newSession, nameField, 8);
        if (library != null) showLists();
        wordsField = field("Extra words for this session only (optional)", MULTILINE | UNCORRECTED);
        wordsField.setText(extraWords);
        add(newSession, wordsField, 8);
        if (people == null) {
            people = "" + (library == null ? 0 : Library.people(library.campaigns().getJSONObject(campaignId)));
        }
        peopleField = field("Number of people", InputType.TYPE_CLASS_NUMBER);
        peopleField.setText(people);
        add(newSession, label("Number of people there, with the Dungeon Master (0 = not known)", 14, MUTED, false), 8);
        add(newSession, peopleField, 0);
        showIdentify();
        add(newSession, button("Record a new session", true, () -> createSession(null)), 16);
        add(newSession, button(pendingAudio == null ? "Use an audio file…" : "Use another audio file…", false, () ->
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*")
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK_AUDIO)), 8);
        if (pendingAudio != null) {
            add(newSession, button("Create session from " + pendingName, true, () -> createSession(pendingAudio)), 8);
        }
    }

    private void showCampaign() throws IOException, JSONException {
        JSONObject campaigns = library.campaigns();
        var ids = new ArrayList<String>();
        campaigns.keys().forEachRemaining(ids::add);
        ids.removeIf(id -> campaigns.optJSONObject(id).optBoolean("archived"));
        if (ids.isEmpty()) throw new IOException("Every campaign is archived. Create one, or bring one back.");
        if (!ids.contains(campaignId)) {
            campaignId = ids.get(0);
            chosenLists = null;
            people = null;
        }
        String[] names = ids.stream().map(id -> campaigns.optJSONObject(id).optString("name", id)).toArray(String[]::new);
        add(newSession, button("Campaign: " + names[ids.indexOf(campaignId)], false, () ->
            new AlertDialog.Builder(this).setTitle("Campaign").setItems(names, (d, which) -> {
                campaignId = ids.get(which);
                chosenLists = null;
                peopleField = null;
                people = null;
                showNewSession();
            }).show()), 8);
    }

    private void showLists() throws IOException {
        List<String> lists = library.listNames();
        if (chosenLists == null) chosenLists = defaultLists(lists);
        chosenLists.retainAll(lists);
        add(newSession, label("Vocabulary lists", 15, INK, true), 8);
        if (lists.isEmpty()) {
            add(newSession, label("None yet. Add one under Vocabulary lists.", 14, MUTED, false), 0);
        }
        for (String list : lists) {
            add(newSession, tick(list, chosenLists.contains(list), on -> {
                if (on) chosenLists.add(list);
                else chosenLists.remove(list);
            }), 0);
        }
    }

    private void showIdentify() {
        identifyOffered = false;
        try {
            if (campaignId == null || EnrolledVoices.open(this).people(campaignId).isEmpty()) return;
        } catch (Exception unreadable) {
            return; // The campaign's enrolled voices screen explains the problem.
        }
        identifyOffered = true;
        add(newSession, tick("Recognise this campaign's enrolled voices", identify, on -> identify = on), 8);
    }

    private CheckBox tick(String text, boolean on, java.util.function.Consumer<Boolean> changed) {
        var box = new CheckBox(this);
        box.setText(text);
        box.setTextColor(INK);
        box.setMinHeight(dp(48));
        box.setChecked(on);
        box.setOnCheckedChangeListener((view, checked) -> changed.accept(checked));
        return box;
    }

    /** The lists used by the campaign's latest session, or else the only list there is. */
    private ArrayList<String> defaultLists(List<String> lists) {
        for (JSONObject job : store.list()) {
            if (!campaignId.equals(job.optString("campaign")) || !job.has("vocabularyLists")) continue;
            return strings(job.optJSONArray("vocabularyLists"));
        }
        return new ArrayList<>(lists.size() == 1 ? lists : List.of());
    }

    private static ArrayList<String> strings(JSONArray array) {
        var out = new ArrayList<String>();
        for (int i = 0; array != null && i < array.length(); i++) out.add(array.optString(i));
        return out;
    }

    /** TinyASR takes a limited number of terms, so the most specific ones come first. */
    private String vocabulary(String campaign, List<String> lists, String extra) throws IOException, JSONException {
        var texts = new ArrayList<>(List.of(extra));
        if (library != null) {
            JSONObject details = library.campaigns().optJSONObject(campaign);
            if (details != null) texts.addAll(Library.characterNames(details));
            for (String list : lists) texts.add(library.readList(list));
        }
        return Vocabulary.combine(texts);
    }

    /** @param audio an audio file, or null to record */
    private void createSession(Uri audio) {
        attempt(() -> {
            rememberTyped();
            if (audio == null && RecorderService.active != null) throw new IOException("Finish the other recording first");
            int people = number(this.people);
            List<String> lists = chosenLists == null ? List.of() : chosenLists;
            String words = vocabulary(campaignId, lists, extraWords);
            String name = typedName.trim();
            if (name.isEmpty()) {
                name = audio != null ? pendingName : "Session " + DateFormat.getDateInstance().format(new Date());
            }
            JSONObject job = audio == null ? store.createWithRecording(name, words, people)
                : store.create(audio, name, words, people);
            if (library != null) job.put("campaign", campaignId);
            pendingAudio = null;
            pendingName = null;
            finishCreating(job.put("identify", identifyOffered && identify).put("extraWords", extraWords), lists);
            if (audio == null) startActivity(RecorderActivity.intent(this, selectedId));
        });
    }

    private void finishCreating(JSONObject job, List<String> lists) throws IOException, JSONException {
        store.save(job.put("vocabularyLists", new JSONArray(lists)));
        selectedId = job.getString("id");
        int terms = Vocabulary.terms(job.getString("vocabulary")).size();
        if (terms > Vocabulary.MAX_TERMS) {
            toast("Only the first " + Vocabulary.MAX_TERMS + " of " + terms + " vocabulary terms will be used");
        }
        nameField.setText("");
        wordsField.setText("");
        peopleField = null;
        people = null;
        chosenLists = null;
        showNewSession();
        refresh();
        // A problem with the folder is shown, but must not stand in the way of recording.
        var context = getApplicationContext();
        inBackground(() -> Library.refresh(context, store, job), () -> {});
    }
}
