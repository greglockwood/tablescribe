package au.com.tablescribe.app;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** App-private files that are replaced as a whole, so a crash leaves either the old or the new contents. */
final class JsonFile {
    private JsonFile() {}

    static JSONObject read(File file) throws IOException, JSONException {
        return new JSONObject(new String(readBytes(file), StandardCharsets.UTF_8));
    }

    /** The file's contents, or an empty object if there is no such file. */
    static JSONObject readOrEmpty(File file) throws IOException, JSONException {
        return exists(file) ? read(file) : new JSONObject();
    }

    static void write(File file, JSONObject json) throws IOException {
        writeBytes(file, json.toString().getBytes(StandardCharsets.UTF_8));
    }

    static boolean exists(File file) {
        return file.exists() || backup(file).exists();
    }

    static byte[] readBytes(File file) throws IOException {
        // Version 0.1.0 used android.util.AtomicFile, which on Android 10 and older keeps the last
        // good contents in a .bak file while writing. One left behind means the write was cut short.
        if (backup(file).exists()) replace(backup(file), file);
        return Files.readAllBytes(file.toPath());
    }

    static void writeBytes(File file, byte[] bytes) throws IOException {
        File incomplete = new File(file.getPath() + ".incomplete");
        try (var out = new FileOutputStream(incomplete)) {
            out.write(bytes);
            out.getFD().sync();
        }
        replace(incomplete, file);
    }

    private static void replace(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static File backup(File file) {
        return new File(file.getPath() + ".bak");
    }
}
