package au.com.tablescribe.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.system.Os;
import android.widget.LinearLayout;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Imports the four model files, which the user obtains separately because the app has no network access. */
public final class ModelsActivity extends ScreenActivity {
    /**
     * SHA-256 of the files that README.md points to, after decompression. Other files may work,
     * but the user is asked first, because a wrong or tampered file is hard to notice later.
     */
    private static final Map<String, String> KNOWN = Map.of(
        "asr.tzf", "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3",
        "vad.onnx", "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
        "segmentation.onnx", "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079",
        "embedding.onnx", "f1ee61be04000b50392a63442e5dd9feaea7e81dddd494d3647cf1c3d88a1498");
    private static final String[] TITLES = {"TinyASR English (.tzf or .tzf.gz)", "Silero VAD (.onnx or .onnx.gz)",
        "Pyannote segmentation (.onnx)", "Speaker embedding (.onnx)"};
    private static final long MAX_BYTES = 1024L * 1024 * 1024;

    private SessionStore store;
    private String importing;
    private boolean busy;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        if (state != null) importing = state.getString("importing");
        show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("importing", importing);
    }

    private void show() {
        LinearLayout page = page();
        add(page, label("Offline models", 26, INK, true), 0);
        add(page, label("TableScribe has no internet permission, so download these files elsewhere and import "
            + "each one once. The project's README lists the sources.", 14, MUTED, false), 4);
        for (int i = 0; i < SessionStore.MODELS.length; i++) {
            String model = SessionStore.MODELS[i];
            boolean imported = new File(store.models, model).length() > 0;
            add(page, label((imported ? "✓ " : "○ ") + TITLES[i], 15, INK, true), 12);
            add(page, button(imported ? "Replace" : "Import", !imported, () -> pick(model)), 2);
        }
        if (busy) add(page, label("Importing…", 15, INK, true), 12);
    }

    private void pick(String model) {
        if (TranscriptionService.runningId != null || busy) {
            toast("Pause processing before changing models");
            return;
        }
        importing = model;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE), 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null || importing == null) return;
        String model = importing;
        Uri source = data.getData();
        var received = new File(store.models, model + ".incomplete");
        busy = true;
        show();
        var hash = new String[1];
        inBackground(() -> {
            copy(source, received);
            hash[0] = SessionStore.sha256(received);
        }, () -> {
            if (KNOWN.get(model).equals(hash[0])) install(model, received);
            else askAboutUnknown(model, received);
        }, () -> {
            busy = false;
            show();
        });
    }

    private void askAboutUnknown(String model, File received) {
        new android.app.AlertDialog.Builder(this).setTitle("Unknown file")
            .setMessage("This is not the file TableScribe was tested with. It may be another version, the wrong "
                + "model or damaged. Use it anyway?")
            .setNegativeButton("Cancel", (d, b) -> received.delete())
            .setOnCancelListener(d -> received.delete())
            .setPositiveButton("Use it", (d, b) -> install(model, received)).show();
    }

    private void install(String model, File received) {
        attempt(() -> {
            Os.rename(received.getPath(), new File(store.models, model).getPath());
            toast("Imported");
        });
        show();
    }

    /** Copies a file, decompressing it if it is gzipped. */
    private void copy(Uri source, File target) throws IOException {
        try (InputStream raw = getContentResolver().openInputStream(source)) {
            if (raw == null) throw new IOException("Cannot open the file");
            var input = new PushbackInputStream(new BufferedInputStream(raw), 2);
            byte[] magic = new byte[2];
            int n = input.read(magic);
            if (n > 0) input.unread(magic, 0, n);
            boolean gzip = n == 2 && (magic[0] & 255) == 0x1f && (magic[1] & 255) == 0x8b;
            try (InputStream in = gzip ? new GZIPInputStream(input) : input; var out = new FileOutputStream(target)) {
                byte[] buffer = new byte[65536];
                long total = 0;
                for (int count; (count = in.read(buffer)) != -1; total += count) {
                    if (total > MAX_BYTES) throw new IOException("The file is over 1 GiB");
                    out.write(buffer, 0, count);
                }
                if (total == 0) throw new IOException("The file is empty");
                out.getFD().sync();
            }
        } catch (IOException e) {
            target.delete();
            throw e;
        }
    }
}
