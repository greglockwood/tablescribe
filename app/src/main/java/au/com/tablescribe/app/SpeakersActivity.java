package au.com.tablescribe.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * A session's speakers, with those who sound like one person suggested together ({@link People}),
 * so that they can be confirmed and named as a group.
 */
public final class SpeakersActivity extends ScreenActivity {
    private SessionStore store;
    private JSONObject job, campaign;
    private File dir;
    private Transcript transcript;
    private List<SpeakerGrouping.Voice> voices = List.of();
    private List<List<People.Member>> groups = List.of();
    private Map<Integer, Integer> wordCounts = Map.of();
    private AudioPlayer player;

    static Intent intent(Context context, String session) {
        return new Intent(context, SpeakersActivity.class).putExtra("id", session);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new SessionStore(this);
        try {
            job = store.get(getIntent().getStringExtra("id"));
            dir = store.dir(job.getString("id"));
        } catch (IOException | JSONException | RuntimeException e) {
            toast("Cannot open the session");
            finish();
            return;
        }
        attempt(() -> {
            Library library = Library.open(this);
            if (library != null) campaign = library.campaigns().optJSONObject(job.optString("campaign"));
        });
        add(page(), label("Comparing voices…", 16, MUTED, false), 0);
        load();
    }

    @Override protected void onStop() {
        if (player != null) player.release();
        player = null;
        super.onStop();
    }

    private void load() {
        inBackground(() -> {
            var read = Transcript.read(dir);
            var data = new VoiceData(dir, VoiceCipher.ofDevice());
            data.migrate();
            voices = data.read();
            groups = People.suggest(read, voices, people());
            wordCounts = read.wordCounts();
            transcript = read;
        }, this::show);
    }

    /** How many people were there: as entered, or else as many as the campaign has. */
    private int people() {
        int entered = SessionStore.people(job);
        return entered > 0 || campaign == null ? entered : Library.people(campaign);
    }

    private void show() {
        LinearLayout page = page();
        add(page, label("Speakers", 26, INK, true), 0);
        add(page, label(job.optString("name"), 16, INK, true), 0);
        int people = people();
        add(page, button(people == 0 ? "Number of people: not known" : "Number of people: " + people,
            false, this::askPeople), 8);
        add(page, label(explanation(people), 14, MUTED, false), 4);
        if (transcript.hasEarlierSpeakers()) showIdentifyAgain(page);
        for (List<People.Member> group : groups) showGroup(page, group);
        if (wordCounts.containsKey(0)) showUnassigned(page);
    }

    private String explanation(int people) {
        if (voices.isEmpty()) {
            return "This session has no voice data, so speakers who sound alike cannot be suggested. "
                + "You can still name and merge them.";
        }
        String text = "Speakers who sound alike are suggested as one person. Listen, untick who does not belong, "
            + "then confirm.";
        long heard = People.count(groups, wordCounts);
        if (people > 0 && heard > people) {
            text += "\n\n" + heard + " voices were heard for " + people + " people. Someone may have put on a voice "
                + "for a character, or been taken for two people. TableScribe cannot tell whose voice that is: "
                + "listen to it, then use “Same person as…”.";
        }
        return text;
    }

    private void askPeople() {
        String current = people() == 0 ? "" : "" + people();
        ask("How many people were there? (0 = not known)", current, InputType.TYPE_CLASS_NUMBER, typed -> attempt(() -> {
            job = store.get(job.getString("id"));
            store.save(job.put("people", MainActivity.number(typed)));
            load();
        }));
    }

    /** For sessions of version 0.1.0, which kept too little to correct its speakers from. */
    private void showIdentifyAgain(LinearLayout page) {
        LinearLayout card = column(WHITE, 16);
        add(page, card, 12);
        add(card, label("An earlier version of TableScribe decided who speaks here. It confused more speakers and left "
            + "more words unassigned. This version can listen to the audio again; the words, your corrections and "
            + "names stay.", 14, INK, false), 0);
        add(card, button("Identify speakers again", false, () -> confirm("Identify speakers again?",
            "This needs the original audio and can take nearly as long as transcribing it did. The speakers "
                + "you merged stay merged.", "Start", () -> attempt(() -> {
                    TranscriptionService.identifyAgain(this, store, store.get(job.getString("id")));
                    finish();
                }))), 8);
    }

