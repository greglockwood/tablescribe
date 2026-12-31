package au.com.tablescribe.app;

import java.io.IOException;

/** Stateful resample with box-filter downsampling; preserves phase across codec buffers. */
final class PcmResampler {
    interface Sink { void sample(short s) throws IOException; }
    private final double outputWidth;
    private final Sink sink;
    private double fill=0,sum=0;
    PcmResampler(int inputRate,Sink sink) {
        if(inputRate<8000 || inputRate>384000) throw new IllegalArgumentException("Unsupported sample rate");
        outputWidth=inputRate/16000.0; this.sink=sink;
    }
    void push(double mono) throws IOException {
        if(!Double.isFinite(mono)) mono=0;
        double remaining=1;
        while(remaining>1e-9) {
            double taken=Math.min(outputWidth-fill,remaining);
            sum+=mono*taken; fill+=taken; remaining-=taken;
            if(fill>=outputWidth-1e-9) {
                sink.sample((short)Math.round(Math.max(-1,Math.min(1,sum/outputWidth))*32767));
                fill=0; sum=0;
            }
        }
    }
    void finish() throws IOException {
        if(fill>outputWidth/2) sink.sample((short)Math.round(Math.max(-1,Math.min(1,sum/fill))*32767));
        fill=0; sum=0;
    }
}
