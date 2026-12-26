package com.stadiastudio.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

public class CircularityView extends View {
    private static final int BINS = 36;
    private final float[] maxL = new float[BINS];
    private final float[] maxR = new float[BINS];
    private float lx, ly, rx, ry;

    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public CircularityView(Context context) {
        super(context);
        pStroke.setStyle(Paint.Style.STROKE);
        pText.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    }

    public void updateSticks(float lx, float ly, float rx, float ry) {
        this.lx = lx; this.ly = ly; this.rx = rx; this.ry = ry;
        record(maxL, lx, ly);
        record(maxR, rx, ry);
        invalidate();
    }

    public void reset() {
        for (int i = 0; i < BINS; i++) {
            maxL[i] = 0f;
            maxR[i] = 0f;
        }
        invalidate();
    }

    private void record(float[] bins, float x, float y) {
        float mag = (float) Math.hypot(x, y);
        if (mag < 0.2f) return;
        double ang = Math.atan2(y, x);
        if (ang < 0) ang += Math.PI * 2.0;
        int idx = (int) Math.round((ang / (Math.PI * 2.0)) * BINS) % BINS;
        if (mag > bins[idx]) bins[idx] = Math.min(1.25f, mag);
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float r = Math.min(w * 0.19f, h * 0.34f);
        drawRadar(c, w * 0.27f, h * 0.50f, r, maxL, lx, ly, "Left Stick (LS)");
        drawRadar(c, w * 0.73f, h * 0.50f, r, maxR, rx, ry, "Right Stick (RS)");
    }

    private void drawRadar(Canvas c, float cx, float cy, float r, float[] bins, float x, float y, String title) {
        // Title
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTextSize(26f);
        pText.setColor(0xFFF0F6FC);
        c.drawText(title, cx, cy - r - 38, pText);

        // Background disk
        pFill.setColor(0xFF0D1117);
        c.drawCircle(cx, cy, r * 1.12f, pFill);

        // Grid rings & crosshairs
        pStroke.setColor(0xFF30363D);
        pStroke.setStrokeWidth(2f);
        c.drawCircle(cx, cy, r, pStroke);
        c.drawCircle(cx, cy, r * 0.5f, pStroke);
        c.drawLine(cx - r * 1.08f, cy, cx + r * 1.08f, cy, pStroke);
        c.drawLine(cx, cy - r * 1.08f, cx, cy + r * 1.08f, pStroke);

        // Trace polygon
        int hitCount = 0;
        float errSum = 0f;
        path.reset();
        boolean started = false;
        for (int i = 0; i < BINS; i++) {
            if (bins[i] > 0.2f) {
                hitCount++;
                errSum += Math.abs(bins[i] - 1.0f);
                double ang = (i * Math.PI * 2.0) / BINS;
                float px = cx + (float) Math.cos(ang) * r * bins[i];
                float py = cy + (float) Math.sin(ang) * r * bins[i];
                if (!started) { path.moveTo(px, py); started = true; }
                else path.lineTo(px, py);
            }
        }
        if (hitCount > 3) {
            path.close();
            pFill.setColor(0x2810B981);
            c.drawPath(path, pFill);
            pStroke.setColor(0xFF10B981);
            pStroke.setStrokeWidth(3f);
            c.drawPath(path, pStroke);
        }

        // Outer rim sample dots
        pFill.setColor(0xFF10B981);
        for (int i = 0; i < BINS; i++) {
            if (bins[i] > 0.2f) {
                double ang = (i * Math.PI * 2.0) / BINS;
                float px = cx + (float) Math.cos(ang) * r * bins[i];
                float py = cy + (float) Math.sin(ang) * r * bins[i];
                c.drawCircle(px, py, 3.5f, pFill);
            }
        }

        // Live dot
        pFill.setColor(0xFFFF5238);
        c.drawCircle(cx + x * r, cy + y * r, 9f, pFill);

        // Stats line below
        float avgErr = hitCount > 0 ? (errSum / hitCount) * 100f : 0f;
        pText.setTextSize(20f);
        pText.setColor(0xFF8B949E);
        c.drawText(String.format("Raw: (%.2f, %.2f)   •   Trace: %d/%d   •   Avg Err: %.1f%%",
                x, y, hitCount, BINS, avgErr), cx, cy + r + 48, pText);
    }
}
