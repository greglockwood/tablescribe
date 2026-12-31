package au.com.tablescribe.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * People who agreed that TableScribe may recognise their voice in later sessions of one campaign.
 *
 * Everything, names included, is in one app-private file sealed by {@link VoiceCipher}. It holds
 * voice embeddings, not audio. It is only changed by the user, on {@link VoicesActivity}, and is
 * never published, exported or backed up.
 */
final class EnrolledVoices {
    /** A speaker sounds like a person from this similarity on (docs/EVALUATION.md). */
    static final double MATCH = 0.60;
    /** ... provided that nobody else enrolled is nearly as similar. */
    static final double LEAD = 0.08;
    private static final String LABEL = "enrolled-voices";

    /**
     * {@code model} is the SHA-256 of the embedding model: other models' vectors mean nothing.
     * {@code character} tells a voice put on for a character from the person's own. One sample
     * never covers both, because they can differ as much as two people.
     */
    record Sample(String model, boolean character, double seconds, long recorded, float[] vector) {}

    record Person(String id, String campaign, String name, boolean enabled, long consented, List<Sample> samples) {
        Person withName(String name) {
            return new Person(id, campaign, name, enabled, consented, samples);
        }

        Person withEnabled(boolean enabled) {
            return new Person(id, campaign, name, enabled, consented, samples);
        }

        Person withSamples(List<Sample> samples) {
            return new Person(id, campaign, name, enabled, consented, samples);
        }
    }

    private final File file;
    private final VoiceCipher cipher;
    private final List<Person> people = new ArrayList<>();

    EnrolledVoices(File file, VoiceCipher cipher) throws IOException, JSONException, GeneralSecurityException {
        this.file = file;
        this.cipher = cipher;
        if (!JsonFile.exists(file)) return;
        var json = new JSONArray(new String(cipher.open(JsonFile.readBytes(file), LABEL), StandardCharsets.UTF_8));
        for (int i = 0; i < json.length(); i++) people.add(person(json.getJSONObject(i)));
    }

    /** Fails if the file is damaged or its key is gone; then only {@link #forget} helps. */
    static EnrolledVoices open(Context context) throws IOException, JSONException, GeneralSecurityException {
        return new EnrolledVoices(file(context), VoiceCipher.ofDevice());
    }

    /** Deletes everyone's voice. */
    static void forget(Context context) throws IOException {
        if (file(context).exists() && !file(context).delete()) throw new IOException("Could not delete voices");
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "enrolled-voices.sealed");
    }

    List<Person> people(String campaign) {
        var out = new ArrayList<Person>();
        for (Person person : people) if (person.campaign().equals(campaign)) out.add(person);
        return out;
    }

    /** Adds a person, or replaces the one with the same id. */
    void save(Person person) throws IOException, JSONException, GeneralSecurityException {
        int at = index(person.id());
        if (at < 0) people.add(person);
        else people.set(at, person);
        write();
    }

    /** Deletes a person's name and voice from this file. Names in transcripts are text and stay. */
    void delete(String id) throws IOException, JSONException, GeneralSecurityException {
        people.remove(index(id));
        write();
    }

    private int index(String id) {
        for (int i = 0; i < people.size(); i++) if (people.get(i).id().equals(id)) return i;
        return -1;
    }

    /**
     * Finds who the speakers of a session sound like, by the most similar sample of each person.
     * Several speakers can be the same person: one in their own voice and one as their character.
     * Speakers without a clear match are left out, whether or not anyone was expected to speak.
     * People who are disabled, or whose samples were made with another model, are not considered.
     */
    static Map<Integer, Speakers.Match> match(Map<Integer, float[]> speakers, List<Person> people, String model) {
        var matches = new HashMap<Integer, Speakers.Match>();
        speakers.forEach((speaker, voice) -> {
            String name = null;
            double best = -1, second = -1;
            for (Person person : people) {
                double similarity = similarity(voice, person, model);
                if (similarity > best) {
                    second = best;
                    best = similarity;
                    name = person.name();
                } else {
                    second = Math.max(second, similarity);
                }
            }
            if (best >= MATCH && best - second >= LEAD) matches.put(speaker, new Speakers.Match(name, best));
        });
        return matches;
    }

    private static double similarity(float[] voice, Person person, String model) {
        double best = -1;
        for (Sample sample : person.samples()) {
            if (!person.enabled() || !sample.model().equals(model) || sample.vector().length != voice.length) continue;
            best = Math.max(best, SpeakerGrouping.cosine(voice, SpeakerGrouping.normalised(sample.vector())));
        }
        return best;
    }

    private void write() throws IOException, JSONException, GeneralSecurityException {
        var json = new JSONArray();
        for (Person person : people) json.put(json(person));
        JsonFile.writeBytes(file, cipher.seal(json.toString().getBytes(StandardCharsets.UTF_8), LABEL));
    }

    private static JSONObject json(Person person) throws JSONException {
        var samples = new JSONArray();
        for (Sample sample : person.samples()) {
            var vector = new JSONArray();
            for (float x : sample.vector()) vector.put((double) x);
            samples.put(new JSONObject().put("model", sample.model()).put("character", sample.character()).put("seconds", sample.seconds())
                .put("recorded", sample.recorded()).put("vector", vector));
        }
        return new JSONObject().put("id", person.id()).put("campaign", person.campaign())
            .put("name", person.name()).put("enabled", person.enabled())
            .put("consented", person.consented()).put("samples", samples);
    }

    private static Person person(JSONObject json) throws JSONException {
        var samples = new ArrayList<Sample>();
        JSONArray array = json.getJSONArray("samples");
        for (int i = 0; i < array.length(); i++) {
            JSONObject sample = array.getJSONObject(i);
            JSONArray values = sample.getJSONArray("vector");
            var vector = new float[values.length()];
            for (int k = 0; k < vector.length; k++) vector[k] = (float) values.getDouble(k);
            samples.add(new Sample(sample.getString("model"), sample.getBoolean("character"), sample.getDouble("seconds"),
                sample.getLong("recorded"), vector));
        }
        return new Person(json.getString("id"), json.getString("campaign"), json.getString("name"),
            json.getBoolean("enabled"), json.getLong("consented"), samples);
    }
}
