package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class PcmResamplerTest {
    /** One second of a constant signal. */
    private static List<Short> resample(int rate, double value) throws IOException {
        var out = new ArrayList<Short>();
        var resampler = new PcmResampler(rate, out::add);
        for (int n = 0; n < rate; n++) resampler.push(value);
        resampler.finish();
        return out;
    }

    @Test public void oneSecondStaysOneSecond() throws IOException {
        for (int rate : new int[] {8000, 16000, 44100, 48000}) {
            assertEquals(rate + " Hz", 16000, resample(rate, 0.5).size());
        }
    }

    @Test public void levelIsPreserved() throws IOException {
        assertEquals(8192, resample(48000, 0.25).get(0), 1);
    }
}
