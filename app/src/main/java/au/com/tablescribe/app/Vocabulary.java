package au.com.tablescribe.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The words and phrases that TinyASR is asked to favour while it recognises speech.
 *
 * In a vocabulary list, a line starting with '#' is a heading that puts the terms below it in a
 * category, such as "# NPCs". Headings are for people; they are not terms.
 */
final class Vocabulary {
    /** TinyASR is given no more terms than this; the first ones win. */
    static final int MAX_TERMS = 256;

    private Vocabulary() {}

    /**
     * Splits typed or pasted text into terms. Terms are separated by new lines, semicolons or
     * commas; a term may contain spaces. Surrounding whitespace is removed, blank terms and
     * headings are dropped, and of terms differing only in case the first one is kept. Other
     * spelling variants are different terms. Order is preserved.
     */
    static List<String> terms(String text) {
        var unique = new LinkedHashMap<String, String>();
        for (List<String> terms : categories(text).values()) {
            for (String term : terms) unique.putIfAbsent(term.toLowerCase(Locale.ROOT), term);
        }
        return new ArrayList<>(unique.values());
    }

    /**
     * The text's terms by category, both in order. Terms above the first heading are in
     * category "". A term is only in the first category that has it.
     */
    static Map<String, List<String>> categories(String text) {
        var categories = new LinkedHashMap<String, List<String>>();
        var seen = new java.util.HashSet<String>();
        String category = "";
        for (String line : text.split("[\\n\\r]+")) {
            if (line.trim().startsWith("#")) {
                category = line.trim().replaceAll("^#+\\s*", "");
                categories.putIfAbsent(category, new ArrayList<>());
                continue;
            }
            for (String part : line.split("[;,]+")) {
                String term = part.trim();
                if (term.isEmpty() || !seen.add(term.toLowerCase(Locale.ROOT))) continue;
                categories.computeIfAbsent(category, c -> new ArrayList<>()).add(term);
            }
        }
        return categories;
    }

    /** The text with one term per line under its headings, without duplicates or blank lines. */
    static String tidy(String text) {
        var out = new StringBuilder();
        categories(text).forEach((category, terms) -> {
            if (!category.isEmpty()) out.append("# ").append(category).append('\n');
            for (String term : terms) out.append(term).append('\n');
        });
        return out.toString();
    }

    /**
     * Combines several texts (extra words, character names, lists) into the single string kept
     * with a session: their {@link #terms} without duplicates, joined by "; ".
     */
    static String combine(List<String> texts) {
        return String.join("; ", terms(String.join("\n", texts)));
    }

    /** Short identifier that is the same only for the same vocabulary. */
    static String version(String vocabulary) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(vocabulary.getBytes(StandardCharsets.UTF_8));
            return hex(hash).substring(0, 12);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static String hex(byte[] bytes) {
        var out = new StringBuilder();
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
}
