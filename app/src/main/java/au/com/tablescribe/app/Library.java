package au.com.tablescribe.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The browsable files: campaigns, vocabulary lists and a copy of each session's transcript.
 *
 * campaigns.json and the vocabulary lists live only here, so hand edits take effect. Session
 * files are copies of app-private state and are overwritten. Voice embeddings, the audio cache
 * and the recording's URI are never written here.
 */
final class Library {
    private static final String CAMPAIGNS = "campaigns.json";
    private static final String LISTS = "vocabulary";
    private static final String PREFERENCE = "libraryFolder";

    private final Folder folder;

    Library(Folder folder) {
        this.folder = folder;
    }

    /** The library in the folder the user picked, or null if none has been picked. */
    static Library open(Context context) {
        String uri = context.getSharedPreferences("library", Context.MODE_PRIVATE)
            .getString(PREFERENCE, null);
        if (uri == null) return null;
        return new Library(new SafFolder(context.getContentResolver(), Uri.parse(uri)));
    }

    static void choose(Context context, Uri tree) {
        context.getContentResolver().takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        context.getSharedPreferences("library", Context.MODE_PRIVATE)
            .edit().putString(PREFERENCE, tree.toString()).apply();
    }

    /**
     * Campaigns keyed by folder name, creating the default campaign if there are none.
     * An unreadable campaigns.json is reported, never replaced.
     */
    JSONObject campaigns() throws IOException, JSONException {
        String text = folder.read(CAMPAIGNS);
        if (text != null) return new JSONObject(text);
        var campaigns = new JSONObject().put("my-campaign", campaign("My campaign"));
        folder.write(CAMPAIGNS, campaigns.toString(2));
        return campaigns;
    }

    private static JSONObject campaign(String name) throws JSONException {
        return new JSONObject().put("name", name).put("description", "")
            .put("players", new JSONArray()).put("characters", new JSONArray());
    }

    String createCampaign(String name) throws IOException, JSONException {
        JSONObject campaigns = campaigns();
        var taken = new ArrayList<String>();
        campaigns.keys().forEachRemaining(taken::add);
        taken.add(LISTS);
        String id = Names.folder(name, taken);
        saveCampaign(id, campaign(name));
        return id;
    }

    void saveCampaign(String id, JSONObject campaign) throws IOException, JSONException {
        folder.write(CAMPAIGNS, campaigns().put(id, campaign).toString(2));
    }

    /** Only for a campaign without sessions; other files in its folder are left alone. */
    void removeCampaign(String id) throws IOException, JSONException {
        JSONObject campaigns = campaigns();
        campaigns.remove(id);
        folder.write(CAMPAIGNS, campaigns.toString(2));
    }

    /** The names of the characters, both the players' and others. */
    static List<String> characterNames(JSONObject campaign) {
        var names = values(campaign, "players", "character");
        names.addAll(values(campaign, "characters", "name"));
        return names;
    }

    /** The people at the table, such as for naming speakers. */
    static List<String> playerNames(JSONObject campaign) {
        return values(campaign, "players", "name");
    }

    /**
     * How many people play in a campaign: a Dungeon Master and one for each character. Once
     * players are entered, other characters are not counted. 0 if there is nothing to go by.
     */
    static int people(JSONObject campaign) {
        int players = playerNames(campaign).size();
        if (players > 0) return Math.max(players, 1 + values(campaign, "players", "character").size());
        int characters = values(campaign, "characters", "name").size();
        return characters == 0 ? 0 : 1 + characters;
    }

    private static List<String> values(JSONObject campaign, String list, String key) {
        var values = new ArrayList<String>();
        JSONArray array = campaign.optJSONArray(list);
        for (int i = 0; array != null && i < array.length(); i++) {
            JSONObject entry = array.optJSONObject(i); // Hand edits may have left something else.
            String value = entry == null ? "" : entry.optString(key).trim();
            if (!value.isEmpty()) values.add(value);
        }
        return values;
    }

