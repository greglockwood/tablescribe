package au.com.tablescribe.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The enrolled voices of one campaign: who agreed to be recognised, and how to change or end that.
 *
 * A sample is only ever held in memory. What is kept is its embedding ({@link EnrolledVoices}).
 */
public final class VoicesActivity extends ScreenActivity {
    private static final int LONGEST_SAMPLE = 45;

    private String campaign, campaignName;
    private EnrolledVoices enrolled;
    private EnrolledVoices.Person sampled;
    /** Whether the sample is of a voice put on for a character. */
    private boolean character;
    private volatile boolean sampling;

    static Intent forCampaign(Context context, String campaign) {
        return new Intent(context, VoicesActivity.class).putExtra("campaign", campaign);
    }

    /** To enrol a speaker of a transcript, using voice data that the session already has. */
    static Intent fromSession(Context context, String campaign, String session, int speaker) {
        return forCampaign(context, campaign).putExtra("session", session).putExtra("speaker", speaker);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        campaign = getIntent().getStringExtra("campaign");
        campaignName = campaign;
        attempt(() -> {
            Library library = Library.open(this);
            JSONObject details = library == null ? null : library.campaigns().optJSONObject(campaign);
            if (details != null) campaignName = details.optString("name", campaign);
        });
        try {
            enrolled = EnrolledVoices.open(this);
            show();
        } catch (Exception unreadable) {
            showUnreadable();
        }
    }

    /** A sample is not continued in the background: the person should see that they are recorded. */
    @Override protected void onStop() {
        sampling = false;
        super.onStop();
    }

    private void showUnreadable() {
        LinearLayout page = page();
        add(page, label("Enrolled voices", 26, INK, true), 0);
        add(page, label("The enrolled voices cannot be read, because their file is damaged or its key is gone. "
            + "Transcripts are not affected. To use enrolled voices again, delete them and enrol everyone anew.",
            15, INK, false), 8);
        add(page, button("Delete all enrolled voices", true, () -> attempt(() -> {
            EnrolledVoices.forget(this);
            enrolled = EnrolledVoices.open(this);
            show();
        })), 12);
    }

    private void show() {
        LinearLayout page = page();
        add(page, label("Enrolled voices", 26, INK, true), 0);
        add(page, label(campaignName, 16, INK, true), 0);
        add(page, label("People who agreed can be recognised in later sessions of this campaign. If somebody puts on a "
            + "voice for a character, add a sample of that voice too: it can differ as much as another person's. TableScribe keeps "
            + "an encrypted description of their voice on this phone, not a recording. It is a guess: check it, "
            + "and expect mistakes with noise, acting and similar voices.", 14, MUTED, false), 4);
        boolean fromSession = getIntent().hasExtra("session");
        if (fromSession) {
            add(page, label("Choose whose voice this speaker is.", 16, INK, true), 12);
        }
        for (EnrolledVoices.Person person : enrolled.people(campaign)) {
            long characters = person.samples().stream().filter(EnrolledVoices.Sample::character).count();
            String text = person.name() + (person.enabled() ? "" : " · not recognised now")
                + "\nOwn voice: " + samples(person.samples().size() - characters)
                + " · character's voice: " + samples(characters);
            add(page, button(text, false, () -> {
                if (fromSession) enrolFromSession(person);
                else personMenu(person);
            }), 8);
        }
        add(page, button("Add a person", true, this::askPerson), 16);
    }

    private static String samples(long count) {
        return count == 0 ? "none" : count == 1 ? "1 sample" : count + " samples";
    }

    private void askPerson() {
        var names = new ArrayList<String>();
        attempt(() -> {
            Library library = Library.open(this);
            JSONObject details = library == null ? null : library.campaigns().optJSONObject(campaign);
            if (details != null) names.addAll(Library.playerNames(details));
        });
        names.add("Another name…");
        Consumer<String> add = name -> {
            if (name.isEmpty()) return;
            var person = new EnrolledVoices.Person(
                UUID.randomUUID().toString(), campaign, name, true, System.currentTimeMillis(), List.of());
            if (getIntent().hasExtra("session")) enrolFromSession(person);
            else askConsent(person, () -> askSample(person, false));
        };
        if (names.size() == 1) ask("Name", "", add);
        else choose("Who?", names, which -> {
            if (which == names.size() - 1) ask("Name", "", add);
            else add.accept(names.get(which));
        });
    }

