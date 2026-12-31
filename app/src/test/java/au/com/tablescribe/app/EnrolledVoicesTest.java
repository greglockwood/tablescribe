package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Map;

import javax.crypto.KeyGenerator;

import au.com.tablescribe.app.EnrolledVoices.Person;
import au.com.tablescribe.app.EnrolledVoices.Sample;

public class EnrolledVoicesTest {
    private static final String MODEL = "model a";
    private static final float[] ANNA = {1, 0.1f, 0}, BEN = {0, 1, 0.1f}, STRANGER = {0, 0, 1};

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File file;
    private VoiceCipher cipher;
    private EnrolledVoices voices;

    @Before public void setUp() throws Exception {
        file = new File(folder.getRoot(), "voices.sealed");
        cipher = newCipher();
        voices = new EnrolledVoices(file, cipher);
    }

    private static VoiceCipher newCipher() throws GeneralSecurityException {
        return new VoiceCipher(KeyGenerator.getInstance("AES").generateKey());
    }

    private static Person person(String id, String campaign, String name, float[] vector) {
        return new Person(id, campaign, name, true, 1000, List.of(new Sample(MODEL, false, 30, 1000, vector)));
    }

    private static Map<Integer, Speakers.Match> match(float[] speaker, Person... people) {
        return EnrolledVoices.match(Map.of(1, SpeakerGrouping.normalised(speaker)), List.of(people), MODEL);
    }

    @Test public void peopleBelongToOneCampaign() throws Exception {
        voices.save(person("1", "strahd", "Anna", ANNA));
        voices.save(person("2", "icewind", "Ben", BEN));

        var read = new EnrolledVoices(file, cipher);
        assertEquals(List.of("Anna"), read.people("strahd").stream().map(Person::name).toList());
        assertEquals(30, read.people("strahd").get(0).samples().get(0).seconds(), 0);
        assertEquals(1000, read.people("strahd").get(0).consented());
    }

    @Test public void savingAgainReplaces() throws Exception {
        Person anna = person("1", "strahd", "Anna", ANNA);
        voices.save(anna);
        voices.save(anna.withName("Annabel").withEnabled(false));
        Person read = new EnrolledVoices(file, cipher).people("strahd").get(0);
        assertEquals("Annabel", read.name());
        assertFalse(read.enabled());
        assertEquals(1, voices.people("strahd").size());
    }

    @Test public void deletingRemovesThePersonFromTheFile() throws Exception {
        voices.save(person("1", "strahd", "Anna", ANNA));
        voices.delete("1");
        assertTrue(new EnrolledVoices(file, cipher).people("strahd").isEmpty());
    }

    @Test public void fileShowsNeitherNamesNorVoices() throws Exception {
        voices.save(person("1", "strahd", "Anna", ANNA));
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1);
        assertFalse(text.contains("Anna"));
        assertFalse(text.contains("strahd"));
    }

    @Test public void lostKeyIsReported() throws Exception {
        voices.save(person("1", "strahd", "Anna", ANNA));
        assertThrows(GeneralSecurityException.class, () -> new EnrolledVoices(file, newCipher()));
    }

    @Test public void recognisesTheMostSimilarPerson() {
        var found = match(ANNA, person("1", "c", "Anna", ANNA), person("2", "c", "Ben", BEN));
        assertEquals("Anna", found.get(1).name());
        assertTrue(found.get(1).similarity() > 0.99);
    }

    @Test public void strangerIsNotForcedOntoAnyone() {
        assertTrue(match(STRANGER, person("1", "c", "Anna", ANNA), person("2", "c", "Ben", BEN)).isEmpty());
    }

    @Test public void twoSimilarPeopleAreNotToldApart() {
        assertTrue(match(ANNA, person("1", "c", "Anna", ANNA), person("2", "c", "Twin", ANNA)).isEmpty());
    }

    @Test public void personIsRecognisedInTheirOwnAndTheirCharactersVoice() throws Exception {
        Person anna = person("1", "c", "Anna", ANNA)
            .withSamples(List.of(new Sample(MODEL, false, 30, 1000, ANNA), new Sample(MODEL, true, 30, 1000, STRANGER)));
        voices.save(anna);
        var people = new EnrolledVoices(file, cipher).people("c");
        assertTrue(people.get(0).samples().get(1).character());

        var found = EnrolledVoices.match(Map.of(1, SpeakerGrouping.normalised(ANNA),
            2, SpeakerGrouping.normalised(STRANGER), 3, SpeakerGrouping.normalised(BEN)), people, MODEL);

        assertEquals("Anna", found.get(1).name());
        assertEquals("Anna", found.get(2).name());
        assertFalse(found.containsKey(3));
    }

    @Test public void disabledPeopleAndOtherModelsAreNotConsidered() {
        assertTrue(match(ANNA, person("1", "c", "Anna", ANNA).withEnabled(false)).isEmpty());
        assertTrue(match(ANNA, person("1", "c", "Anna", ANNA)
            .withSamples(List.of(new Sample("model b", false, 30, 1000, ANNA)))).isEmpty());
        assertTrue(match(ANNA, person("1", "c", "Anna", ANNA).withSamples(List.of())).isEmpty());
    }
}
