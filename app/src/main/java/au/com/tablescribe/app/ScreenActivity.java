package au.com.tablescribe.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

/** The look shared by TableScribe's screens, which are built in code. */
abstract class ScreenActivity extends Activity {
    static final int PAPER = 0xfff5f3ed, INK = 0xff243b36, MUTED = 0xff5d6e69,
        GREEN = 0xff35685d, WHITE = 0xffffffff;
    static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    static final int MULTILINE = TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE;
    /** For invented names and places, which keyboards like to "correct". */
    static final int UNCORRECTED = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;

    interface Task {
        void run() throws Exception;
    }

    /** Runs a task that may fail, showing the reason if it does. */
    void attempt(Task task) {
        try {
            task.run();
        } catch (Exception e) {
            toast(e.getMessage());
        }
    }

    void toast(String message) {
        Toast.makeText(this, message == null ? "Unexpected error" : message, Toast.LENGTH_LONG).show();
    }

    int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Replaces the screen's contents with an empty scrolling column and returns it. */
    LinearLayout page() {
        var scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        // Android 15 draws apps behind the status and navigation bars unless they pad for them.
        // The getSystemWindowInset methods are deprecated but are what Android 8 (minSdk) has.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout page = column(PAPER, 20);
        scroll.addView(page);
        setContentView(scroll);
        return page;
    }

    TextView label(String text, int size, int color, boolean bold) {
        var view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setPadding(0, dp(4), 0, dp(4));
        return view;
    }

    void add(LinearLayout group, View view, int gap) {
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        group.addView(view, params);
    }

    LinearLayout column(int colour, int padding) {
        var view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        var background = new GradientDrawable();
        background.setColor(colour);
        background.setCornerRadius(dp(18));
        view.setBackground(background);
        view.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        return view;
    }

    Button button(String text, boolean primary, Runnable action) {
        var button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(primary ? WHITE : INK);
        var background = new GradientDrawable();
        background.setColor(primary ? GREEN : 0xffe4ece6);
        background.setCornerRadius(dp(12));
        button.setBackground(background);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(7), dp(12), dp(7));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    EditText field(String hint, int inputType) {
        var field = new EditText(this);
        field.setHint(hint);
        field.setTextSize(15);
        field.setInputType(inputType);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        return field;
    }

    /** Asks for one line of text. */
    void ask(String title, String initial, Consumer<String> then) {
        EditText input = field(title, TEXT | UNCORRECTED);
        input.setText(initial);
        input.setSelection(input.length());
        new AlertDialog.Builder(this).setTitle(title).setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK", (d, b) -> then.accept(input.getText().toString().trim()))
            .show();
    }

    void confirm(String title, String message, String action, Runnable then) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(action, (d, b) -> then.run())
            .show();
    }
}
