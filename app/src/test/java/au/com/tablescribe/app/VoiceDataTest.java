package au.com.tablescribe.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.util.List;

import javax.crypto.KeyGenerator;

import au.com.tablescribe.app.SpeakerGrouping.Key;
import au.com.tablescribe.app.SpeakerGrouping.Voice;

public class VoiceDataTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File session;
    private VoiceCipher cipher;
    private VoiceData data;

    @Before public void setUp() throws Exception {
        session = folder.newFolder("session");
        cipher = newCipher();
        data = new VoiceData(session, cipher);
    }

    private static VoiceCipher newCipher() throws GeneralSecurityException {
        var generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return new VoiceCipher(generator.generateKey());
    }

    private static Voice voice(int window, int segment, float... vector) {
        return new Voice(new Key(window, segment), 1.5, 7.25, 5.5, vector);
    }

    /** What version 0.1.0 wrote after each transcription window. */
    private void writeEarlierCheckpoint(int window, float... vector) throws Exception {
        var values = new JSONArray();
        for (float value : vector) values.put(value);
        JsonFile.write(SessionStore.chunk(session, window), new JSONObject().put("index", window)
            .put("centroids", new JSONArray().put(new JSONObject().put("id", 3).put("count", 4).put("vector", values)))
            .put("words", new JSONArray().put(new JSONObject().put("text", "Hello").put("start", window * 60)
                .put("end", window * 60 + 1).put("speaker", 3).put("overlap", false).put("join", false))));
    }

    @Test public void sealedTextIsRandomisedAndOpensAgain() throws Exception {
        byte[] plain = "voice".getBytes(StandardCharsets.UTF_8);
        byte[] first = cipher.seal(plain, "a"), second = cipher.seal(plain, "a");
        assertArrayEquals(plain, cipher.open(first, "a"));
        assertFalse(java.util.Arrays.equals(first, second));
    }

    @Test public void changedOrMovedDataDoesNotOpen() throws Exception {
        byte[] sealed = cipher.seal(new byte[] {1, 2, 3}, "session a");
        assertThrows(GeneralSecurityException.class, () -> cipher.open(sealed, "session b"));
        assertThrows(GeneralSecurityException.class, () -> newCipher().open(sealed, "session a"));
        assertThrows(GeneralSecurityException.class, () -> cipher.open(new byte[5], "session a"));
        sealed[sealed.length / 2] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> cipher.open(sealed, "session a"));
    }

    @Test public void voicesOfAllWindowsAreRead() throws Exception {
        data.write(1, List.of(voice(1, 0, 0.25f, -0.5f)));
        data.write(0, List.of(voice(0, 0, 1, 2), voice(0, 2, 3, 4)));

        List<Voice> read = data.read();

        assertEquals(List.of(new Key(0, 0), new Key(0, 2), new Key(1, 0)), read.stream().map(Voice::key).toList());
        assertArrayEquals(new float[] {0.25f, -0.5f}, read.get(2).vector(), 0);
        assertEquals(1.5, read.get(2).start(), 1e-6);
        assertEquals(7.25, read.get(2).end(), 1e-6);
        assertEquals(5.5, read.get(2).seconds(), 1e-6);
    }

    @Test public void unreadableWindowIsLeftOut() throws Exception {
        data.write(0, List.of(voice(0, 0, 1, 2)));
        new VoiceData(session, newCipher()).write(1, List.of(voice(1, 0, 3, 4)));
        assertEquals(List.of(new Key(0, 0)), data.read().stream().map(Voice::key).toList());
    }

    @Test public void deletingLeavesNothing() throws Exception {
        data.write(0, List.of(voice(0, 0, 1, 2)));
        assertTrue(VoiceData.exists(session));
        VoiceData.delete(session);
        assertFalse(VoiceData.exists(session));
        assertTrue(data.read().isEmpty());
    }

    @Test public void migrationSealsTheLatestEmbeddingsAndKeepsTheWords() throws Exception {
        writeEarlierCheckpoint(0, 0.5f, 0.5f);
        writeEarlierCheckpoint(1, 0.25f, 0.75f);

        data.migrate();
        data.migrate();

        List<Voice> voices = data.read();
        assertEquals(1, voices.size());
        assertEquals(new Key(VoiceData.EARLIER, 3), voices.get(0).key());
        assertTrue(SpeakerGrouping.cosine(SpeakerGrouping.normalised(new float[] {0.25f, 0.75f}),
            SpeakerGrouping.normalised(voices.get(0).vector())) > 0.999);
        for (File file : session.listFiles()) {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1);
            assertFalse(file.getName(), text.contains("centroids") || text.contains("vector"));
        }
        assertEquals("Hello Hello", String.join(" ", Transcript.read(session).words.stream()
            .map(Transcript.Word::text).toList()));
        assertEquals(List.of(3, 3), Transcript.read(session).words.stream().map(Transcript.Word::speaker).toList());
    }

    @Test public void sessionWithoutEarlierCheckpointsNeedsNoMigration() throws Exception {
        data.migrate();
        assertFalse(VoiceData.exists(session));
    }
}
