package com.roados.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * 60fps Apple Music style animated equalizer bars with ease-out smoothing.
 */
public class EqualizerBarsView extends View {
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final float[] levels = {0.35f, 0.72f, 0.50f, 0.85f, 0.42f};
    private final float[] phases = {0.0f, 1.3f, 2.5f, 3.8f, 5.1f};
    private boolean playing = false;
    private long startMs = System.currentTimeMillis();

    public EqualizerBarsView(Context context) {
        super(context);
        init();
    }

    public EqualizerBarsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        barPaint.setColor(Color.parseColor("#FF375F"));
        barPaint.setStyle(Paint.Style.FILL);
    }

    public void setPlaying(boolean isPlaying) {
        if (this.playing == isPlaying) return;
        this.playing = isPlaying;
        barPaint.setColor(Color.parseColor(isPlaying ? "#FF375F" : "#636366"));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 4f || h <= 4f) return;

        int n = levels.length;
        float gap = w * 0.08f;
        float barW = (w - gap * (n - 1)) / n;
        float r = barW / 2f;

        long elapsed = System.currentTimeMillis() - startMs;
        float t = elapsed / 1000f;

        for (int i = 0; i < n; i++) {
            float target = playing
                    ? (0.28f + 0.68f * (float) Math.abs(Math.sin(t * (2.6 + i * 0.45) + phases[i])))
                    : 0.22f;
            levels[i] += (target - levels[i]) * 0.18f;
            float barH = Math.max(barW, h * levels[i]);
            float left = i * (barW + gap);
            barRect.set(left, h - barH, left + barW, h);
            canvas.drawRoundRect(barRect, r, r, barPaint);
        }

        if (playing) {
            postInvalidateOnAnimation();
        }
    }
}
