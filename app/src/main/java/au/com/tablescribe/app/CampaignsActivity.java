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
import java.util.List;

/**
 * Maintains campaigns and their sessions. Choosing "Open" on a session returns its id to the
 * main screen. An open campaign is saved whenever you leave it.
 */
public final class CampaignsActivity extends ScreenActivity {
    private SessionStore store;
    private Library library;
    private String open;
    private EditText name, description, characters;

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
        for (String id : ids(campaigns)) {
            String title = campaigns.getJSONObject(id).optString("name", id)
                + " · " + sessions(id).size() + " sessions";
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
        add(page, label("Characters, one per line: Name - details. Names are added to the "
            + "vocabulary of new sessions.", 14, MUTED, false), 12);
        characters = field("Ireena - Sister of the burgomaster", MULTILINE | UNCORRECTED);
        characters.setMinLines(4);
        characters.setText(characterLines(campaign));
        add(page, characters, 4);

        add(page, label("Sessions", 19, INK, true), 20);
        List<JSONObject> sessions = sessions(open);
        for (JSONObject job : sessions) addSession(page, job);
        if (sessions.isEmpty()) {
            add(page, label("No sessions yet", 14, MUTED, false), 4);
            if (campaigns.length() > 1) {
                add(page, button("Delete campaign", false, () ->
                    confirm("Delete campaign?", "It has no sessions.", "Delete", () -> attempt(() -> {
                        library.removeCampaign(open);
                        open = null;
                        show();
                    }))), 16);
            }
        }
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
            library.publish(store, job.put("name", typed));
            show();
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
                library.publish(store, job);
                library.unpublish(old);
                show();
            })).show();
        });
    }

    private void delete(JSONObject job) {
        confirm("Delete session?", "Deletes its transcript, voice embeddings, audio cache and files "
            + "in your TableScribe folder. The original recording is not deleted.", "Delete",
            () -> attempt(() -> {
                save();
                library.unpublish(job);
                store.delete(job.getString("id"));
                show();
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
            campaign.put("characters", parseCharacters(characters.getText().toString()));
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
        var lines = new StringBuilder();
        JSONArray array = campaign.optJSONArray("characters");
        for (int i = 0; array != null && i < array.length(); i++) {
            JSONObject character = array.optJSONObject(i);
            String details = character.optString("details");
            lines.append(character.optString("name"))
                .append(details.isEmpty() ? "" : " - " + details).append('\n');
        }
        return lines.toString();
    }

    private static JSONArray parseCharacters(String text) throws JSONException {
        var characters = new JSONArray();
        for (String line : text.split("\n")) {
            String[] parts = line.split(" - ", 2);
            if (parts[0].trim().isEmpty()) continue;
            characters.put(new JSONObject().put("name", parts[0].trim())
                .put("details", parts.length > 1 ? parts[1].trim() : ""));
        }
        return characters;
    }
}
