package au.com.tablescribe.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import au.com.tablescribe.app.Recording.State;

public class RecordingTest {
    private static final long NOON = 1_700_000_000_000L;

    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File dir;

    @Before public void setUp() {
        dir = new File(folder.getRoot(), "recording");
    }

    private static short[] second(int value) {
        var pcm = new short[Recording.RATE];
        Arrays.fill(pcm, (short) value);
        return pcm;
    }

    /** Captures so many seconds of the value, starting at the given clock time. */
    private static void capture(Recording recording, long clock, int seconds, int value) throws Exception {
        recording.begin(clock);
        for (int i = 1; i <= seconds; i++) recording.append(second(value), Recording.RATE, clock + i * 1000L);
    }

    @Test public void pausesTakeNoTimeInTheRecording() throws Exception {
        Recording recording = Recording.create(dir);
        assertEquals(State.NEW, recording.state());
        capture(recording, NOON, 2, 100);
        assertEquals(State.RECORDING, recording.state());
        recording.pause();
        assertEquals(State.PAUSED, recording.state());
        capture(recording, NOON + 600_000, 3, 200);
        recording.finish();

        Recording read = Recording.open(dir);
        assertEquals(State.FINISHED, read.state());
        assertEquals(5, read.seconds(), 0.001);
        assertEquals(List.of(new Recording.Part(0, NOON), new Recording.Part(2, NOON + 600_000)), read.parts());
    }

    @Test public void audioSurvivesAnUnexpectedEnd() throws Exception {
        Recording recording = Recording.create(dir);
        capture(recording, NOON, 3, 100);
        recording.addBookmark(new Bookmark(1.5, "Ambush"));
        recording.sync();
        // The process ends here: nothing is finished or closed.

        Recording read = Recording.open(dir);
        assertEquals(State.INTERRUPTED, read.state());
        assertEquals(3, read.seconds(), 0.001);
        assertEquals(List.of(new Bookmark(1.5, "Ambush")), read.bookmarks());

        capture(read, NOON + 60_000, 1, 200);
        read.finish();
        assertEquals(4, Recording.open(dir).seconds(), 0.001);
    }

    @Test public void halfASampleAtTheEndDoesNotShiftWhatFollows() throws Exception {
        Recording recording = Recording.create(dir);
        capture(recording, NOON, 1, 100);
        recording.sync();
        try (var out = new FileOutputStream(Recording.audio(dir), true)) {
            out.write(7);
        }

        Recording read = Recording.open(dir);
        capture(read, NOON + 60_000, 1, 200);
        read.finish();

        var samples = ByteBuffer.wrap(Files.readAllBytes(Recording.audio(dir).toPath()))
            .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        assertEquals(200, samples.get(samples.limit() - 1));
        assertEquals(100, samples.get(0));
    }

    @Test public void lostAudioStartsANewPart() throws Exception {
        Recording recording = Recording.create(dir);
        capture(recording, NOON, 2, 100);
        recording.append(second(100), Recording.RATE, NOON + 12_000);
        assertEquals("audio waiting in the buffer is late, not lost", 1, recording.parts().size());
        recording.append(second(100), Recording.RATE, NOON + 60_000);
        assertEquals(2, recording.parts().size());
        assertEquals(4, recording.seconds(), 0.001);
    }

    @Test public void silencedStretchIsNoted() throws Exception {
        Recording recording = Recording.create(dir);
        capture(recording, NOON, 2, 100);
        recording.setSilenced(true);
        recording.append(second(0), Recording.RATE, NOON + 3_000);
        recording.setSilenced(false);
        recording.append(second(100), Recording.RATE, NOON + 4_000);
        recording.finish();
        assertEquals(List.of(new Recording.Silence(2, 3)), Recording.open(dir).silences());
    }

    @Test public void bookmarksStayInOrderOfTime() throws Exception {
        Recording recording = Recording.create(dir);
        recording.addBookmark(new Bookmark(9, ""));
        recording.addBookmark(new Bookmark(3, "Tavern"));
        recording.replaceBookmark(new Bookmark(9, ""), new Bookmark(9, "Ambush"));
        assertEquals(List.of(new Bookmark(3, "Tavern"), new Bookmark(9, "Ambush")), recording.bookmarks());
        recording.removeBookmark(new Bookmark(3, "Tavern"));
        assertEquals(List.of(new Bookmark(9, "Ambush")), Recording.open(dir).bookmarks());
    }

    @Test public void savedAsAnOrdinaryWavFile() throws Exception {
        Recording recording = Recording.create(dir);
        capture(recording, NOON, 1, 100);
        recording.finish();
        var out = new ByteArrayOutputStream();
        Wav.write(Recording.audio(dir), out);

        ByteBuffer wav = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        int data = Recording.BYTES_PER_SECOND;
        assertEquals(Wav.HEADER + data, wav.limit());
        assertEquals("RIFF", text(wav, 0));
        assertEquals(wav.limit() - 8, wav.getInt(4));
        assertEquals("WAVE", text(wav, 8));
        assertEquals("PCM", 1, wav.getShort(20));
        assertEquals("mono", 1, wav.getShort(22));
        assertEquals(Recording.RATE, wav.getInt(24));
        assertEquals(16, wav.getShort(34));
        assertEquals("data", text(wav, 36));
        assertEquals(data, wav.getInt(40));
        assertEquals(100, wav.getShort(Wav.HEADER));
    }

    private static String text(ByteBuffer wav, int at) {
        return new String(wav.array(), at, 4, java.nio.charset.StandardCharsets.US_ASCII);
    }

    @Test public void playerReadsAcrossTheHeader() throws Exception {
        Recording recording = Recording.create(dir);
        capture(recording, NOON, 1, 0x0102);
        recording.finish();
        try (var wav = new Wav(Recording.audio(dir))) {
            assertEquals(Wav.HEADER + Recording.BYTES_PER_SECOND, wav.getSize());
            var bytes = new byte[8];
            int count = wav.readAt(Wav.HEADER - 4, bytes, 0, 8);
            assertTrue(count > 0);
            while (count < 8) count += wav.readAt(Wav.HEADER - 4 + count, bytes, count, 8 - count);
            assertArrayEquals(new byte[] {2, 1, 2, 1}, Arrays.copyOfRange(bytes, 4, 8));
            assertEquals("the end", -1, wav.readAt(wav.getSize(), bytes, 0, 8));
        }
    }
}
