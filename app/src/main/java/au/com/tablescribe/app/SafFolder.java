package au.com.tablescribe.app;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A folder the user picked with Android's folder picker (Storage Access Framework). */
final class SafFolder implements Folder {
    private static final int MAX_TEXT = 50_000_000;

    private record Entry(Uri uri, boolean folder) {}

    private final ContentResolver resolver;
    private final Uri tree;

    SafFolder(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        this.tree = tree;
    }

    @Override public String read(String path) throws IOException {
        Entry entry = find(path);
        return entry == null ? null : readText(resolver, entry.uri());
    }

    /** Text files are small; the limit only protects against picking something else. */
    static String readText(ContentResolver resolver, Uri file) throws IOException {
        try (InputStream in = resolver.openInputStream(file)) {
            if (in == null) throw new IOException("Cannot open the file");
            var out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1;) {
                out.write(buffer, 0, n);
                if (out.size() > MAX_TEXT) throw new IOException("The file is too large");
            }
            return out.toString("UTF-8");
        }
    }

    @Override public void write(String path, String text) throws IOException {
        String[] parts = path.split("/");
        Entry entry = root();
        for (int i = 0; i < parts.length; i++) {
            Entry child = children(entry).get(parts[i]);
            if (child == null) {
                boolean isFolder = i < parts.length - 1;
                // A generic type stops the provider from adding its own extension.
                String type = isFolder ? Document.MIME_TYPE_DIR : "application/octet-stream";
                Uri uri = DocumentsContract.createDocument(resolver, entry.uri(), type, parts[i]);
                if (uri == null) throw new IOException("Cannot create " + path);
                child = new Entry(uri, isFolder);
            }
            entry = child;
        }
        try (OutputStream out = resolver.openOutputStream(entry.uri(), "wt")) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Override public List<String> list(String path) throws IOException {
        Entry entry = find(path);
        return entry == null ? List.of() : new ArrayList<>(children(entry).keySet());
    }

    @Override public void delete(String path) throws IOException {
        Entry entry = find(path);
        if (entry != null && !DocumentsContract.deleteDocument(resolver, entry.uri())) {
            throw new IOException("Cannot delete " + path);
        }
    }

    private Entry root() {
        String id = DocumentsContract.getTreeDocumentId(tree);
        return new Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id), true);
    }

    private Entry find(String path) throws IOException {
        Entry entry = root();
        for (String part : path.split("/")) {
            if (entry == null || !entry.folder()) return null;
            entry = children(entry).get(part);
        }
        return entry;
    }

    private Map<String, Entry> children(Entry parent) throws IOException {
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree, DocumentsContract.getDocumentId(parent.uri()));
        String[] columns = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        var out = new LinkedHashMap<String, Entry>();
        try (Cursor cursor = resolver.query(query, columns, null, null, null)) {
            if (cursor == null) throw new IOException("Cannot open the TableScribe folder");
            while (cursor.moveToNext()) {
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                boolean folder = Document.MIME_TYPE_DIR.equals(cursor.getString(2));
                out.put(cursor.getString(1), new Entry(uri, folder));
            }
        }
        return out;
    }
}
