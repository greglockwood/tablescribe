package au.com.tablescribe.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Where a session's transcript mentions known names and terms. This finds words; it does not
 * summarise or interpret anything, and a name that was recognised wrongly is not found.
 */
final class Mentions {
    private static final int MAX_TIMES = 12;

    private Mentions() {}

    /**
     * A Markdown page of the terms that are mentioned, under their categories, with the times of
     * the turns that have them. Case and punctuation are ignored.
     *
     * @param categories terms by category, as from {@link Vocabulary#categories}
     */
    static String markdown(String title, boolean complete, Transcript transcript, List<Bookmark> bookmarks,
            Map<String, List<String>> categories) {
        var out = new StringBuilder("# ").append(title).append(" — names and terms heard\n\n")
            .append("Found by searching the transcript for the vocabulary. This is not a summary, and recognition ")
            .append("mistakes can add or hide mentions.\n\n");
        if (!complete) out.append("Partial transcript — processing not complete.\n\n");
        if (!bookmarks.isEmpty()) {
            out.append("## Bookmarks\n\n");
            for (Bookmark bookmark : bookmarks) {
                out.append("- [").append(Transcript.timestamp(bookmark.seconds())).append("] ")
                    .append(bookmark.label()).append('\n');
            }
            out.append('\n');
        }
        var turns = transcript.turns();
        var texts = new ArrayList<String>();
        for (var turn : turns) texts.add(plain(turn.text()));
        categories.forEach((category, terms) -> {
            var lines = new StringBuilder();
            for (String term : terms) {
                var times = new ArrayList<String>();
                for (int i = 0; i < texts.size(); i++) {
                    if (texts.get(i).contains(plain(term))) times.add(Transcript.timestamp(turns.get(i).start()));
                }
                if (times.isEmpty()) continue;
                int shown = Math.min(times.size(), MAX_TIMES);
                lines.append("- ").append(term).append(": ").append(String.join(", ", times.subList(0, shown)));
                if (times.size() > shown) lines.append(" and ").append(times.size() - shown).append(" more");
                lines.append('\n');
            }
            if (lines.length() == 0) return;
            out.append("## ").append(category.isEmpty() ? "Terms" : category).append("\n\n").append(lines).append('\n');
        });
        return out.toString();
    }

    /** Lower case words, with a space on both sides of each. */
    private static String plain(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }
}
