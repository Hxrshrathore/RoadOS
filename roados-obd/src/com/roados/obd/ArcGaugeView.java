package com.roados.obd;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Apple CarPlay Ultra instrument cluster radial dial:
 * - Translucent radial gradient wedge sweep (like Yellow/Blue/Crimson/Emerald CarPlay Ultra dials)
 * - 60 precision perimeter tick marks that illuminate dynamically behind the sweep
 * - Crisp animated instrument needle with machined hub cap (in needle mode)
 * - Optional bottom bezel crescent indicator & secondary metric readout
 * - 60fps cubic ease-out interpolation
 */
public class ArcGaugeView extends View {
    public static final int STYLE_SECTOR_NEEDLE = 0;
    public static final int STYLE_TICK_RING = 1;

    private static final float START_ANGLE = 135f;
    private static final float TOTAL_SWEEP = 270f;

    private final Paint bezelFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outerHairlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sectorFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valueArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickOffPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickOnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needleAccentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hubCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomValuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPrimary = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textTitle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textUnit = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textBottom = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF ringRect = new RectF();
    private final RectF sectorRect = new RectF();
    private final RectF outerRect = new RectF();

    private final PathInterpolator easeOut = new PathInterpolator(0.22f, 1f, 0.36f, 1f);
    private ValueAnimator animator;

    private int dialStyle = STYLE_SECTOR_NEEDLE;
    private String title = "RPM";
    private String unit = "x1000";
    private String bottomLabel = "";
    private float bottomFraction = 0f;
    private boolean showNeedle = true;

    private float minVal = 0f;
    private float maxVal = 7000f;
    private float warnStart = 5800f;
    private float targetVal = 0f;
    private float animatedVal = 0f;
    private boolean integerMode = true;
    private int accentColor = Color.parseColor("#2D6BFF");
    private int accentHighlight = Color.parseColor("#64D2FF");
    private int warnColor = Color.parseColor("#FF453A");

    private float lastGradCx = -1f;
    private float lastGradCy = -1f;
    private float lastGradR = -1f;
    private SweepGradient ringGradient;
    private SweepGradient warnGradient;

    public ArcGaugeView(Context context) {
        super(context);
        init();
    }

    public ArcGaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        bezelFillPaint.setStyle(Paint.Style.FILL);
        bezelFillPaint.setColor(Color.parseColor("#111114"));

