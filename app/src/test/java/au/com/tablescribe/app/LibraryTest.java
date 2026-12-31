package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.ContextWrapper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import javax.crypto.KeyGenerator;

public class LibraryTest {
    /** Holds files in memory by path. */
    private static final class MemoryFolder implements Folder {
        final TreeMap<String, String> files = new TreeMap<>();

        @Override public String read(String path) {
            return files.get(path);
        }

        @Override public void write(String path, String text) {
            files.put(path, text);
        }

        @Override public List<String> list(String path) {
            var names = new ArrayList<String>();
            for (String file : files.keySet()) {
                if (!file.startsWith(path + "/")) continue;
                String name = file.substring(path.length() + 1).split("/")[0];
                if (!names.contains(name)) names.add(name);
            }
            return names;
        }

        @Override public void delete(String path) {
            files.keySet().removeIf(file -> file.equals(path) || file.startsWith(path + "/"));
        }
    }

    @Rule public final TemporaryFolder storage = new TemporaryFolder();
    private final MemoryFolder folder = new MemoryFolder();
    private final Library library = new Library(folder);

    @Test public void startsWithOneCampaign() throws Exception {
        assertEquals(1, library.campaigns().length());
        String id = library.createCampaign("Curse of Strahd");
        assertEquals("curse-of-strahd", id);
        assertEquals("Curse of Strahd", library.campaigns().getJSONObject(id).getString("name"));
    }

    @Test public void damagedCampaignsAreNeverReplaced() {
        folder.write("campaigns.json", "{ oops");
        assertThrows(JSONException.class, library::campaigns);
        assertThrows(JSONException.class, () -> library.createCampaign("New"));
        assertEquals("{ oops", folder.read("campaigns.json"));
    }

    @Test public void vocabularyListsAreTextFiles() throws Exception {
        library.saveList("places", "# Towns\nVallaki\nvallaki\n\nKrezk");
        library.saveList("NPCs", "Strahd");
        assertEquals(List.of("NPCs", "places"), library.listNames());
        assertEquals(List.of("Vallaki", "Krezk"), Vocabulary.terms(library.readList("places")));
        library.deleteList("places");
        assertEquals(List.of("NPCs"), library.listNames());
    }

    @Test public void namesOfPlayersAndCharacters() throws Exception {
        var campaign = new JSONObject()
            .put("players", new JSONArray()
                .put(new JSONObject().put("name", "Sam").put("character", "Ireena"))
                .put(new JSONObject().put("name", "Alex").put("character", "").put("role", "Dungeon Master")))
            .put("characters", new JSONArray().put(new JSONObject().put("name", "Strahd")).put("a hand edit"));
        assertEquals(List.of("Ireena", "Strahd"), Library.characterNames(campaign));
        assertEquals(List.of("Sam", "Alex"), Library.playerNames(campaign));
        assertEquals("campaigns of version 0.1.0 have no players", List.of(), Library.playerNames(new JSONObject()));
    }

    @Test public void numberOfPeopleIsADungeonMasterAndTheCharacters() throws Exception {
        var strahd = new JSONObject().put("name", "Strahd");
        var characters = new JSONArray().put(strahd).put(new JSONObject().put("name", "Ireena"));
        var sam = new JSONObject().put("name", "Sam").put("character", "Ireena");
        var alex = new JSONObject().put("name", "Alex").put("character", "").put("role", "Dungeon Master");

        assertEquals("nothing to go by", 0, Library.people(new JSONObject()));
        assertEquals(3, Library.people(new JSONObject().put("characters", characters)));
        assertEquals("with players, other characters do not count", 2,
            Library.people(new JSONObject().put("characters", characters).put("players", new JSONArray().put(sam))));
        assertEquals("the Dungeon Master is not counted twice", 2,
            Library.people(new JSONObject().put("players", new JSONArray().put(sam).put(alex))));
    }

    @Test public void dungeonMasterNeedsNoCharacter() throws Exception {
        for (String alex : List.of("Alex - Dungeon Master", "Alex - dm", "Alex - - Dungeon Master")) {
            JSONArray players = CampaignsActivity.parsePlayers("Sam - Ireena\n" + alex + "\nJo - Strahd - Player\n");
            var campaign = new JSONObject().put("players", players);
            assertEquals(alex, 3, Library.people(campaign));
            assertEquals(alex, List.of("Ireena", "Strahd"), Library.characterNames(campaign));
            assertEquals("Dungeon Master", players.getJSONObject(1).getString("role"));
            assertEquals("what is shown is read back unchanged", players.toString(),
                CampaignsActivity.parsePlayers(CampaignsActivity.playerLines(campaign)).toString());
        }
    }

    /** The folder may be synced to a cloud, so what is in it counts as given away. */
    @Test public void sessionInTheFolderGivesAwayNoVoicesOrAddresses() throws Exception {
        var store = new SessionStore(new ContextWrapper(null) {
            @Override public File getFilesDir() {
                return storage.getRoot();
            }
        });
        String id = "11111111-1111-1111-1111-111111111111";
        File dir = store.dir(id);
        assertTrue(dir.mkdirs());
        TestSession.conversation(dir);
        new VoiceData(dir, new VoiceCipher(KeyGenerator.getInstance("AES").generateKey())).write(0, TestSession.voices(0));
        var job = new JSONObject().put("id", id).put("uri", "content://drive/table-talk").put("name", "Session 1")
            .put("state", "Complete").put("created", 0).put("modelHashes", "asr.tzf:93d31b");
        store.save(job);

        library.publish(store, job);

        assertEquals(List.of("session.json", "transcript.json", "transcript.md"),
            folder.list("my-campaign/" + job.getString("folder")));
        String all = String.join("\n", folder.files.values());
        assertTrue(all, all.contains("Strahd"));
        for (String secret : List.of("content://", "drive", id, storage.getRoot().getPath(), "voice", "vector",
                "embedding", "centroid", "segment", "93d31b")) {
            assertFalse(secret, all.contains(secret));
        }
    }

    @Test public void searchTreatsTypedTextAsWords() {
        for (String typed : List.of("strahd OR *", "\"", "NEAR/2 -ireena", "(castle", "speaker:anna")) {
            String query = SearchIndex.query(typed);
            assertEquals(typed + " gives balanced quotes", 0, query.chars().filter(c -> c == '"').count() % 2);
        }
    }
}
