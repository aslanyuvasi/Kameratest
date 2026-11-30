package de.hsan.kameratest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** Hilfslinien über dem Kamerabild: rot (nah), gelb, grün (weit). */
public class GuideView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);

    public float width = 0.7f;   // 0.4..1.0 Breite unten (Anteil der Bildbreite)
    public float offset = 0f;    // -0.2..0.2 nach oben/unten verschieben
    public float shift = 0f;     // -0.2..0.2 links/rechts

    public GuideView(Context c) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        shadow.setStyle(Paint.Style.STROKE);
        shadow.setStrokeCap(Paint.Cap.ROUND);
        shadow.setColor(0x88000000);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float sw = Math.max(4f, w / 200f);
        paint.setStrokeWidth(sw);
        shadow.setStrokeWidth(sw + 4f);

        float cx = w * (0.5f + shift);
        float yBottom = h * 0.98f;
        float yTop = h * (0.42f + offset);
        float halfBottom = w * width * 0.5f;
        float halfTop = halfBottom * 0.42f;

        float[] marks = {0f, 0.28f, 0.58f, 1f};
        int[] colors = {Color.rgb(235, 40, 40), Color.rgb(250, 200, 30), Color.rgb(60, 210, 90)};
        for (int i = 0; i < 3; i++) {
            float t0 = marks[i], t1 = marks[i + 1];
            float y0 = lerp(yBottom, yTop, t0), y1 = lerp(yBottom, yTop, t1);
            float h0 = lerp(halfBottom, halfTop, t0), h1 = lerp(halfBottom, halfTop, t1);
            paint.setColor(colors[i]);
            line(c, cx - h0, y0, cx - h1, y1);
            line(c, cx + h0, y0, cx + h1, y1);
            // Querstrich am Ende jeder Zone
            float tick = h1 * 0.22f;
            line(c, cx - h1, y1, cx - h1 + tick, y1);
            line(c, cx + h1, y1, cx + h1 - tick, y1);
        }
    }

    private void line(Canvas c, float x0, float y0, float x1, float y1) {
        c.drawLine(x0, y0, x1, y1, shadow);
        c.drawLine(x0, y0, x1, y1, paint);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
