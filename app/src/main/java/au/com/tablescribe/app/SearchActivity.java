package au.com.tablescribe.app;

import android.os.Bundle;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Searches the transcripts of all sessions. Choosing a result opens the transcript there. */
public final class SearchActivity extends ScreenActivity {
    private SessionStore store;
    private SearchIndex index;
    private EditText words;
    private LinearLayout filters, results;
    private final Map<String, JSONObject> sessions = new HashMap<>();
    /** Chosen filters, or null for everything. */
    private String campaign, session, speaker;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        index = new SearchIndex(this);
        if (state != null) {
            campaign = state.getString("campaign");
            session = state.getString("session");
            speaker = state.getString("speaker");
        }
        LinearLayout page = page();
        add(page, label("Search transcripts", 26, INK, true), 0);
        words = field("Names, places or other words", TEXT | UNCORRECTED);
        words.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        words.setOnEditorActionListener((view, action, event) -> {
            search();
            return true;
        });
        add(page, words, 8);
        filters = new LinearLayout(this);
        filters.setOrientation(LinearLayout.VERTICAL);
        add(page, filters, 4);
        add(page, button("Search", true, this::search), 8);
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        add(page, results, 12);
        prepare();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("campaign", campaign);
        state.putString("session", session);
        state.putString("speaker", speaker);
    }

    @Override protected void onDestroy() {
        index.close();
        super.onDestroy();
    }

    /** Adds sessions from before there was an index. */
    private void prepare() {
        for (JSONObject job : store.list()) sessions.put(job.optString("id"), job);
        showFilters();
        inBackground(() -> {
            var indexed = index.sessions();
            for (JSONObject job : sessions.values()) {
                if (!indexed.contains(job.optString("id"))) index.update(store, job);
            }
        }, () -> {
            if (words.length() > 0) search();
        });
    }

    private void showFilters() {
        filters.removeAllViews();
        Map<String, String> campaigns = campaigns();
        add(filters, button("Campaign: " + (campaign == null ? "all" : campaigns.getOrDefault(campaign, campaign)),
            false, () -> pick("Campaign", campaigns, chosen -> {
                campaign = chosen;
                session = null;
            })), 4);
        var names = new TreeMap<String, String>();
        sessions.forEach((id, job) -> {
            if (campaign == null || campaign.equals(job.optString("campaign"))) names.put(id, job.optString("name"));
        });
        add(filters, button("Session: " + (session == null ? "all" : names.getOrDefault(session, session)),
            false, () -> pick("Session", names, chosen -> session = chosen)), 4);
        add(filters, button("Speaker: " + (speaker == null ? "all" : speaker), false, () -> {
            var speakers = new TreeMap<String, String>();
            for (String name : index.speakers()) speakers.put(name, name);
            pick("Speaker", speakers, chosen -> speaker = chosen);
        }), 4);
    }

    private Map<String, String> campaigns() {
        var names = new TreeMap<String, String>();
        attempt(() -> {
            Library library = Library.open(this);
            if (library == null) return;
            JSONObject campaigns = library.campaigns();
            campaigns.keys().forEachRemaining(id -> names.put(id, campaigns.optJSONObject(id).optString("name", id)));
        });
        return names;
    }

    private void pick(String title, Map<String, String> names, java.util.function.Consumer<String> then) {
        var ids = new ArrayList<>(names.keySet());
        var choices = new ArrayList<>(List.of("All"));
        choices.addAll(names.values());
        choose(title, choices, which -> {
            then.accept(which == 0 ? null : ids.get(which - 1));
            showFilters();
            if (words.length() > 0) search();
        });
    }

    private void search() {
        String typed = words.getText().toString();
        var hits = new ArrayList<SearchIndex.Hit>();
        inBackground(() -> hits.addAll(index.search(typed, campaign, session, speaker)), () -> {
            results.removeAllViews();
            add(results, label(hits.isEmpty() ? "Nothing found" : hits.size() == 1 ? "1 result" : hits.size() + " results", 15, INK, true), 0);
            for (SearchIndex.Hit hit : hits) {
                JSONObject job = sessions.get(hit.session());
                if (job == null) continue;
                String text = job.optString("name") + " · " + Transcript.timestamp(hit.start()) + " · "
                    + hit.speaker() + "\n" + hit.excerpt();
                add(results, button(text, false, () ->
                    startActivity(TranscriptActivity.intent(this, hit.session(), hit.start()))), 6);
            }
        });
    }
}
