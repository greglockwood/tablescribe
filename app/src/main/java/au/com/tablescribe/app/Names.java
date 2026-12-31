package au.com.tablescribe.app;

import java.util.Collection;
import java.util.Locale;

/** Turns names typed by a person into names that are safe to use on disk. */
final class Names {
    static final int MAX_LENGTH = 48;

    private Names() {}

    /**
     * Folder name for a campaign or session. The result contains only lower case letters
     * (of any alphabet), digits and single hyphens, never starts or ends with a hyphen, and is
     * at most {@link #MAX_LENGTH} characters. A name with no letters or digits gives "untitled".
     * If the result is in {@code taken} (ignoring case), "-2", "-3" and so on is appended,
     * still within the length limit.
     */
    static String folder(String name, Collection<String> taken) {
        String base = trimHyphens(
            name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", "-"), MAX_LENGTH);
        if (base.isEmpty()) base = "untitled";
        String candidate = base;
        for (int n = 2; containsIgnoreCase(taken, candidate); n++) {
            String suffix = "-" + n;
            candidate = trimHyphens(base, MAX_LENGTH - suffix.length()) + suffix;
        }
        return candidate;
    }

    /**
     * File name (without extension) for a vocabulary list, which is also the name shown in the
     * app, so case and spaces are kept. Characters that file systems reject ({@code \ / : * ? " < > |}
     * and control characters) become spaces, runs of whitespace collapse to one space, leading
     * dots and surrounding spaces are removed, and the result is at most {@link #MAX_LENGTH}
     * characters. Returns "" when nothing usable is left.
     */
    static String file(String name) {
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ")
            .replaceAll("\\s+", " ").trim().replaceAll("^[. ]+", "");
        return clean.substring(0, Math.min(clean.length(), MAX_LENGTH)).trim();
    }

    private static String trimHyphens(String text, int length) {
        String cut = text.replaceAll("^-+", "");
        cut = cut.substring(0, Math.min(cut.length(), length));
        return cut.replaceAll("-+$", "");
    }

    private static boolean containsIgnoreCase(Collection<String> names, String name) {
        return names.stream().anyMatch(name::equalsIgnoreCase);
    }
}
