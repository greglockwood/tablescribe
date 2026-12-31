package au.com.tablescribe.app;

import android.media.MediaDataSource;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Presents a {@link Recording}'s headerless audio as a WAV file, for playing and exporting. */
final class Wav extends MediaDataSource {
    static final int HEADER = 44;

    private final RandomAccessFile pcm;
    private final byte[] header;

    Wav(File pcm) throws IOException {
        this.pcm = new RandomAccessFile(pcm, "r");
        header = header(this.pcm.length());
    }

    @Override public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
        if (size == 0) return 0;
        if (position < HEADER) {
            int count = (int) Math.min(size, HEADER - position);
            System.arraycopy(header, (int) position, buffer, offset, count);
            return count;
        }
        pcm.seek(position - HEADER);
        return pcm.read(buffer, offset, size);
    }

    @Override public long getSize() throws IOException {
        return HEADER + pcm.length();
    }

    @Override public void close() throws IOException {
        pcm.close();
    }

    static void write(File pcm, OutputStream out) throws IOException {
        try (var in = new FileInputStream(pcm)) {
            out.write(header(pcm.length()));
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
        }
    }

    /** For 16 kHz mono 16-bit audio. The format's 4 GB limit is 37 hours. */
    static byte[] header(long pcmBytes) {
        return ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
            .put(ascii("RIFF")).putInt((int) (HEADER - 8 + pcmBytes)).put(ascii("WAVE"))
            .put(ascii("fmt ")).putInt(16).putShort((short) 1).putShort((short) 1)
            .putInt(Recording.RATE).putInt(Recording.BYTES_PER_SECOND).putShort((short) 2).putShort((short) 16)
            .put(ascii("data")).putInt((int) pcmBytes).array();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
