package au.com.tablescribe.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;

final class NativeEngine implements AutoCloseable {
    static { System.loadLibrary("tablescribe"); }
    private long handle;
    NativeEngine(File models) {
        handle = open(new File(models,"asr.tzf").getPath(), new File(models,"vad.onnx").getPath(),
            new File(models,"segmentation.onnx").getPath(),new File(models,"embedding.onnx").getPath());
        if (handle == 0) throw new IllegalStateException("Native engine failed to initialise");
    }
    JSONArray transcribe(float[] audio, String vocabulary) throws Exception {
        return new JSONArray(new String(asr(handle,audio,vocabulary), StandardCharsets.UTF_8));
    }
    float[] diarise(float[] audio) { return segments(handle,audio); }
    float[] embedding(float[] audio) { return embed(handle,audio); }
    public void close() { if (handle != 0) { destroy(handle); handle=0; } }
    private static native long open(String asr, String vad, String segmentation, String embedding);
    private static native byte[] asr(long handle,float[] audio,String vocabulary);
    private static native float[] segments(long handle,float[] audio);
    private static native float[] embed(long handle,float[] audio);
    private static native void destroy(long handle);
}
