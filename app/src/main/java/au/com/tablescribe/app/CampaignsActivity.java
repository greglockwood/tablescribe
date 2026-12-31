package au.com.tablescribe.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Maintains campaigns and their sessions. Choosing "Open" on a session returns its id to the
 * main screen. An open campaign is saved whenever you leave it.
 */
public final class CampaignsActivity extends ScreenActivity {
    private SessionStore store;
    private Library library;
    private String open;
    private EditText name, description, players, characters;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        library = Library.open(this);
        if (library == null) {
            finish();
            return;
        }
        if (state != null) open = state.getString("open");
        show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("open", open);
    }

    @Override protected void onPause() {
        save();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (open == null) {
            super.onBackPressed();
        } else {
            save();
            open = null;
            show();
        }
    }

    private void show() {
        name = null;
        attempt(() -> {
            JSONObject campaigns = library.campaigns();
            if (open != null && campaigns.has(open)) showCampaign(campaigns);
            else showCampaigns(campaigns);
        });
    }

    private void showCampaigns(JSONObject campaigns) throws JSONException {
        open = null;
        LinearLayout page = page();
        add(page, label("Campaigns", 26, INK, true), 0);
        List<String> ids = ids(campaigns);
        ids.sort(Comparator.comparing(id -> campaigns.optJSONObject(id).optBoolean("archived")));
        for (String id : ids) {
            JSONObject campaign = campaigns.getJSONObject(id);
            String title = campaign.optString("name", id) + " · " + sessions(id).size() + " sessions"
                + (campaign.optBoolean("archived") ? " · archived" : "");
            add(page, button(title, false, () -> {
                open = id;
                show();
            }), 8);
        }
        add(page, button("New campaign", true, () -> ask("Campaign name", "", typed -> attempt(() -> {
            if (typed.isEmpty()) throw new IllegalArgumentException("Enter a campaign name");
            open = library.createCampaign(typed);
            show();
        }))), 16);

        // Sessions whose campaign was removed by hand stay reachable here.
        for (JSONObject job : store.list()) {
            if (!campaigns.has(job.optString("campaign"))) addSession(page, job);
        }
    }

    private void showCampaign(JSONObject campaigns) throws JSONException {
        JSONObject campaign = campaigns.getJSONObject(open);
        LinearLayout page = page();
        add(page, label("Campaign", 26, INK, true), 0);
        add(page, label("Folder: " + open, 13, MUTED, false), 0);
        name = field("Campaign name", TEXT);
        name.setText(campaign.optString("name"));
        add(page, name, 8);
        description = field("Details", MULTILINE);
        description.setText(campaign.optString("description"));
        add(page, description, 8);
        add(page, label("Players, one per line: Name - character - role. Leave out what does not apply. "
            + "For whoever runs the game: Name - Dungeon Master.", 14, MUTED, false), 12);
        players = field("Sam - Ireena - Player", MULTILINE | UNCORRECTED);
        players.setMinLines(4);
        players.setText(playerLines(campaign));
        add(page, players, 4);
        int people = Library.people(campaign);
        if (people > 0) {
            add(page, label("New sessions start with " + people + " people. If no players are entered, that is a "
                + "Dungeon Master and the characters below.", 14, MUTED, false), 4);
        }
        add(page, label("Characters, one per line: Name - details. The names of all characters are added "
            + "to the vocabulary of new sessions.", 14, MUTED, false), 12);
        characters = field("Ireena - Sister of the burgomaster", MULTILINE | UNCORRECTED);
        characters.setMinLines(4);
        characters.setText(characterLines(campaign));
        add(page, characters, 4);
        String id = open;
        add(page, button("Enrolled voices", false, () -> startActivity(VoicesActivity.forCampaign(this, id))), 12);
        boolean archived = campaign.optBoolean("archived");
        add(page, button(archived ? "Bring back from archive" : "Archive campaign", false,
            () -> archive(!archived)), 8);

        add(page, label("Sessions", 19, INK, true), 20);
        List<JSONObject> sessions = sessions(open);
        for (JSONObject job : sessions) addSession(page, job);
        if (sessions.isEmpty()) {
            add(page, label("No sessions yet", 14, MUTED, false), 4);
            if (campaigns.length() > 1) {
                add(page, button("Delete campaign", false, () ->
                    confirm("Delete campaign?", "It has no sessions. Its enrolled voices are deleted too.",
                        "Delete", () -> attempt(() -> {
                        forgetVoices(open);
                        library.removeCampaign(open);
                        open = null;
                        show();
                    }))), 16);
            }
        }
    }

    /** An archived campaign keeps everything but is not offered for new sessions. */
    private void archive(boolean archived) {
        save();
        attempt(() -> {
            JSONObject campaign = library.campaigns().getJSONObject(open);
            library.saveCampaign(open, campaign.put("archived", archived));
            show();
        });
    }

    private void forgetVoices(String campaign) throws Exception {
        EnrolledVoices voices = EnrolledVoices.open(this);
        for (EnrolledVoices.Person person : voices.people(campaign)) voices.delete(person.id());
    }

    private void addSession(LinearLayout page, JSONObject job) {
        String title = job.optString("name") + " · " + job.optString("state");
        add(page, button(title, false, () -> sessionMenu(job)), 6);
    }

    private void sessionMenu(JSONObject job) {
        String id = job.optString("id");
        boolean running = id.equals(TranscriptionService.runningId);
        // The transcription thread owns a running session's state, so it can only be opened.
        String[] actions = running
            ? new String[] {"Open"}
            : new String[] {"Open", "Rename", "Move to another campaign", "Delete"};
        new AlertDialog.Builder(this).setTitle(job.optString("name"))
            .setItems(actions, (d, which) -> {
                if (which == 0) {
                    setResult(RESULT_OK, new Intent().putExtra("id", id));
                    finish();
                } else if (which == 1) {
                    rename(job);
                } else if (which == 2) {
                    move(job);
                } else {
                    delete(job);
                }
            }).show();
    }

    private void rename(JSONObject job) {
        ask("Session name", job.optString("name"), typed -> attempt(() -> {
            if (typed.isEmpty()) return;
            save();
            store.save(job.put("name", typed));
            var context = getApplicationContext();
            inBackground(() -> Library.refresh(context, store, job), () -> attempt(this::show));
        }));
    }

    private void move(JSONObject job) {
        attempt(() -> {
            JSONObject campaigns = library.campaigns();
            List<String> ids = ids(campaigns);
            var names = new String[ids.size()];
            for (int i = 0; i < names.length; i++) {
                names[i] = campaigns.getJSONObject(ids.get(i)).optString("name", ids.get(i));
            }
            new AlertDialog.Builder(this).setTitle("Move to").setItems(names, (d, which) -> attempt(() -> {
                if (ids.get(which).equals(job.optString("campaign"))) return;
                save();
                var old = new JSONObject(job.toString());
                job.put("campaign", ids.get(which)).remove("folder");
                var context = getApplicationContext();
                inBackground(() -> {
                    Library.refresh(context, store, job);
                    library.unpublish(old);
                }, () -> attempt(this::show));
            })).show();
        });
    }

    private void delete(JSONObject job) {
        confirm("Delete session?", MainActivity.deletionMessage(job), "Delete", () -> attempt(() -> {
            save();
            var context = getApplicationContext();
            inBackground(() -> Library.delete(context, store, job), () -> attempt(this::show));
        }));
    }

    private void save() {
        if (name == null || open == null) return;
        attempt(() -> {
            JSONObject campaign = library.campaigns().optJSONObject(open);
            if (campaign == null) return;
            String before = campaign.toString();
            String title = name.getText().toString().trim();
            if (!title.isEmpty()) campaign.put("name", title);
            campaign.put("description", description.getText().toString().trim());
            campaign.put("players", parsePlayers(players.getText().toString()));
            campaign.put("characters", parseLines(characters.getText().toString(), "name", "details"));
            if (!campaign.toString().equals(before)) library.saveCampaign(open, campaign);
        });
    }

    private List<JSONObject> sessions(String campaign) {
        var out = store.list();
        out.removeIf(job -> !campaign.equals(job.optString("campaign")));
        return out;
    }

    private static List<String> ids(JSONObject campaigns) {
        var ids = new ArrayList<String>();
        campaigns.keys().forEachRemaining(ids::add);
        return ids;
    }

    private static String characterLines(JSONObject campaign) {
        return lines(campaign.optJSONArray("characters"), "name", "details");
    }

    static String playerLines(JSONObject campaign) {
        return lines(campaign.optJSONArray("players"), "name", "character", "role")
            .replace(" -  - Dungeon Master", " - Dungeon Master");
    }

    /** One line per entry, such as "Sam - Ireena - Player", without empty values at the end. */
    private static String lines(JSONArray entries, String... keys) {
        var lines = new StringBuilder();
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null) continue;
            var values = new ArrayList<String>();
            for (String key : keys) values.add(entry.optString(key));
            while (!values.isEmpty() && values.get(values.size() - 1).isEmpty()) values.remove(values.size() - 1);
            lines.append(String.join(" - ", values)).append('\n');
        }
        return lines.toString();
    }

    /** The reverse of {@link #playerLines}. A Dungeon Master needs no character. */
    static JSONArray parsePlayers(String text) throws JSONException {
        JSONArray players = parseLines(text, "name", "character", "role");
        for (int i = 0; i < players.length(); i++) {
            JSONObject player = players.getJSONObject(i);
            String character = player.getString("character");
            if (character.equalsIgnoreCase("Dungeon Master") || character.equalsIgnoreCase("DM")) {
                player.put("role", "Dungeon Master").put("character", "");
            }
        }
        return players;
    }

    /** The reverse of {@link #lines}. The last value may itself contain " - ". */
    private static JSONArray parseLines(String text, String... keys) throws JSONException {
        var entries = new JSONArray();
        for (String line : text.split("\n")) {
            if (line.trim().isEmpty()) continue;
            String[] values = line.split("\\s-(?=\\s|$)", keys.length); // "A - - C" has an empty value.
            var entry = new JSONObject();
            for (int i = 0; i < keys.length; i++) entry.put(keys[i], i < values.length ? values[i].trim() : "");
            entries.put(entry);
        }
        return entries;
    }
}
