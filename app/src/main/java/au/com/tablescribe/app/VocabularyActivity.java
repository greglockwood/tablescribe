package au.com.tablescribe.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Maintains the named vocabulary lists. An open list is saved whenever you leave it. */
public final class VocabularyActivity extends ScreenActivity {
    private static final int IMPORT = 1, EXPORT = 2;

    private Library library;
    private String open;
    private EditText editor;
    private String loaded;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        library = Library.open(this);
        if (library == null) {
            finish();
            return;
        }
        if (state != null) open = state.getString("open");
        show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("open", open);
    }

    @Override protected void onPause() {
        save();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (open == null) {
            super.onBackPressed();
        } else {
            close();
        }
    }

    private void show() {
        attempt(() -> {
            if (open == null) showLists();
            else showList();
        });
    }

    private void showLists() throws Exception {
        editor = null;
        LinearLayout page = page();
        add(page, label("Vocabulary lists", 26, INK, true), 0);
        for (String name : library.listNames()) {
            add(page, button(name, false, () -> {
                open = name;
                show();
            }), 8);
        }
        add(page, button("New list", true, () -> ask("List name", "", name -> create(name, ""))), 16);
        add(page, button("Import list from a text file", false, () -> startActivityForResult(
            new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("text/*").addCategory(Intent.CATEGORY_OPENABLE), IMPORT)), 8);
    }

    private void showList() throws Exception {
        LinearLayout page = page();
        add(page, label(open, 26, INK, true), 0);
        add(page, label("One word or phrase per line; you can paste many at once. A line starting with # is a "
            + "heading, such as # NPCs, # Locations, # Factions or # Spells. Put the most important terms first: "
            + "a session uses at most " + Vocabulary.MAX_TERMS + ". TableScribe cannot take pronunciation hints, "
            + "but you can add a term in more than one spelling.", 14, MUTED, false), 4);
        loaded = library.readList(open);
        editor = field("Feywild", MULTILINE | UNCORRECTED);
        editor.setMinLines(8);
        editor.setText(loaded);
        editor.setSelection(editor.length()); // Ready to add to the end.
        add(page, editor, 8);
        add(page, button("Done", true, this::close), 12);
        add(page, button("Export list", false, () -> {
            save();
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, open + ".txt"), EXPORT);
        }), 8);
        add(page, button("Delete list", false, () ->
            confirm("Delete " + open + "?", "Existing sessions keep their words.", "Delete",
                () -> attempt(() -> {
                    library.deleteList(open);
                    open = null;
                    show();
                }))), 8);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri file = data.getData();
        attempt(() -> {
            if (request == EXPORT) {
                try (OutputStream out = getContentResolver().openOutputStream(file, "wt")) {
                    out.write(library.readList(open).getBytes(StandardCharsets.UTF_8));
                }
                toast("List exported");
            } else {
                String text = SafFolder.readText(getContentResolver(), file);
                ask("List name", "", name -> create(name, text));
            }
        });
    }

    private void create(String typed, String text) {
        attempt(() -> {
            String name = Names.file(typed);
            if (name.isEmpty()) throw new IllegalArgumentException("Enter a list name");
            if (library.listNames().stream().anyMatch(name::equalsIgnoreCase)) {
                throw new IllegalArgumentException("There is already a list with that name");
            }
            library.saveList(name, text);
            open = name;
            show();
        });
    }

    private void save() {
        if (editor == null || open == null) return;
        String text = editor.getText().toString();
        if (text.equals(loaded)) return;
        attempt(() -> {
            library.saveList(open, text);
            loaded = text;
        });
    }

    private void close() {
        save();
        open = null;
        show();
    }
}