    private void showGroup(LinearLayout page, List<People.Member> group) {
        LinearLayout card = column(WHITE, 16);
        add(page, card, 12);
        int first = group.get(0).speaker();
        var ticks = new ArrayList<CheckBox>();
        if (group.size() > 1) add(card, label("One person?", 14, MUTED, false), 0);
        for (People.Member member : group) {
            int speaker = member.speaker();
            String text = transcript.name(speaker) + " · " + wordCounts.getOrDefault(speaker, 0) + " words"
                + (member.sure() ? "" : " · less sure");
            View name;
            if (speaker == first) {
                name = label(text, 17, INK, true);
            } else {
                var tick = new CheckBox(this);
                tick.setText(text);
                tick.setTextColor(INK);
                tick.setMinHeight(dp(48));
                tick.setChecked(true);
                ticks.add(tick);
                name = tick;
            }
            addRow(card, name, listenButton(speaker));
        }
        if (group.size() > 1) {
            add(card, button("Confirm: one person", true, () -> {
                int person = confirmGroup(group, ticks, first);
                if (transcript.personName(person) == null) askName(person);
            }), 8);
        } else {
            add(card, button("Name", false, () -> askName(first)), 4);
        }
        if (groups.size() > 1) {
            add(card, button("Same person as…", false, () -> chooseSpeaker("Same person as", first,
                other -> confirmGroup(group, ticks, other))), 4);
        }
        add(card, button("More…", false, () -> showMore(first)), 4);
    }

    private void addRow(LinearLayout card, View name, View button) {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(button, new LinearLayout.LayoutParams(-2, -2));
        add(card, row, 4);
    }

    private Button listenButton(int speaker) {
        Button listen = button("Listen", false, () -> listen(speaker));
        listen.setContentDescription("Listen to " + transcript.name(speaker));
        return listen;
    }

    private void showUnassigned(LinearLayout page) {
        LinearLayout card = column(WHITE, 16);
        add(page, card, 12);
        add(card, label("Unassigned · " + wordCounts.get(0) + " words", 17, INK, true), 0);
        add(card, label("Nobody's voice was clear enough here, or several people spoke at once.", 14, MUTED, false), 0);
        add(card, button("Show these turns", false, () -> showTurns(0)), 8);
        add(card, button("Assign all of these words to…", false, () -> chooseSpeaker("Assign to", 0,
            speaker -> change(() -> transcript.corrections.merge(0, speaker)))), 4);
        if (transcript.corrections.hasMerged(0)) {
            add(card, button("Undo merging", false, () -> change(() -> transcript.corrections.unmerge(0))), 4);
        }
    }

    /**
     * Makes one person of another speaker, the first speaker of the group and those who are ticked.
     * Those who are not ticked are no longer suggested as the same person.
     *
     * @return the speaker that remains: one with a name, if any has
     */
    private int confirmGroup(List<People.Member> group, List<CheckBox> ticks, int other) {
        var same = new ArrayList<>(List.of(other, group.get(0).speaker()));
        var different = new ArrayList<Integer>();
        for (int i = 0; i < ticks.size(); i++) {
            (ticks.get(i).isChecked() ? same : different).add(group.get(i + 1).speaker());
        }
        int person = same.stream().filter(speaker -> transcript.personName(speaker) != null).findFirst().orElse(other);
        change(() -> {
            for (int speaker : same) transcript.corrections.merge(speaker, person);
            for (int speaker : different) {
                if (speaker != person) transcript.corrections.keepApart(speaker, person);
            }
        });
        return person;
    }