        outerHairlinePaint.setStyle(Paint.Style.STROKE);
        outerHairlinePaint.setColor(Color.parseColor("#26FFFFFF"));
        outerHairlinePaint.setStrokeWidth(1.5f);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.BUTT);
        trackPaint.setColor(Color.parseColor("#202026"));

        sectorFillPaint.setStyle(Paint.Style.FILL);

        valueArcPaint.setStyle(Paint.Style.STROKE);
        valueArcPaint.setStrokeCap(Paint.Cap.ROUND);

        tickOffPaint.setStyle(Paint.Style.STROKE);
        tickOffPaint.setStrokeCap(Paint.Cap.ROUND);
        tickOffPaint.setColor(Color.parseColor("#2C2C32"));

        tickOnPaint.setStyle(Paint.Style.STROKE);
        tickOnPaint.setStrokeCap(Paint.Cap.ROUND);

        needlePaint.setStyle(Paint.Style.STROKE);
        needlePaint.setStrokeCap(Paint.Cap.ROUND);
        needlePaint.setColor(Color.parseColor("#FFFFFF"));

        needleAccentPaint.setStyle(Paint.Style.STROKE);
        needleAccentPaint.setStrokeCap(Paint.Cap.ROUND);
        needleAccentPaint.setColor(Color.parseColor("#FF453A"));

        hubPaint.setStyle(Paint.Style.FILL);
        hubPaint.setColor(Color.parseColor("#2C2C32"));

        hubCorePaint.setStyle(Paint.Style.FILL);
        hubCorePaint.setColor(Color.parseColor("#F5F7FA"));

        bottomTrackPaint.setStyle(Paint.Style.STROKE);
        bottomTrackPaint.setStrokeCap(Paint.Cap.ROUND);
        bottomTrackPaint.setColor(Color.parseColor("#26262B"));

        bottomValuePaint.setStyle(Paint.Style.STROKE);
        bottomValuePaint.setStrokeCap(Paint.Cap.ROUND);
        bottomValuePaint.setColor(Color.parseColor("#E5E5EA"));

        textPrimary.setColor(Color.parseColor("#FFFFFF"));
        textPrimary.setTextAlign(Paint.Align.CENTER);
        textPrimary.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        textTitle.setColor(Color.parseColor("#8E8E93"));
        textTitle.setTextAlign(Paint.Align.CENTER);
        textTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textTitle.setLetterSpacing(0.12f);

        textUnit.setColor(Color.parseColor("#9A9AA0"));
        textUnit.setTextAlign(Paint.Align.CENTER);
        textUnit.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        textBottom.setColor(Color.parseColor("#D1D1D6"));
        textBottom.setTextAlign(Paint.Align.CENTER);
        textBottom.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public void configure(String title, String unit, float minVal, float maxVal, float warnStart, int accentColor) {
        this.title = title;
        this.unit = unit;
        this.minVal = minVal;
        this.maxVal = maxVal;
        this.warnStart = warnStart;
        this.accentColor = accentColor;
        this.accentHighlight = mixBright(accentColor);
        this.integerMode = (maxVal > 120f);
        this.lastGradCx = -1f;
        invalidate();
    }

    public void setDialStyle(int style, boolean showNeedle) {
        this.dialStyle = style;
        this.showNeedle = showNeedle;
        invalidate();
    }

    public void setAccentColor(int accentColor) {
        this.accentColor = accentColor;
        this.accentHighlight = mixBright(accentColor);
        this.lastGradCx = -1f;
        invalidate();
    }

    public void setBottomMetric(String label, float fraction) {
        this.bottomLabel = label != null ? label : "";
        this.bottomFraction = Math.max(0f, Math.min(1f, fraction));
        invalidate();
    }

    public void setValue(float value, String ignoredFormatted) {
        float clamped = Math.max(minVal, Math.min(maxVal, value));
        if (Math.abs(clamped - targetVal) < 0.25f) return;
        targetVal = clamped;

        if (animator != null) animator.cancel();
        final float startVal = animatedVal;
        animator = ValueAnimator.ofFloat(startVal, targetVal);
        animator.setDuration(260);
        animator.setInterpolator(easeOut);
        animator.addUpdateListener(anim -> {
            animatedVal = (Float) anim.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float size = Math.min(w, h) - 10f;
        if (size <= 32f) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float rOuter = size / 2f;
        float tickRingR = rOuter - size * 0.045f;
        float sectorOuterR = tickRingR - size * 0.025f;
        float ringStroke = Math.max(4f, size * 0.032f);

        outerRect.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter);
        ringRect.set(cx - tickRingR, cy - tickRingR, cx + tickRingR, cy + tickRingR);
        sectorRect.set(cx - sectorOuterR, cy - sectorOuterR, cx + sectorOuterR, cy + sectorOuterR);

        ensureShaders(cx, cy, rOuter);

        // 1. Deep dark cluster bezel disc + crisp outer hairline
        canvas.drawCircle(cx, cy, rOuter, bezelFillPaint);
        canvas.drawCircle(cx, cy, rOuter - 1f, outerHairlinePaint);

        float frac = (maxVal > minVal) ? ((animatedVal - minVal) / (maxVal - minVal)) : 0f;
        frac = Math.max(0f, Math.min(1f, frac));
        float sweep = frac * TOTAL_SWEEP;
        boolean inWarn = animatedVal >= warnStart;
        int liveColor = inWarn ? warnColor : accentColor;

        // 2. Signature Apple CarPlay Ultra radial gradient wedge fill under the needle/sweep
        if (sweep > 0.8f) {
            int centerCol = withAlpha(liveColor, dialStyle == STYLE_SECTOR_NEEDLE ? 18 : 10);
            int midCol = withAlpha(liveColor, dialStyle == STYLE_SECTOR_NEEDLE ? 95 : 55);
            int edgeCol = withAlpha(liveColor, dialStyle == STYLE_SECTOR_NEEDLE ? 195 : 130);
            sectorFillPaint.setShader(new RadialGradient(
                    cx, cy, sectorOuterR,
                    new int[]{0x00000000, centerCol, midCol, edgeCol},
                    new float[]{0.24f, 0.45f, 0.78f, 1.0f},
                    Shader.TileMode.CLAMP));
            canvas.drawArc(sectorRect, START_ANGLE, sweep, true, sectorFillPaint);
            sectorFillPaint.setShader(null);
        }

        // 3. Recessed dark inner dial shadow overlay so center typography always pops cleanly
        if (dialStyle == STYLE_SECTOR_NEEDLE) {
            Paint innerMask = new Paint(Paint.ANTI_ALIAS_FLAG);
            innerMask.setColor(0xD9101013);
            canvas.drawCircle(cx, cy, sectorOuterR * 0.56f, innerMask);
        } else {
            Paint innerMask = new Paint(Paint.ANTI_ALIAS_FLAG);
            innerMask.setColor(0xEB101013);
            canvas.drawCircle(cx, cy, sectorOuterR * 0.66f, innerMask);
        }

        // 4. Precision 60 radial perimeter tick marks (lit dynamically behind sweep!)
        int totalTicks = 56;
        float tickLenMajor = size * 0.068f;
        float tickLenMinor = size * 0.044f;
        tickOffPaint.setStrokeWidth(Math.max(1.6f, size * 0.010f));
        tickOnPaint.setStrokeWidth(Math.max(2.0f, size * 0.012f));

        for (int i = 0; i <= totalTicks; i++) {
            float tickFrac = (float) i / totalTicks;
            boolean lit = tickFrac <= frac + 0.004f && frac > 0.005f;
            boolean major = (i % 7 == 0);
            double rad = Math.toRadians(START_ANGLE + TOTAL_SWEEP * tickFrac);
            float r2 = tickRingR;
            float r1 = r2 - (major ? tickLenMajor : tickLenMinor);

            if (lit) {
                tickOnPaint.setColor(major ? Color.WHITE : withAlpha(inWarn ? warnColor : accentHighlight, 235));
            }
            canvas.drawLine(
                    cx + (float) (Math.cos(rad) * r1),
                    cy + (float) (Math.sin(rad) * r1),
                    cx + (float) (Math.cos(rad) * r2),
                    cy + (float) (Math.sin(rad) * r2),
                    lit ? tickOnPaint : tickOffPaint);
        }

        // 5. Outer rim glowing arc
        valueArcPaint.setStrokeWidth(ringStroke);
        trackPaint.setStrokeWidth(ringStroke);
        canvas.drawArc(ringRect, START_ANGLE, TOTAL_SWEEP, false, trackPaint);
        if (sweep > 0.8f) {
            valueArcPaint.setShader(inWarn ? warnGradient : ringGradient);
            canvas.drawArc(ringRect, START_ANGLE, sweep, false, valueArcPaint);
            valueArcPaint.setShader(null);
        }

        // 6. Optional precision needle pointer (CarPlay Ultra speedometer / tach look)
        if (showNeedle) {
            double needleRad = Math.toRadians(START_ANGLE + sweep);
            float nStart = sectorOuterR * 0.34f;
            float nEnd = sectorOuterR * 0.94f;
            needlePaint.setStrokeWidth(Math.max(2.6f, size * 0.016f));
            needleAccentPaint.setStrokeWidth(Math.max(3.0f, size * 0.018f));
            canvas.drawLine(
                    cx + (float) (Math.cos(needleRad) * nStart),
                    cy + (float) (Math.sin(needleRad) * nStart),
                    cx + (float) (Math.cos(needleRad) * (nEnd * 0.82f)),
                    cy + (float) (Math.sin(needleRad) * (nEnd * 0.82f)),
                    needlePaint);
            canvas.drawLine(
                    cx + (float) (Math.cos(needleRad) * (nEnd * 0.78f)),
                    cy + (float) (Math.sin(needleRad) * (nEnd * 0.78f)),
                    cx + (float) (Math.cos(needleRad) * nEnd),
                    cy + (float) (Math.sin(needleRad) * nEnd),
                    inWarn ? needleAccentPaint : needlePaint);
        }

        // 7. Center typography
        String numText = integerMode
                ? String.valueOf(Math.round(animatedVal))
                : String.valueOf(Math.round(animatedVal));
        textTitle.setTextSize(size * 0.062f);
        canvas.drawText(title, cx, cy - size * 0.145f, textTitle);

        textPrimary.setTextSize(size * 0.255f);
        canvas.drawText(numText, cx, cy + size * 0.072f, textPrimary);

        textUnit.setTextSize(size * 0.068f);
        canvas.drawText(unit, cx, cy + size * 0.175f, textUnit);

        // 8. Bottom bezel crescent metric (matches bottom arc inside Apple CarPlay Ultra gauges)
        if (!bottomLabel.isEmpty()) {
            float bStroke = Math.max(3f, size * 0.022f);
            bottomTrackPaint.setStrokeWidth(bStroke);
            bottomValuePaint.setStrokeWidth(bStroke);
            canvas.drawArc(ringRect, 62f, 56f, false, bottomTrackPaint);
            float bSweep = 56f * bottomFraction;
            if (bSweep > 0.5f) {
                bottomValuePaint.setColor(accentHighlight);
                canvas.drawArc(ringRect, 62f + (56f - bSweep) / 2f, bSweep, false, bottomValuePaint);
            }
            textBottom.setTextSize(size * 0.062f);
            canvas.drawText(bottomLabel, cx, cy + size * 0.345f, textBottom);
        }
    }

    private void ensureShaders(float cx, float cy, float r) {
        if (Math.abs(cx - lastGradCx) < 1f && Math.abs(cy - lastGradCy) < 1f && Math.abs(r - lastGradR) < 1f && ringGradient != null) {
            return;
        }
        lastGradCx = cx;
        lastGradCy = cy;
        lastGradR = r;
        Matrix m = new Matrix();
        m.setRotate(START_ANGLE, cx, cy);

        ringGradient = new SweepGradient(cx, cy,
                new int[]{withAlpha(accentColor, 200), accentColor, accentHighlight, accentHighlight},
                new float[]{0f, 0.35f, 0.72f, 1f});
        ringGradient.setLocalMatrix(m);

        warnGradient = new SweepGradient(cx, cy,
                new int[]{accentColor, Color.parseColor("#FF9F0A"), warnColor, warnColor},
                new float[]{0f, 0.45f, 0.78f, 1f});
        warnGradient.setLocalMatrix(m);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int mixBright(int color) {
        int r = Math.min(255, Color.red(color) + 75);
        int g = Math.min(255, Color.green(color) + 70);
        int b = Math.min(255, Color.blue(color) + 55);
        return Color.rgb(r, g, b);
    }
}
