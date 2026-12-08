package com.roados.obd;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Apple CarPlay Ultra multi-style animated micro widget:
 * - MODE_HASH_BARS: 32 vertical crisp orange/cyan hash bars (like RPM / Throttle meter)
 * - MODE_PILL_SEGMENTS: 10 chunky capsule cells (like Fuel / Range level bar)
 * - MODE_CAPSULE_TRACK: Glowing smooth rounded slider track (like Range / Power bar)
 * - MODE_MICRO_RING: Compact circular thick ring gauge (like 190°F coolant widget)
 */
public class SegmentedBarView extends View {
    public static final int MODE_HASH_BARS = 0;
    public static final int MODE_PILL_SEGMENTS = 1;
    public static final int MODE_CAPSULE_TRACK = 2;
    public static final int MODE_MICRO_RING = 3;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textBig = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textSub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private final PathInterpolator easeOut = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private ValueAnimator animator;

    private int mode = MODE_HASH_BARS;
    private int accentColor = Color.parseColor("#FF6B2B");
    private int accentHighlight = Color.parseColor("#FF9F0A");
    private float targetFraction = 0f;
    private float animFraction = 0f;
    private String ringCenterText = "--";
    private String ringSubText = "";

    public SegmentedBarView(Context context) {
        this(context, null);
    }

    public SegmentedBarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        textBig.setColor(Color.WHITE);
        textBig.setTextAlign(Paint.Align.CENTER);
        textBig.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        textSub.setColor(Color.parseColor("#8E8E93"));
        textSub.setTextAlign(Paint.Align.CENTER);
        textSub.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public void configure(int mode, int accentColor, int accentHighlight) {
        this.mode = mode;
        this.accentColor = accentColor;
        this.accentHighlight = accentHighlight;
        invalidate();
    }

    public void setRingText(String center, String sub) {
        this.ringCenterText = center != null ? center : "--";
        this.ringSubText = sub != null ? sub : "";
        invalidate();
    }

    public void setFraction(float fraction) {
        float clamped = Math.max(0f, Math.min(1f, fraction));
        if (Math.abs(clamped - targetFraction) < 0.005f) return;
        targetFraction = clamped;
        if (animator != null) animator.cancel();
        final float start = animFraction;
        animator = ValueAnimator.ofFloat(start, targetFraction);
        animator.setDuration(260);
        animator.setInterpolator(easeOut);
        animator.addUpdateListener(a -> {
            animFraction = (Float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        switch (mode) {
            case MODE_HASH_BARS:
                drawHashBars(canvas, w, h);
                break;
            case MODE_PILL_SEGMENTS:
                drawPillSegments(canvas, w, h);
                break;
            case MODE_CAPSULE_TRACK:
                drawCapsuleTrack(canvas, w, h);
                break;
            case MODE_MICRO_RING:
                drawMicroRing(canvas, w, h);
                break;
        }
    }

    private void drawHashBars(Canvas canvas, float w, float h) {
        int count = 30;
        float slot = w / count;
        float barW = Math.max(3f, slot * 0.48f);
        float barH = Math.min(h * 0.78f, 24f);
        float top = (h - barH) / 2f;
        float r = barW / 2f;
        float active = animFraction * count;

        for (int i = 0; i < count; i++) {
            float left = i * slot + (slot - barW) / 2f;
            float fillRatio = Math.max(0f, Math.min(1f, active - i));
            if (fillRatio > 0.05f) {
                float pos = (float) i / (count - 1);
                int col = lerpColor(accentColor, accentHighlight, pos);
                paint.setColor(withAlpha(col, (int) (130 + 125 * fillRatio)));
            } else {
                paint.setColor(Color.parseColor("#2A2A2E"));
            }
            rect.set(left, top, left + barW, top + barH);
            canvas.drawRoundRect(rect, r, r, paint);
        }
    }

    private void drawPillSegments(Canvas canvas, float w, float h) {
        int count = 10;
        float slot = w / count;
        float gap = Math.max(3f, slot * 0.18f);
        float pillW = slot - gap;
        float pillH = Math.min(h * 0.85f, 26f);
        float top = (h - pillH) / 2f;
        float r = Math.min(pillW * 0.38f, 8f);
        float active = animFraction * count;

        for (int i = 0; i < count; i++) {
            float left = i * slot + gap / 2f;
            float fillRatio = Math.max(0f, Math.min(1f, active - i));
            if (fillRatio > 0.08f) {
                paint.setColor(lerpColor(Color.parseColor("#2A2A2E"), accentColor, fillRatio));
            } else {
                paint.setColor(Color.parseColor("#2A2A2E"));
            }
            rect.set(left, top, left + pillW, top + pillH);
            canvas.drawRoundRect(rect, r, r, paint);
        }
    }

    private void drawCapsuleTrack(Canvas canvas, float w, float h) {
        float barH = Math.min(h * 0.72f, 20f);
        float top = (h - barH) / 2f;
        float r = barH / 2f;

        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(Color.parseColor("#242428"));
        rect.set(0, top, w, top + barH);
        canvas.drawRoundRect(rect, r, r, trackPaint);

        float fillW = Math.max(animFraction > 0.01f ? barH : 0f, w * animFraction);
        if (fillW > 0f) {
            paint.setShader(new LinearGradient(0, 0, fillW, 0, accentColor, accentHighlight, Shader.TileMode.CLAMP));
            rect.set(0, top, fillW, top + barH);
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
        }
    }

    private void drawMicroRing(Canvas canvas, float w, float h) {
        float size = Math.min(w, h) - 8f;
        if (size <= 16f) return;
        float stroke = Math.max(4f, size * 0.11f);
        float cx = w / 2f;
        float cy = h / 2f;
        float rad = (size - stroke) / 2f;
        rect.set(cx - rad, cy - rad, cx + rad, cy + rad);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(Color.parseColor("#27272C"));
        canvas.drawArc(rect, 130f, 280f, false, trackPaint);

        float sweep = 280f * animFraction;
        if (sweep > 1f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(stroke);
            paint.setColor(accentColor);
            canvas.drawArc(rect, 130f, sweep, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        textBig.setTextSize(size * 0.27f);
        canvas.drawText(ringCenterText, cx, cy + size * 0.08f, textBig);
        if (!ringSubText.isEmpty()) {
            textSub.setTextSize(size * 0.15f);
            canvas.drawText(ringSubText, cx, cy + size * 0.34f, textSub);
        }
    }

    private static int lerpColor(int a, int b, float t) {
        int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    private static int withAlpha(int col, int alpha) {
        return Color.argb(alpha, Color.red(col), Color.green(col), Color.blue(col));
    }
}