    /** Applies a change to who is who, saves it and suggests anew. */
    private void change(Task change) {
        attempt(() -> {
            change.run();
            transcript.corrections.write(dir);
            sessionChanged(store, job.getString("id"));
            load();
        });
    }

    private void listen(int speaker) {
        Transcript.Turn sample = transcript.sample(speaker);
        if (sample == null) {
            toast("This speaker never talks alone");
            return;
        }
        attempt(() -> {
            if (player == null) {
                player = new AudioPlayer(this, store, job, () -> {
                    player = null;
                    toast("Cannot play the audio. It may have been moved or deleted.");
                });
            }
            player.play(sample.start(), sample.end());
        });
    }

    private void showTurns(int speaker) {
        startActivity(TranscriptActivity.intent(this, job.optString("id"), speaker));
    }

    private void askName(int speaker) {
        var names = new ArrayList<String>();
        if (campaign != null) {
            names.addAll(Library.playerNames(campaign));
            names.addAll(Library.characterNames(campaign));
        }
        names.add("Another name…");
        if (names.size() == 1) typeName(speaker);
        else choose("Who is " + transcript.name(speaker) + "?", names, which -> {
            if (which == names.size() - 1) typeName(speaker);
            else setName(speaker, names.get(which));
        });
    }

    private void typeName(int speaker) {
        attempt(() -> ask("Name (empty to remove)", Transcript.names(dir).getOrDefault(speaker, ""),
            name -> setName(speaker, name)));
    }

    private void setName(int speaker, String name) {
        change(() -> {
            Map<Integer, String> names = Transcript.names(dir);
            names.put(speaker, name);
            Transcript.saveNames(dir, names);
        });
    }

    private void showMore(int speaker) {
        var titles = new ArrayList<>(List.of("Name", "Show only these turns"));
        var actions = new ArrayList<Runnable>(List.of(() -> askName(speaker), () -> showTurns(speaker)));
        if (transcript.corrections.hasMerged(speaker)) {
            titles.add("Undo merging");
            actions.add(() -> change(() -> transcript.corrections.unmerge(speaker)));
        }
        if (!transcript.voicesOf(speaker, voices).isEmpty()) {
            titles.add("Split into two voices");
            actions.add(() -> split(speaker));
            if (campaign != null) {
                titles.add("Recognise this person in later sessions…");
                actions.add(() -> startActivity(VoicesActivity.fromSession(
                    this, job.optString("campaign"), job.optString("id"), speaker)));
            }
        }
        choose(transcript.name(speaker), titles, which -> actions.get(which).run());
    }

    private void split(int speaker) {
        var second = SpeakerGrouping.split(transcript.voicesOf(speaker, voices));
        var moved = new ArrayList<Corrections.Position>();
        for (Transcript.Word word : transcript.words) {
            if (word.speaker() == speaker && second.contains(word.segment())) moved.add(word.position());
        }
        if (moved.isEmpty()) {
            toast("No second voice can be told apart. You can still change the speaker of single turns.");
            return;
        }
        int other = transcript.newSpeaker();
        confirm("Split into two voices?", moved.size() + " words go to a new speaker, Speaker " + other
                + ". Listen to both afterwards: the split is a guess. Merging undoes it.", "Split",
            () -> change(() -> {
                transcript.corrections.setSpeaker(moved, other);
                transcript.corrections.keepApart(speaker, other);
            }));
    }

    /** Offers all other speakers, those with names first. */
    private void chooseSpeaker(String title, int except, IntConsumer then) {
        var speakers = new ArrayList<>(transcript.speakers());
        speakers.remove((Integer) except);
        speakers.sort(Comparator.comparing((Integer speaker) -> transcript.personName(speaker) == null)
            .thenComparing(speaker -> -wordCounts.getOrDefault(speaker, 0)));
        var titles = new ArrayList<String>();
        for (int speaker : speakers) {
            titles.add(transcript.name(speaker) + " · " + wordCounts.getOrDefault(speaker, 0) + " words");
        }
        choose(title, titles, which -> then.accept(speakers.get(which)));
    }
}
