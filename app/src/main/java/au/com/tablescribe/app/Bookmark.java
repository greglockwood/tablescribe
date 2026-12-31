package au.com.tablescribe.app;

import org.json.JSONException;
import org.json.JSONObject;

/** A moment the user marked, in seconds from the start of the recording. The label may be empty. */
record Bookmark(double seconds, String label) {
    static Bookmark of(JSONObject json) throws JSONException {
        return new Bookmark(json.getDouble("seconds"), json.optString("label"));
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("seconds", seconds).put("label", label);
    }
}
