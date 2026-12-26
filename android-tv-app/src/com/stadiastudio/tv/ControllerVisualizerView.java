package com.stadiastudio.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

public class ControllerVisualizerView extends View {
    public static final int COLORWAY_WHITE   = 0;
    public static final int COLORWAY_WASABI  = 1;
    public static final int COLORWAY_BLACK   = 2;
    public static final int COLORWAY_FOUNDER = 3;

    private int colorway = COLORWAY_WHITE;

    public float lx = 0f, ly = 0f, rx = 0f, ry = 0f;
    public float lt = 0f, rt = 0f;
    public float dpadX = 0f, dpadY = 0f;
    public boolean btnA, btnB, btnX, btnY;
    public boolean btnL1, btnR1, btnL3, btnR3;
    public boolean btnView, btnMenu, btnShare, btnStadia;
    public float rumbleL = 0f, rumbleR = 0f;

    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final Path path = new Path();

    public ControllerVisualizerView(Context context) {
        super(context);
        pStroke.setStyle(Paint.Style.STROKE);
        pText.setTextAlign(Paint.Align.CENTER);
        pText.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    }

    public void setColorway(int cw) {
        this.colorway = cw;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Fit 640x430 virtual coordinate space nicely
        float scale = Math.min(w / 640f, h / 430f) * 0.96f;
        float ox = (w - 640f * scale) * 0.5f;
        float oy = (h - 430f * scale) * 0.5f;

        c.save();
        c.translate(ox, oy);
        c.scale(scale, scale);

        // Colorway palette
        int bodyColor, bodyStroke, btnDark, shaftColor, dpadColor;
        switch (colorway) {
            case COLORWAY_WASABI:
                bodyColor = 0xFFCDE7DC; bodyStroke = 0xFF8FBFA9; btnDark = 0xFF1E2B25;
                shaftColor = 0xFFFF5238; dpadColor = 0xFF1E2B25; break;
            case COLORWAY_BLACK:
                bodyColor = 0xFF23272F; bodyStroke = 0xFF3E4654; btnDark = 0xFF111419;
                shaftColor = 0xFFFF5238; dpadColor = 0xFF111419; break;
            case COLORWAY_FOUNDER:
                bodyColor = 0xFF1D2D50; bodyStroke = 0xFF3A5284; btnDark = 0xFF121C33;
                shaftColor = 0xFFFF5238; dpadColor = 0xFFFF5238; break;
            default:
                bodyColor = 0xFFF2F4F8; bodyStroke = 0xFFD0D7DE; btnDark = 0xFF24292F;
                shaftColor = 0xFFFF5238; dpadColor = 0xFF24292F; break;
        }

        // 1. L2 / R2 Trigger Bars (top)
        drawTriggerBar(c, 92, 16, 150, 14, lt, "L2");
        drawTriggerBar(c, 398, 16, 150, 14, rt, "R2");

        // 2. Shoulder Bumpers (L1 / R1)
        drawShoulder(c, 88, 52, 158, 36, btnL1, "L1", true);
        drawShoulder(c, 394, 52, 158, 36, btnR1, "R1", false);

        // 3. Rumble Motor Glow Halos
        if (rumbleL > 0.02f) {
            pFill.setColor(Color.argb((int) (rumbleL * 115), 255, 82, 56));
            c.drawCircle(118, 285, 76 + rumbleL * 16, pFill);
        }
        if (rumbleR > 0.02f) {
            pFill.setColor(Color.argb((int) (rumbleR * 115), 16, 185, 129));
            c.drawCircle(522, 285, 76 + rumbleR * 16, pFill);
        }

        // 4. Stadia Controller Body Silhouette
        path.reset();
        path.moveTo(165, 82);
        path.lineTo(475, 82);
        path.cubicTo(535, 82, 578, 130, 594, 212);
        path.cubicTo(612, 305, 598, 398, 538, 405);
        path.cubicTo(492, 410, 466, 366, 444, 314);
        path.cubicTo(426, 276, 414, 274, 320, 274);
        path.cubicTo(226, 274, 214, 276, 196, 314);
        path.cubicTo(174, 366, 148, 410, 102, 405);
        path.cubicTo(42, 398, 28, 305, 46, 212);
        path.cubicTo(62, 130, 105, 82, 165, 82);
        path.close();

        pFill.setColor(bodyColor);
        c.drawPath(path, pFill);
        pStroke.setColor(bodyStroke);
        pStroke.setStrokeWidth(3.5f);
        c.drawPath(path, pStroke);

        // 5. D-Pad
        drawDpad(c, 152, 188, dpadColor, dpadX, dpadY);

        // 6. ABXY Face Buttons
        drawFaceBtn(c, 488, 148, "Y", btnY, btnDark);
        drawFaceBtn(c, 526, 186, "B", btnB, btnDark);
        drawFaceBtn(c, 450, 186, "X", btnX, btnDark);
        drawFaceBtn(c, 488, 224, "A", btnA, btnDark);

        // 7. Center Utility Buttons (View, Menu, Share, Stadia)
        drawPillBtn(c, 252, 132, 26, 15, btnView, "···", btnDark);
        drawPillBtn(c, 388, 132, 26, 15, btnMenu, "≡", btnDark);
        drawSmallRound(c, 272, 174, 13, btnShare, "S", btnDark);
        drawSmallRound(c, 368, 174, 13, false, "A", btnDark);
        drawStadiaBtn(c, 320, 214, btnStadia);

        // 8. Thumbsticks (with Coral Orange Stadia shafts)
        drawStick(c, 232, 252, lx, ly, btnL3, shaftColor, btnDark, "LS");
        drawStick(c, 408, 252, rx, ry, btnR3, shaftColor, btnDark, "RS");

        // 9. Coordinates below sticks
        pText.setTextSize(14f);
        pText.setColor(0xFF8B949E);
        c.drawText(String.format("LS (%.2f, %.2f)", lx, ly), 220, 396, pText);
        c.drawText(String.format("RS (%.2f, %.2f)", rx, ry), 420, 396, pText);

        c.restore();
    }

