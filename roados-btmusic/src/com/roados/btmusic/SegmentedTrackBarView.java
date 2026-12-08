package com.roados.btmusic;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Apple CarPlay Ultra capsule range/progress bar with segmented hash ticks.
 */
public class SegmentedTrackBarView extends View {

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float progress = 0.0f; // 0..1
    private int accentColor = 0xFFFA2D55;

    public SegmentedTrackBarView(Context context) {
        this(context, null);
    }

    public SegmentedTrackBarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        bgPaint.setColor(0x28FFFFFF);
        tickPaint.setColor(0x40000000);
        tickPaint.setStrokeWidth(2f);
    }

    public void setAccentColor(int color) {
        this.accentColor = color;
        invalidate();
    }

    public void setProgress(float fraction) {
        this.progress = Math.max(0f, Math.min(1f, fraction));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float barH = Math.min(h, 12f);
        float top = (h - barH) / 2f;
        float r = barH / 2f;

        rect.set(0, top, w, top + barH);
        canvas.drawRoundRect(rect, r, r, bgPaint);

        float fillW = Math.max(progress > 0f ? barH : 0f, w * progress);
        if (fillW > 0f) {
            int lighter = mixWhite(accentColor, 0.25f);
            fillPaint.setShader(new LinearGradient(0, 0, fillW, 0, accentColor, lighter, Shader.TileMode.CLAMP));
            rect.set(0, top, fillW, top + barH);
            canvas.drawRoundRect(rect, r, r, fillPaint);
        }

        // Crisp Ultra micro-notches every ~1/28th of bar width
        int notches = 28;
        float step = w / notches;
        for (int i = 1; i < notches; i++) {
            float x = i * step;
            canvas.drawLine(x, top, x, top + barH, tickPaint);
        }
    }

    private static int mixWhite(int color, float ratio) {
        int a = (color >>> 24) & 0xff;
        int r = (int) (((color >> 16) & 0xff) * (1 - ratio) + 255 * ratio);
        int g = (int) (((color >> 8) & 0xff) * (1 - ratio) + 255 * ratio);
        int b = (int) ((color & 0xff) * (1 - ratio) + 255 * ratio);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
