package au.com.tablescribe.app;

import au.com.tablescribe.app.Transcript.Turn;
import au.com.tablescribe.app.Transcript.Word;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Transcripts as files. They hold what was said, by whom and when. They never hold voice data,
 * the recording's location or app-private paths, because only the arguments go into them.
 *
 * <ul>
 * <li>Markdown and plain text have one paragraph or line per turn, such as
 *     "[00:12:31] Ireena (overlap): Who goes there?", after a list of the bookmarks.
 * <li>JSON has "formatVersion" 2, "name", "complete", "bookmarks" ("seconds", "label"), "words"
 *     ("text", "start", "end", "overlap", "join": no space before it) and, with names, "speakers"
 *     (names by speaker number) and each word's "speaker" and "uncertain".
 * <li>SRT and WebVTT split long turns, so that a subtitle can be read in time. WebVTT marks the
 *     speaker with a voice tag; SRT has "Name: " before the text.
 * </ul>
 */
final class Exports {
    enum Format {
        MARKDOWN("Markdown", "md", "text/markdown"),
        TEXT("Plain text", "txt", "text/plain"),
        JSON("JSON with word times", "json", "application/json"),
        SRT("Subtitles (SRT)", "srt", "application/x-subrip"),
        VTT("Subtitles (WebVTT)", "vtt", "text/vtt");

        final String title, extension, mime;

        Format(String title, String extension, String mime) {
            this.title = title;
            this.extension = extension;
            this.mime = mime;
        }
    }

    /**
     * What to include. JSON and subtitles always have times. {@code complete} is false for a
     * partial transcript, which every format says at the start.
     */
    record Options(String title, boolean complete, boolean names, boolean times) {}

    private static final String PARTIAL = "Partial transcript — processing not complete.";
    /** Subtitles longer than this are hard to read in time. */
    private static final int SUBTITLE_LENGTH = 84;
    private static final double SUBTITLE_SECONDS = 7;

    private Exports() {}

    static String export(Format format, Transcript transcript, List<Bookmark> bookmarks, Options options)
            throws JSONException {
        return switch (format) {
            case MARKDOWN -> markdown(transcript, bookmarks, options);
            case TEXT -> text(transcript, bookmarks, options);
            case JSON -> json(transcript, bookmarks, options).toString(2);
            case SRT, VTT -> subtitles(format, transcript, options);
        };
    }

    private static String markdown(Transcript transcript, List<Bookmark> bookmarks, Options options) {
        var out = new StringBuilder("# ").append(options.title()).append("\n\n");
        if (!options.complete()) out.append(PARTIAL).append("\n\n");
        if (!bookmarks.isEmpty()) {
            out.append("## Bookmarks\n\n");
            for (Bookmark bookmark : bookmarks) out.append("- ").append(line(bookmark)).append('\n');
            out.append("\n## Transcript\n\n");
        }
        for (Turn turn : transcript.turns()) {
            String heading = heading(transcript, turn, options);
            if (!heading.isEmpty()) out.append("**").append(heading).append("** ");
            out.append(turn.text()).append("\n\n");
        }
        return out.toString();
    }

    private static String text(Transcript transcript, List<Bookmark> bookmarks, Options options) {
        var out = new StringBuilder(options.title()).append("\n\n");
        if (!options.complete()) out.append(PARTIAL).append("\n\n");
        for (Bookmark bookmark : bookmarks) out.append("Bookmark ").append(line(bookmark)).append('\n');
        if (!bookmarks.isEmpty()) out.append('\n');
        for (Turn turn : transcript.turns()) {
            String heading = heading(transcript, turn, options);
            out.append(heading).append(heading.isEmpty() ? "" : " ").append(turn.text()).append('\n');
        }
        return out.toString();
    }

    private static String line(Bookmark bookmark) {
        return "[" + Transcript.timestamp(bookmark.seconds()) + "]"
            + (bookmark.label().isEmpty() ? "" : " " + bookmark.label());
    }

    /** Such as "[00:12:31] Ireena (overlap):". */
    private static String heading(Transcript transcript, Turn turn, Options options) {
        var parts = new ArrayList<String>();
        if (options.times()) parts.add("[" + Transcript.timestamp(turn.start()) + "]");
        if (options.names()) {
            parts.add(transcript.name(turn.speaker()) + (turn.overlap() ? " (overlap)" : "") + ":");
        }
        return String.join(" ", parts);
    }

    private static JSONObject json(Transcript transcript, List<Bookmark> bookmarks, Options options)
            throws JSONException {
        var words = new JSONArray();
        for (Word word : transcript.words) {
            var json = new JSONObject().put("text", word.text()).put("start", word.start())
                .put("end", word.end()).put("overlap", word.overlap()).put("join", word.joined());
            if (options.names()) json.put("speaker", word.speaker()).put("uncertain", word.uncertain());
            words.put(json);
        }
        var marks = new JSONArray();
        for (Bookmark bookmark : bookmarks) marks.put(bookmark.json());
        var out = new JSONObject().put("formatVersion", 2).put("name", options.title())
            .put("complete", options.complete());
        if (options.names()) {
            var names = new JSONObject();
            for (int speaker : transcript.wordCounts().keySet()) names.put("" + speaker, transcript.name(speaker));
            out.put("speakers", names);
        }
        return out.put("bookmarks", marks).put("words", words);
    }

    private static String subtitles(Format format, Transcript transcript, Options options) {
        boolean vtt = format == Format.VTT;
        var out = new StringBuilder(vtt ? "WEBVTT\n\n" : "");
        int number = 1;
        if (!options.complete()) {
            if (vtt) out.append("NOTE ").append(PARTIAL).append("\n\n");
            else out.append(number++).append('\n').append(times(format, 0, 2)).append('\n').append(PARTIAL).append("\n\n");
        }
        for (Turn turn : transcript.turns()) for (Turn cue : cues(turn)) {
            String text = vtt ? escape(cue.text()) : cue.text();
            if (options.names()) {
                String name = transcript.name(cue.speaker());
                text = vtt ? "<v " + escape(name) + ">" + text : name + ": " + text;
            }
            out.append(number++).append('\n').append(times(format, cue.start(), Math.max(cue.end(), cue.start() + 0.1)))
                .append('\n').append(text).append("\n\n");
        }
        return out.toString();
    }

    private static List<Turn> cues(Turn turn) {
        var cues = new ArrayList<Turn>();
        List<Word> cue = new ArrayList<>();
        int length = 0;
        for (Word word : turn.words()) {
            if (!cue.isEmpty() && !word.joined() && (length + word.text().length() >= SUBTITLE_LENGTH
                    || word.end() - cue.get(0).start() > SUBTITLE_SECONDS)) {
                cues.add(new Turn(cue));
                cue = new ArrayList<>();
                length = 0;
            }
            cue.add(word);
            length += word.text().length() + 1;
        }
        cues.add(new Turn(cue));
        return cues;
    }

    private static String times(Format format, double start, double end) {
        return time(format, start) + " --> " + time(format, end);
    }

    private static String time(Format format, double seconds) {
        long ms = Math.round(seconds * 1000);
        return String.format(Locale.ROOT, "%02d:%02d:%02d%s%03d", ms / 3600000, ms / 60000 % 60,
            ms / 1000 % 60, format == Format.VTT ? "." : ",", ms % 1000);
    }

    /** WebVTT has markup; SRT has none. */
    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