    private void drawTriggerBar(Canvas c, float x, float y, float w, float h, float val, String label) {
        pFill.setColor(0xFF21262D);
        rf.set(x, y, x + w, y + h);
        c.drawRoundRect(rf, 7, 7, pFill);

        if (val > 0.01f) {
            pFill.setColor(val > 0.85f ? 0xFFFF5238 : 0xFF10B981);
            rf.set(x, y, x + w * Math.min(1f, val), y + h);
            c.drawRoundRect(rf, 7, 7, pFill);
        }
        pStroke.setColor(0xFF30363D);
        pStroke.setStrokeWidth(1.5f);
        rf.set(x, y, x + w, y + h);
        c.drawRoundRect(rf, 7, 7, pStroke);

        pText.setTextSize(14f);
        pText.setColor(0xFFF0F6FC);
        c.drawText(label + ": " + Math.round(val * 100f) + "%", x + w * 0.5f, y - 5, pText);
    }

    private void drawShoulder(Canvas c, float x, float y, float w, float h, boolean pressed, String label, boolean left) {
        path.reset();
        if (left) {
            path.moveTo(x + 8, y + h);
            path.lineTo(x + w, y + h - 8);
            path.lineTo(x + w - 8, y + 4);
            path.quadTo(x + w * 0.45f, y - 8, x + 2, y + 14);
            path.close();
        } else {
            path.moveTo(x + w - 8, y + h);
            path.lineTo(x, y + h - 8);
            path.lineTo(x + 8, y + 4);
            path.quadTo(x + w * 0.55f, y - 8, x + w - 2, y + 14);
            path.close();
        }
        pFill.setColor(pressed ? 0xFFFF5238 : 0xFF2B313A);
        c.drawPath(path, pFill);
        pStroke.setColor(pressed ? 0xFFFF8870 : 0xFF484F58);
        pStroke.setStrokeWidth(2f);
        c.drawPath(path, pStroke);

        pText.setTextSize(15f);
        pText.setColor(pressed ? 0xFFFFFFFF : 0xFFC9D1D9);
        c.drawText(label, x + w * 0.5f, y + 23, pText);
    }

