package au.com.tablescribe.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

final class NativeEngine implements AutoCloseable {
    static { System.loadLibrary("tablescribe"); }
    private long handle;
    NativeEngine(File models) {
        handle = open(new File(models,"asr.tzf").getPath(), new File(models,"vad.onnx").getPath(),
            new File(models,"segmentation.onnx").getPath(),new File(models,"embedding.onnx").getPath());
        if (handle == 0) throw new IllegalStateException("Native engine failed to initialise");
    }
    /** Recognised words as {text, start, end, join}, favouring the given vocabulary terms. */
    JSONArray transcribe(float[] audio, List<String> vocabulary) throws JSONException {
        byte[] phrases = String.join("\n", vocabulary).getBytes(StandardCharsets.UTF_8);
        return new JSONArray(new String(asr(handle, audio, phrases), StandardCharsets.UTF_8));
    }
    float[] diarise(float[] audio) { return segments(handle,audio); }
    /**
     * The voices of the segments that have enough clear speech.
     *
     * @param offset the time in the recording where the audio starts
     */
    List<SpeakerGrouping.Voice> voices(float[] audio, List<Segments.Segment> segments, int window, double offset) {
        var voices = new ArrayList<SpeakerGrouping.Voice>();
        for (int i = 0; i < segments.size(); i++) {
            float[] clear = Segments.clearSpeech(audio, segments, i);
            if (clear.length == 0) continue;
            float[] vector = embed(handle, clear);
            if (!SpeakerGrouping.usable(vector)) continue;
            voices.add(new SpeakerGrouping.Voice(new SpeakerGrouping.Key(window, i), offset + segments.get(i).start(),
                offset + segments.get(i).end(), clear.length / (double) Segments.RATE, vector));
        }
        return voices;
    }
    public void close() { if (handle != 0) { destroy(handle); handle=0; } }
    private static native long open(String asr, String vad, String segmentation, String embedding);
    private static native byte[] asr(long handle,float[] audio,byte[] phrases);
    private static native float[] segments(long handle,float[] audio);
    private static native float[] embed(long handle,float[] audio);
    private static native void destroy(long handle);
}
