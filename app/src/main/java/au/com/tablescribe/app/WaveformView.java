package au.com.tablescribe.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * Draws a {@link Waveform}. Heights are on a fixed scale from -60 to 0 dBFS, so quiet speech across
 * a table is visible while the picture never hides how loud the recording really is.
 */
final class WaveformView extends View {
    static final double FLOOR_DB = -60;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float step, thickness;
    private Waveform waveform;
    private int seconds = 30;
    private float[] low = new float[0], high = new float[0];

    WaveformView(Context context) {
        super(context);
        float density = getResources().getDisplayMetrics().density;
        step = 4 * density;
        thickness = 2.5f * density;
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    void show(Waveform waveform) {
        this.waveform = waveform;
        invalidate();
    }

    void setSeconds(int seconds) {
        this.seconds = seconds;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float middle = getHeight() / 2f;
        paint.setColor(0x18ffffff);
        paint.setStrokeWidth(1);
        canvas.drawLine(0, middle, getWidth(), middle, paint);
        if (waveform == null) return;

        int bars = seconds * Waveform.BARS_PER_SECOND;
        if (low.length != bars) {
            low = new float[bars];
            high = new float[bars];
        }
        long total = waveform.latest(low, high);
        int columns = Math.max(1, (int) (getWidth() / step));
        int perColumn = Math.max(1, bars / columns);
        paint.setColor(0xff6bd6b2);
        paint.setStrokeWidth(thickness);
        // Columns always hold the same bars, so that the picture scrolls instead of flickering.
        int newest = (int) (total % perColumn);
        for (int end = bars - newest, column = 0; end >= perColumn; end -= perColumn, column++) {
            float lowest = 0, highest = 0;
            for (int i = end - perColumn; i < end; i++) {
                lowest = Math.min(lowest, low[i]);
                highest = Math.max(highest, high[i]);
            }
            float x = getWidth() - step * (column + 0.5f + newest / (float) perColumn);
            float up = Math.max(1, middle * fraction(level(highest))), down = Math.max(1, middle * fraction(level(-lowest)));
            canvas.drawLine(x, middle - up, x, middle + down, paint);
        }
    }

    private static double level(float amplitude) {
        return amplitude <= 0 ? FLOOR_DB : 20 * Math.log10(amplitude);
    }

    /** Position of a level on the scale, from 0 to 1. */
    static float fraction(double db) {
        return (float) Math.max(0, Math.min(1, 1 - db / FLOOR_DB));
    }
}