    List<String> listNames() throws IOException {
        var names = new ArrayList<String>();
        for (String file : folder.list(LISTS)) {
            if (file.endsWith(".txt")) names.add(file.substring(0, file.length() - 4));
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    String readList(String name) throws IOException {
        String text = folder.read(listPath(name));
        return text == null ? "" : text;
    }

    /** Saves the list with one term per line, keeping its headings. */
    void saveList(String name, String text) throws IOException {
        folder.write(listPath(name), Vocabulary.tidy(text));
    }

    void deleteList(String name) throws IOException {
        folder.delete(listPath(name));
    }

    private static String listPath(String name) {
        return LISTS + "/" + name + ".txt";
    }

    /**
     * Brings the search index and, if there is one, the TableScribe folder up to date with a
     * session. Must not be called for a session that another thread is transcribing.
     */
    static void refresh(Context context, SessionStore store, JSONObject job) throws Exception {
        var library = open(context);
        if (library != null) library.publish(store, job);
        try (var index = new SearchIndex(context)) {
            index.update(store, job);
        }
    }

    /** Deletes a session everywhere: app-private data, search index and TableScribe folder. */
    static void delete(Context context, SessionStore store, JSONObject job) throws Exception {
        synchronized (Library.class) {
            var library = open(context);
            if (library != null) library.unpublish(job);
            store.delete(job.getString("id"));
        }
        try (var index = new SearchIndex(context)) {
            index.remove(job.getString("id"));
        }
    }

    /**
     * Writes the session's files into its campaign folder. A session without a campaign or
     * folder is given one, which is saved to private state.
     *
     * <p>Reads the whole transcript, so must not be called on the screen's thread.
     */
    void publish(SessionStore store, JSONObject job) throws Exception {
        synchronized (Library.class) {
            write(store, job);
        }
    }

    private void write(SessionStore store, JSONObject job) throws Exception {
        boolean placed = job.has("campaign") && job.has("folder");
        if (!job.has("campaign")) job.put("campaign", campaigns().keys().next());
        String campaign = job.getString("campaign");
        if (!job.has("folder")) {
            String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                .format(new Date(job.getLong("created")));
            job.put("folder", Names.folder(date + " " + job.getString("name"), folder.list(campaign)));
        }
        if (!placed) store.save(job);

        String path = campaign + "/" + job.getString("folder") + "/";
        var summary = new JSONObject();
        for (String key : new String[] {
                "name", "state", "created", "duration", "people",
                "vocabulary", "vocabularyVersion", "vocabularyLists"}) {
            summary.putOpt(key, job.opt(key));
        }
        folder.write(path + "session.json", summary.toString(2));

        Transcript transcript = Transcript.read(store.dir(job.getString("id")));
        if (transcript.words.isEmpty()) return;
        var bookmarks = store.bookmarks(job);
        var options = new Exports.Options(
            job.getString("name"), "Complete".equals(job.optString("state")), true, true);
        folder.write(path + "transcript.md",
            Exports.export(Exports.Format.MARKDOWN, transcript, bookmarks, options));
        folder.write(path + "transcript.json",
            Exports.export(Exports.Format.JSON, transcript, bookmarks, options));
    }

    /** Removes the session's files from its campaign folder. */
    void unpublish(JSONObject job) throws IOException {
        if (job.has("folder")) {
            folder.delete(job.optString("campaign") + "/" + job.optString("folder"));
        }
    }

    /**
     * Brings existing sessions into a newly picked folder. If there are no vocabulary lists yet,
     * the words already typed into sessions become the first one.
     */
    void adopt(SessionStore store) throws Exception {
        List<JSONObject> jobs = store.list();
        var typed = new ArrayList<String>();
        for (JSONObject job : jobs) typed.add(job.optString("vocabulary"));
        String words = Vocabulary.combine(typed);
        if (listNames().isEmpty() && !words.isEmpty()) saveList("My words", words);
        // Publishing is slow, so it comes after the list, which a new session needs.
        for (JSONObject job : jobs) {
            if (!job.getString("id").equals(TranscriptionService.runningId)) publish(store, job);
        }
    }
}