    private void askConsent(EnrolledVoices.Person person, Runnable then) {
        confirm("Does " + person.name() + " agree?", "Ask " + person.name() + ". TableScribe will keep a description "
            + "of their voice, encrypted on this phone, to recognise them in later sessions of " + campaignName
            + ". It is never exported. They can have it deleted at any time; names already in transcripts stay "
            + "until you change them.", person.name() + " agrees", then);
    }

    private void personMenu(EnrolledVoices.Person person) {
        choose(person.name(), List.of("Add a sample of their own voice", "Add a sample of a character's voice", "Delete all samples", "Rename",
            person.enabled() ? "Do not recognise for now" : "Recognise again", "Delete voice"), which -> {
                switch (which) {
                    case 0 -> askConsent(person, () -> askSample(person, false));
                    case 1 -> askConsent(person, () -> askSample(person, true));
                    case 2 -> save(person.withSamples(List.of()));
                    case 3 -> ask("Name", person.name(), name -> {
                        if (!name.isEmpty()) save(person.withName(name));
                    });
                    case 4 -> save(person.withEnabled(!person.enabled()));
                    default -> confirm("Delete " + person.name() + "'s voice?", "They are no longer recognised. Names "
                        + "already in transcripts stay until you change them.", "Delete", () -> attempt(() -> {
                            enrolled.delete(person.id());
                            show();
                        }));
                }
            });
    }

    private void save(EnrolledVoices.Person person) {
        attempt(() -> {
            enrolled.save(person);
            show();
        });
    }

    private void addSamples(EnrolledVoices.Person person, List<EnrolledVoices.Sample> added) {
        var samples = new ArrayList<>(person.samples());
        samples.addAll(added);
        save(person.withSamples(samples));
        toast(person.name() + " is enrolled");
    }

    private void enrolFromSession(EnrolledVoices.Person person) {
        askConsent(person, () -> {
            var samples = new ArrayList<EnrolledVoices.Sample>();
            // The whole transcript is read, which is too slow for the screen's thread.
            inBackground(() -> {
                var store = new SessionStore(this);
                JSONObject job = store.get(getIntent().getStringExtra("session"));
                File dir = store.dir(job.getString("id"));
                var transcript = Transcript.read(dir);
                var voices = transcript.voicesOf(getIntent().getIntExtra("speaker", 0),
                    new VoiceData(dir, VoiceCipher.ofDevice()).read());
                samples.addAll(samples(person, transcript.byRecognisedSpeaker(voices),
                    SessionStore.embeddingModel(job.getString("modelHashes"))));
                if (samples.isEmpty()) {
                    throw new IOException("There is too little clear speech by this speaker. "
                        + (transcript.hasEarlierSpeakers() ? "Identify speakers again first, or record" : "Record")
                        + " a sample instead.");
                }
            }, () -> {
                addSamples(person, samples);
                finish();
            });
        });
    }

    /** One sample for each voice with enough speech. Those unlike the person's own are a character's. */
    private static List<EnrolledVoices.Sample> samples(EnrolledVoices.Person person,
            List<List<SpeakerGrouping.Voice>> voices, String model) {
        People.Sound own = null;
        for (EnrolledVoices.Sample sample : person.samples()) {
            if (!sample.character() && sample.model().equals(model)) own = new People.Sound(sample.vector(), sample.seconds());
        }
        var samples = new ArrayList<EnrolledVoices.Sample>();
        for (var voice : voices) {
            var best = VoiceSample.best(voice);
            if (best.isEmpty()) continue;
            var sound = new People.Sound(SpeakerGrouping.centroid(best), VoiceSample.seconds(best));
            if (own == null) own = sound;
            samples.add(new EnrolledVoices.Sample(model, !People.alike(sound, own), sound.seconds(),
                System.currentTimeMillis(), sound.vector()));
        }
        return samples;
    }

