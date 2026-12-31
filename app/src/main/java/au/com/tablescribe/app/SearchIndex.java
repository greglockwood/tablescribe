package au.com.tablescribe.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Full-text index of all transcripts, in an app-private database. It only holds copies: it can be
 * deleted and is then built again from the sessions. A session's entries go when it is deleted.
 */
final class SearchIndex extends SQLiteOpenHelper {
    /** {@code excerpt} has the words found between [ and ]. */
    record Hit(String session, double start, String speaker, String excerpt) {}

    private static final int MAX_HITS = 200;

    SearchIndex(Context context) {
        super(context, "search.db", null, 1);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        // Overwrite deleted text in the file rather than only marking its space as free.
        try (Cursor result = db.rawQuery("PRAGMA secure_delete = ON", null)) {
            result.moveToFirst();
        }
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE VIRTUAL TABLE turns USING fts4(session, campaign, speaker, start, text, "
            + "notindexed=session, notindexed=campaign, notindexed=speaker, notindexed=start, "
            + "tokenize=unicode61)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        db.execSQL("DROP TABLE turns");
        onCreate(db);
    }

    /** Replaces what is indexed for a session. */
    void update(SessionStore store, JSONObject job) throws IOException, JSONException {
        Transcript transcript = Transcript.read(store.dir(job.getString("id")));
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("turns", "session = ?", new String[] {job.getString("id")});
            for (Transcript.Turn turn : transcript.turns()) {
                var row = new ContentValues();
                row.put("session", job.getString("id"));
                row.put("campaign", job.optString("campaign"));
                row.put("speaker", transcript.name(turn.speaker()));
                row.put("start", turn.start());
                row.put("text", turn.text());
                db.insertOrThrow("turns", null, row);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void remove(String session) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("turns", "session = ?", new String[] {session});
        // Merging the index drops the deleted words from it too.
        db.execSQL("INSERT INTO turns(turns) VALUES('optimize')");
    }

    Set<String> sessions() {
        return distinct("session");
    }

    Set<String> speakers() {
        return distinct("speaker");
    }

    private Set<String> distinct(String column) {
        var out = new HashSet<String>();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT DISTINCT " + column + " FROM turns", null)) {
            while (rows.moveToNext()) out.add(rows.getString(0));
        }
        return out;
    }

    /**
     * Turns that have all the words typed, or words starting with them. The filters may be null.
     */
    List<Hit> search(String typed, String campaign, String session, String speaker) {
        String query = query(typed);
        var hits = new ArrayList<Hit>();
        if (query.isEmpty()) return hits;
        var where = new StringBuilder("turns MATCH ?");
        var arguments = new ArrayList<>(List.of(query));
        String[][] filters = {{"campaign", campaign}, {"session", session}, {"speaker", speaker}};
        for (String[] filter : filters) {
            if (filter[1] == null) continue;
            where.append(" AND ").append(filter[0]).append(" = ?");
            arguments.add(filter[1]);
        }
        try (Cursor rows = getReadableDatabase().rawQuery(
                "SELECT session, start, speaker, snippet(turns, '[', ']', '…', 4, 24) FROM turns WHERE " + where
                    + " LIMIT " + MAX_HITS, arguments.toArray(new String[0]))) {
            while (rows.moveToNext()) {
                hits.add(new Hit(rows.getString(0), rows.getDouble(1), rows.getString(2), rows.getString(3)));
            }
        }
        return hits;
    }

    /** Quotes each word, so that nothing typed is taken for query syntax. */
    static String query(String typed) {
        var query = new StringBuilder();
        for (String word : typed.split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) query.append(query.length() > 0 ? " " : "").append('"').append(word).append("*\"");
        }
        return query.toString();
    }
}
