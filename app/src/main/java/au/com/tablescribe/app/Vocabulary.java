package au.com.tablescribe.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/** The words and phrases that TinyASR is asked to favour. */
final class Vocabulary {
    private Vocabulary() {}

    /**
     * Splits typed or pasted text into terms. Terms are separated by new lines, semicolons or
     * commas; a term may contain spaces. Surrounding whitespace is removed, blank terms are
     * dropped, and of terms differing only in case the first one is kept. Order is preserved.
     */
    static List<String> terms(String text) {
        var unique = new LinkedHashMap<String, String>();
        for (String part : text.split("[\\n\\r;,]+")) {
            String term = part.trim();
            if (!term.isEmpty()) unique.putIfAbsent(term.toLowerCase(Locale.ROOT), term);
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * Combines several texts (lists, character names, extra words) into the single string
     * given to TinyASR: their {@link #terms} without duplicates, joined by "; ".
     */
    static String combine(List<String> texts) {
        return String.join("; ", terms(String.join("\n", texts)));
    }
}
