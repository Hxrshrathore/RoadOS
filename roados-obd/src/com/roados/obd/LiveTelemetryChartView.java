package com.roados.obd;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/**
 * Animated real-time Apple CarPlay Ultra telemetry curve chart.
 * Smoothly plots rolling RPM (cobalt/cyan) and Throttle % (warm amber) samples
 * with cubic Bezier curves, translucent gradient fill, and live pulse cursor.
 */
public class LiveTelemetryChartView extends View {
    private static final int CAP = 48;

    private final float[] rpmHist = new float[CAP];
    private final float[] thrHist = new float[CAP];
    private int count = 0;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineRpm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillRpm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineThr = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path linePath = new Path();
    private final Path fillPath = new Path();
    private final Path thrPath = new Path();

    private int primaryColor = Color.parseColor("#2D6BFF");
    private int secondaryColor = Color.parseColor("#FF9F0A");

    public LiveTelemetryChartView(Context context) {
        this(context, null);
    }

    public LiveTelemetryChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        gridPaint.setColor(Color.parseColor("#20FFFFFF"));
        gridPaint.setStrokeWidth(1.2f);

        lineRpm.setStyle(Paint.Style.STROKE);
        lineRpm.setStrokeWidth(3.2f);
        lineRpm.setStrokeCap(Paint.Cap.ROUND);
        lineRpm.setColor(primaryColor);

        fillRpm.setStyle(Paint.Style.FILL);

        lineThr.setStyle(Paint.Style.STROKE);
        lineThr.setStrokeWidth(2.4f);
        lineThr.setStrokeCap(Paint.Cap.ROUND);
        lineThr.setColor(secondaryColor);

        dotPaint.setStyle(Paint.Style.FILL);
        dotGlowPaint.setStyle(Paint.Style.FILL);

        labelPaint.setTextSize(10.5f * getResources().getDisplayMetrics().density);
        labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public void setPrimaryColor(int color) {
        this.primaryColor = color;
        lineRpm.setColor(color);
        invalidate();
    }

    public void pushSample(float rpmNorm, float throttleNorm) {
        rpmNorm = Math.max(0f, Math.min(1f, rpmNorm));
        throttleNorm = Math.max(0f, Math.min(1f, throttleNorm));
        if (count < CAP) {
            rpmHist[count] = rpmNorm;
            thrHist[count] = throttleNorm;
            count++;
        } else {
            System.arraycopy(rpmHist, 1, rpmHist, 0, CAP - 1);
            System.arraycopy(thrHist, 1, thrHist, 0, CAP - 1);
            rpmHist[CAP - 1] = rpmNorm;
            thrHist[CAP - 1] = throttleNorm;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 20 || h <= 20) return;

        float padTop = 20f;
        float padBot = 10f;
        float graphH = h - padTop - padBot;

        // Subtle horizontal + vertical grid ticks (Apple Health / CarPlay chart style)
        for (int g = 0; g <= 2; g++) {
            float y = padTop + graphH * (g / 2f);
            canvas.drawLine(0, y, w, y, gridPaint);
        }
        for (int vx = 1; vx < 8; vx++) {
            float x = w * (vx / 8f);
            canvas.drawLine(x, h - 6f, x, h, gridPaint);
        }

        // Top inline legend
        labelPaint.setColor(Color.parseColor("#8E8E93"));
        canvas.drawText("LIVE TELEMETRY", 2f, 13f, labelPaint);
        labelPaint.setColor(primaryColor);
        canvas.drawText("• RPM", w - 110f, 13f, labelPaint);
        labelPaint.setColor(secondaryColor);
        canvas.drawText("• THR", w - 52f, 13f, labelPaint);

        int n = Math.max(2, count);
        linePath.reset();
        fillPath.reset();
        thrPath.reset();

        float lastX = 0f, lastRpmY = padTop + graphH, lastThrY = padTop + graphH;
        for (int i = 0; i < n; i++) {
            int idx = count < 2 ? 0 : i;
            float x = (n <= 1) ? 0f : (w - 8f) * ((float) i / (CAP - 1));
            float ry = padTop + graphH * (1f - (count < 1 ? 0f : rpmHist[idx]));
            float ty = padTop + graphH * (1f - (count < 1 ? 0f : thrHist[idx]));

            if (i == 0) {
                linePath.moveTo(x, ry);
                fillPath.moveTo(x, padTop + graphH);
                fillPath.lineTo(x, ry);
                thrPath.moveTo(x, ty);
            } else {
                float midX = (lastX + x) / 2f;
                linePath.cubicTo(midX, lastRpmY, midX, ry, x, ry);
                fillPath.cubicTo(midX, lastRpmY, midX, ry, x, ry);
                thrPath.cubicTo(midX, lastThrY, midX, ty, x, ty);
            }
            lastX = x;
            lastRpmY = ry;
            lastThrY = ty;
        }
        fillPath.lineTo(lastX, padTop + graphH);
        fillPath.close();

        fillRpm.setShader(new LinearGradient(0, padTop, 0, padTop + graphH,
                Color.argb(95, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)),
                0x05000000, Shader.TileMode.CLAMP));
        canvas.drawPath(fillPath, fillRpm);
        fillRpm.setShader(null);

        canvas.drawPath(thrPath, lineThr);
        canvas.drawPath(linePath, lineRpm);

        // Glowing right-edge live cursor dot
        dotGlowPaint.setColor(Color.argb(90, Color.red(primaryColor), Color.green(primaryColor), Color.blue(primaryColor)));
        canvas.drawCircle(lastX, lastRpmY, 9f, dotGlowPaint);
        dotPaint.setColor(Color.WHITE);
        canvas.drawCircle(lastX, lastRpmY, 4.2f, dotPaint);
    }
}
