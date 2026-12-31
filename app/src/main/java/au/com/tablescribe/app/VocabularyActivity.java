package au.com.tablescribe.app;

import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;

/** Maintains the named vocabulary lists. An open list is saved whenever you leave it. */
public final class VocabularyActivity extends ScreenActivity {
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
        add(page, button("New list", true, () -> ask("List name", "", this::create)), 16);
    }

    private void showList() throws Exception {
        LinearLayout page = page();
        add(page, label(open, 26, INK, true), 0);
        add(page, label("One word or phrase per line.", 14, MUTED, false), 4);
        loaded = library.readList(open);
        editor = field("Feywild", MULTILINE | UNCORRECTED);
        editor.setMinLines(8);
        editor.setText(loaded);
        editor.setSelection(editor.length()); // Ready to add to the end.
        add(page, editor, 8);
        add(page, button("Done", true, this::close), 12);
        add(page, button("Delete list", false, () ->
            confirm("Delete " + open + "?", "Existing sessions keep their words.", "Delete",
                () -> attempt(() -> {
                    library.deleteList(open);
                    open = null;
                    show();
                }))), 8);
    }

    private void create(String typed) {
        attempt(() -> {
            String name = Names.file(typed);
            if (name.isEmpty()) throw new IllegalArgumentException("Enter a list name");
            if (library.listNames().stream().anyMatch(name::equalsIgnoreCase)) {
                throw new IllegalArgumentException("There is already a list with that name");
            }
            library.saveList(name, "");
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
