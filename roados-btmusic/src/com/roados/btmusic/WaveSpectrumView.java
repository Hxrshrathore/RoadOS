package com.roados.btmusic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Apple CarPlay Ultra vertical hash-bar audio visualizer.
 * Inspired by crisp segmented dash-cluster meters: animates fluidly at ~33fps
 * when Bluetooth music is playing and settles calmly to baseline notches when paused.
 */
public class WaveSpectrumView extends View {

    private static final int BAR_COUNT = 34;
    private final float[] levels = new float[BAR_COUNT];
    private final float[] targets = new float[BAR_COUNT];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    private int accentColor = 0xFFFA2D55;
    private boolean playing = false;
    private float phase = 0f;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            phase += 0.22f;
            boolean needsMore = false;
            for (int i = 0; i < BAR_COUNT; i++) {
                float tgt;
                if (playing) {
                    double w1 = Math.sin(phase * 1.15 + i * 0.42);
                    double w2 = Math.cos(phase * 1.85 - i * 0.27);
                    double envelope = 0.55 + 0.45 * Math.sin((i / (double) (BAR_COUNT - 1)) * Math.PI);
                    tgt = (float) Math.max(0.16, Math.min(1.0, (0.48 + 0.30 * w1 + 0.22 * w2) * envelope));
                    needsMore = true;
                } else {
                    tgt = 0.14f;
                }
                targets[i] = tgt;
                levels[i] += (targets[i] - levels[i]) * (playing ? 0.32f : 0.18f);
                if (Math.abs(levels[i] - tgt) > 0.01f) needsMore = true;
            }
            invalidate();
            if (needsMore) {
                postDelayed(this, 30);
            }
        }
    };

    public WaveSpectrumView(Context context) {
        this(context, null);
    }

    public WaveSpectrumView(Context context, AttributeSet attrs) {
        super(context, attrs);
        for (int i = 0; i < BAR_COUNT; i++) levels[i] = 0.14f;
    }

    public void setAccentColor(int color) {
        this.accentColor = color;
        invalidate();
    }

    public void setPlaying(boolean isPlaying) {
        if (this.playing != isPlaying) {
            this.playing = isPlaying;
            removeCallbacks(tick);
            post(tick);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (playing) post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float slot = w / BAR_COUNT;
        float barW = Math.max(3f, slot * 0.52f);
        float radius = barW / 2f;
        float cy = h / 2f;

        for (int i = 0; i < BAR_COUNT; i++) {
            float lvl = levels[i];
            float bh = Math.max(barW * 1.4f, h * lvl);
            float left = i * slot + (slot - barW) / 2f;
            float top = cy - bh / 2f;
            float bottom = cy + bh / 2f;

            if (playing) {
                int alpha = (int) (110 + 145 * lvl);
                paint.setColor((accentColor & 0x00FFFFFF) | (alpha << 24));
            } else {
                paint.setColor(0x36FFFFFF);
            }
            barRect.set(left, top, left + barW, bottom);
            canvas.drawRoundRect(barRect, radius, radius, paint);
        }
    }
}
