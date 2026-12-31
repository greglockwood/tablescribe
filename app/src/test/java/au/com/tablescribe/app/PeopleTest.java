package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import au.com.tablescribe.app.People.Member;
import au.com.tablescribe.app.People.Speaker;

public class PeopleTest {
    /** Voices that have nothing in common. */
    private static final float[] ANNA = {1, 0, 0, 0}, BEN = {0, 1, 0, 0}, CLEO = {0, 0, 1, 0}, GOBLIN = {0, 0, 0, 1};
    /** Resembles Anna, but not clearly. */
    private static final float[] MAYBE_ANNA = {0.45f, 0, 0.1f, 0.88f};

    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static Speaker speaker(int number, int words, float[]... voices) {
        return named(number, null, words, voices);
    }

    private static Speaker named(int number, String name, int words, float[]... voices) {
        var sounds = new ArrayList<People.Sound>();
        for (float[] voice : voices) sounds.add(new People.Sound(SpeakerGrouping.normalised(voice), words / 2.0));
        return new Speaker(number, name, words, sounds);
    }

    /** The groups as sets of speaker numbers, in order. */
    private static List<Set<Integer>> suggest(int people, Set<Set<Integer>> apart, Speaker... speakers) {
        var groups = new ArrayList<Set<Integer>>();
        for (var group : People.suggest(List.of(speakers), people, apart)) {
            groups.add(Set.copyOf(group.stream().map(Member::speaker).toList()));
        }
        return groups;
    }

    @Test public void speakersWhoSoundAlikeAreTogether() {
        assertEquals(List.of(Set.of(1, 3), Set.of(2)), suggest(0, Set.of(),
            speaker(1, 500, ANNA), speaker(2, 400, BEN), speaker(3, 300, ANNA)));
    }

    @Test public void groupStartsWithWhoeverSaysMost() {
        var groups = People.suggest(List.of(speaker(1, 100, ANNA), speaker(2, 900, ANNA)), 0, Set.of());
        assertEquals(List.of(new Member(2, true), new Member(1, true)), groups.get(0));
    }

    @Test public void neverFewerGroupsThanPeople() {
        Speaker[] speakers = {speaker(1, 500, ANNA), speaker(2, 400, BEN), speaker(3, 300, ANNA)};
        assertEquals(3, suggest(3, Set.of(), speakers).size());
        assertEquals(2, suggest(2, Set.of(), speakers).size());
    }

    @Test public void differentVoicesAreNotForcedTogether() {
        assertEquals("one of them may be a character's voice", 3, suggest(2, Set.of(),
            speaker(1, 500, ANNA), speaker(2, 400, BEN), speaker(3, 300, GOBLIN)).size());
    }

    @Test public void briefVoiceJoinsWhomItResemblesButIsLessSure() {
        var groups = People.suggest(List.of(speaker(1, 900, ANNA), speaker(2, 900, BEN),
            speaker(3, 4, MAYBE_ANNA)), 2, Set.of());
        assertTrue(groups.contains(List.of(new Member(1, true), new Member(3, false))));
    }

    @Test public void briefVoiceLikeNobodyStaysAlone() {
        assertEquals(List.of(Set.of(1), Set.of(2)), suggest(1, Set.of(), speaker(1, 900, ANNA), speaker(2, 4, GOBLIN)));
    }

    @Test public void bothVoicesOfAPersonCount() {
        // Speaker 1 is Anna, whose goblin voice the user has merged into her.
        assertEquals(List.of(Set.of(1, 2, 3)), suggest(0, Set.of(),
            speaker(1, 900, ANNA, GOBLIN), speaker(2, 300, GOBLIN), speaker(3, 200, ANNA)));
    }

    @Test public void namesDecideOverVoices() {
        assertEquals(List.of(Set.of(1, 2), Set.of(3)), suggest(0, Set.of(), named(1, "Anna", 500, ANNA),
            named(2, "anna", 400, GOBLIN), named(3, "Ben", 300, ANNA)));
    }

    @Test public void speakersKeptApartAreNotSuggestedAgain() {
        assertEquals(2, suggest(0, Set.of(Set.of(1, 2)), speaker(1, 500, ANNA), speaker(2, 400, ANNA)).size());
        assertEquals("nor by way of a third", 2, suggest(0, Set.of(Set.of(1, 2)),
            speaker(1, 500, ANNA), speaker(2, 400, ANNA), speaker(3, 300, ANNA)).size());
    }

    @Test public void withoutVoiceDataOnlyNamesCount() {
        assertEquals(List.of(Set.of(1, 3), Set.of(2)), suggest(2, Set.of(),
            named(1, "Anna", 500), speaker(2, 400), named(3, "Anna", 300)));
    }

    @Test public void countsOnlyThoseWhoSaySomething() {
        var groups = People.suggest(List.of(speaker(1, 900, ANNA), speaker(2, 800, BEN), speaker(3, 3, CLEO)), 0, Set.of());
        assertEquals(3, groups.size());
        assertEquals(2, People.count(groups, Map.of(0, 100, 1, 900, 2, 800, 3, 3)));
    }

    /** All that version 0.1.0 left is an average voice for each number. */
    @Test public void worksOnASessionOfVersion010() throws Exception {
        var centroids = new org.json.JSONArray();
        float[][] vectors = {ANNA, BEN, ANNA};
        for (int i = 0; i < vectors.length; i++) {
            var vector = new org.json.JSONArray();
            for (float x : vectors[i]) vector.put((double) x);
            centroids.put(new org.json.JSONObject().put("id", i + 1).put("count", 3 - i).put("vector", vector));
        }
        var words = new org.json.JSONArray();
        for (int i = 0; i < 12; i++) {
            words.put(new org.json.JSONObject().put("text", "word").put("start", i * 3).put("end", i * 3 + 1)
                .put("speaker", i < 6 ? 1 : i < 10 ? 2 : 3).put("overlap", false).put("join", false));
        }
        JsonFile.write(SessionStore.chunk(folder.getRoot(), 0),
            new org.json.JSONObject().put("index", 0).put("centroids", centroids).put("words", words));
        var key = javax.crypto.KeyGenerator.getInstance("AES").generateKey();
        var data = new VoiceData(folder.getRoot(), new VoiceCipher(key));
        data.migrate();

        var transcript = Transcript.read(folder.getRoot());
        assertTrue(transcript.hasEarlierSpeakers());
        var groups = People.suggest(transcript, data.read(), 2);

        assertEquals(2, groups.size());
        assertEquals(List.of(1, 3), groups.get(0).stream().map(Member::speaker).toList());
        assertFalse("nothing is changed until the user confirms", transcript.corrections.hasMerged(1));
    }
}