    private void askSample(EnrolledVoices.Person person, boolean character) {
        this.character = character;
        if (!new SessionStore(this).ready()) {
            toast("Import the offline models first");
        } else if (TranscriptionService.runningId != null || RecorderService.active != null) {
            toast("Finish or pause recording and transcribing first");
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            sampled = person;
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
        } else {
            showSample(person);
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED && sampled != null) askSample(sampled, character);
        else toast("TableScribe needs the microphone to record a sample");
    }

    private void showSample(EnrolledVoices.Person person) {
        LinearLayout page = page();
        add(page, label((character ? "Character's voice by " : "Voice of ") + person.name(), 26, INK, true), 0);
        add(page, label("Put the phone where it lies while you play. Then let " + person.name() + " talk alone, in "
            + (character ? "the character's voice" : "their normal voice") + ", for about " + VoiceSample.WANTED + " seconds. The sound is not kept.",
            16, INK, false), 8);
        TextView state = label("", 18, INK, true);
        add(page, state, 12);
        add(page, button("Start sample", true, () -> {
            if (!sampling) record(person, state);
        }), 12);
        add(page, button("Stop", false, () -> sampling = false), 8);
        add(page, button("Cancel", false, () -> {
            sampled = null;
            sampling = false;
            show();
        }), 8);
        sampled = person;
    }

    private void record(EnrolledVoices.Person person, TextView state) {
        sampling = true;
        var verdict = new VoiceSample.Verdict[1];
        var sample = new EnrolledVoices.Sample[1];
        inBackground(() -> {
            float[] audio = listen(state);
            if (sampled == null || isFinishing()) return;
            runOnUiThread(() -> state.setText("Checking the sample…"));
            var store = new SessionStore(this);
            List<SpeakerGrouping.Voice> voices;
            try (var engine = new NativeEngine(store.models)) {
                List<Segments.Segment> segments = Segments.of(engine.diarise(audio), audio.length / (double) Segments.RATE);
                voices = engine.voices(audio, segments, 0, 0);
                verdict[0] = VoiceSample.judge(audio, segments, voices);
            }
            if (!verdict[0].usable()) return;
            sample[0] = new EnrolledVoices.Sample(
                SessionStore.sha256(new File(store.models, SessionStore.EMBEDDING_MODEL)), character,
                VoiceSample.seconds(voices), System.currentTimeMillis(), SpeakerGrouping.centroid(voices));
        }, () -> {
            if (verdict[0] != null) showVerdict(person, verdict[0], sample[0]);
        }, () -> {
            sampling = false;
            state.setText("");
        });
    }

    private void showVerdict(EnrolledVoices.Person person, VoiceSample.Verdict verdict, EnrolledVoices.Sample sample) {
        if (verdict.problems().isEmpty()) {
            addSamples(person, List.of(sample));
            return;
        }
        var dialog = new AlertDialog.Builder(this).setTitle("This sample may not work well")
            .setMessage(String.join("\n\n", verdict.problems())).setNegativeButton("Try again", null);
        if (verdict.usable()) dialog.setPositiveButton("Use it anyway", (d, b) -> addSamples(person, List.of(sample)));
        dialog.show();
    }

    /** Records until stopped, at most {@link #LONGEST_SAMPLE} seconds, into memory. */
    @SuppressLint("MissingPermission") // askSample has checked it.
    private float[] listen(TextView state) throws IOException {
        int size = Math.max(Segments.RATE * 4, AudioRecord.getMinBufferSize(
            Segments.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
        var pcm = new short[LONGEST_SAMPLE * Segments.RATE];
        int length = 0;
        // The same source as RecorderService, so that both hear a voice alike.
        var input = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Segments.RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
        try {
            if (input.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("The microphone is not available");
            input.startRecording();
            while (sampling && length < pcm.length) {
                int count = input.read(pcm, length, Math.min(Segments.RATE / 5, pcm.length - length));
                if (count < 0) throw new IOException("The microphone is not available");
                length += count;
                String text = "● Recording sample: " + length / Segments.RATE + " of " + VoiceSample.WANTED + " seconds";
                runOnUiThread(() -> state.setText(text));
            }
        } finally {
            input.release();
        }
        var audio = new float[length];
        for (int i = 0; i < length; i++) audio[i] = pcm[i] / 32768f;
        Arrays.fill(pcm, (short) 0);
        return audio;
    }
}