    private void drawDpad(Canvas c, float cx, float cy, int baseColor, float dx, float dy) {
        // Horizontal bar
        rf.set(cx - 46, cy - 16, cx + 46, cy + 16);
        pFill.setColor(baseColor);
        c.drawRoundRect(rf, 6, 6, pFill);
        // Vertical bar
        rf.set(cx - 16, cy - 46, cx + 16, cy + 46);
        c.drawRoundRect(rf, 6, 6, pFill);

        pFill.setColor(0xFFFF5238);
        if (dy < -0.5f) c.drawRoundRect(new RectF(cx - 14, cy - 44, cx + 14, cy - 14), 5, 5, pFill);
        if (dy >  0.5f) c.drawRoundRect(new RectF(cx - 14, cy + 14, cx + 14, cy + 44), 5, 5, pFill);
        if (dx < -0.5f) c.drawRoundRect(new RectF(cx - 44, cy - 14, cx - 14, cy + 14), 5, 5, pFill);
        if (dx >  0.5f) c.drawRoundRect(new RectF(cx + 14, cy - 14, cx + 44, cy + 14), 5, 5, pFill);
    }

    private void drawFaceBtn(Canvas c, float cx, float cy, String label, boolean pressed, int baseColor) {
        pFill.setColor(pressed ? 0xFFFF5238 : baseColor);
        c.drawCircle(cx, cy, 19, pFill);
        pStroke.setColor(pressed ? 0xFFFF9A8B : 0xFF484F58);
        pStroke.setStrokeWidth(2f);
        c.drawCircle(cx, cy, 19, pStroke);
        pText.setTextSize(17f);
        pText.setColor(0xFFFFFFFF);
        c.drawText(label, cx, cy + 6, pText);
    }

    private void drawPillBtn(Canvas c, float cx, float cy, float hw, float hh, boolean pressed, String label, int baseColor) {
        rf.set(cx - hw, cy - hh, cx + hw, cy + hh);
        pFill.setColor(pressed ? 0xFFFF5238 : baseColor);
        c.drawRoundRect(rf, hh, hh, pFill);
        pText.setTextSize(14f);
        pText.setColor(0xFFFFFFFF);
        c.drawText(label, cx, cy + 5, pText);
    }

    private void drawSmallRound(Canvas c, float cx, float cy, float r, boolean pressed, String label, int baseColor) {
        pFill.setColor(pressed ? 0xFFFF5238 : baseColor);
        c.drawCircle(cx, cy, r, pFill);
        pText.setTextSize(12f);
        pText.setColor(0xFFFFFFFF);
        c.drawText(label, cx, cy + 4.5f, pText);
    }

    private void drawStadiaBtn(Canvas c, float cx, float cy, boolean pressed) {
        pFill.setColor(pressed ? 0xFFFF5238 : 0xFFFFFFFF);
        c.drawCircle(cx, cy, 24, pFill);
        pStroke.setColor(pressed ? 0xFFFF9A8B : 0xFF8B949E);
        pStroke.setStrokeWidth(2.5f);
        c.drawCircle(cx, cy, 24, pStroke);
        pText.setTextSize(14f);
        pText.setColor(pressed ? 0xFFFFFFFF : 0xFF0D1117);
        c.drawText("S", cx, cy + 5, pText);
    }

    private void drawStick(Canvas c, float cx, float cy, float x, float y, boolean pressed,
                           int shaftColor, int capColor, String tag) {
        // Outer recessed well + Coral Orange Stadia shaft ring
        pFill.setColor(0xFF0D1117);
        c.drawCircle(cx, cy, 44, pFill);
        pStroke.setColor(shaftColor);
        pStroke.setStrokeWidth(8f);
        c.drawCircle(cx, cy, 36, pStroke);

        // Moving cap
        float tx = cx + x * 22f;
        float ty = cy + y * 22f;
        pFill.setColor(pressed ? 0xFFFF5238 : capColor);
        c.drawCircle(tx, ty, 27, pFill);
        pStroke.setColor(pressed ? 0xFFFFFFFF : 0xFF484F58);
        pStroke.setStrokeWidth(2.5f);
        c.drawCircle(tx, ty, 27, pStroke);

        pText.setTextSize(12f);
        pText.setColor(0xFF8B949E);
        c.drawText(tag, tx, ty + 4, pText);
    }
}
