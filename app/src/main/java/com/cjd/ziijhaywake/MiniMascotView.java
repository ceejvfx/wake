package com.cjd.ziijhaywake;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The family C2 miniature mascot in Wake by CJVFX, drawn from her
 * bundled portraits. A map pin floats beside her; on a trip it
 * pulses, and at wake time the bell rings with sound arcs.
 */
public class MiniMascotView extends View {

    public enum Mood { IDLE, TRIP, ALARM, DONE }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint =
            new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF rect = new RectF();
    private Bitmap bmpBase, bmpProud;
    private Mood mood = Mood.IDLE;
    private ValueAnimator animator;
    private float t;

    public MiniMascotView(Context ctx) {
        super(ctx);
        bmpBase = BitmapFactory.decodeResource(getResources(),
                R.drawable.mini_base);
        bmpProud = BitmapFactory.decodeResource(getResources(),
                R.drawable.mini_proud);
        startAnimator();
    }

    public void setMood(Mood m) {
        mood = m;
        invalidate();
    }

    private void startAnimator() {
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(2400);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            t = (float) a.getAnimatedValue();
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
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float bob = (float) Math.sin(t * Math.PI * 2) * h * 0.012f;
        Bitmap bmp = mood == Mood.DONE ? bmpProud : bmpBase;
        if (bmp != null) {
            // Fit the whole mascot (head to toe) inside the left
            // portion of the view; never size by width alone, or a
            // wide-but-short container crops her head off.
            float padY = h * 0.05f;
            float availW = w * 0.70f;
            float availH = h - padY * 2f;
            float scale = Math.min(availW / bmp.getWidth(),
                    availH / bmp.getHeight());
            float bw = bmp.getWidth() * scale;
            float bh = bmp.getHeight() * scale;
            float left = (availW - bw) / 2f;
            float top = (h - bh) / 2f + bob;
            rect.set(left, top, left + bw, top + bh);
            c.drawBitmap(bmp, null, rect, bmpPaint);
        }
        // floating pin, clear of the mascot, sized to the smaller side
        float R = Math.min(w, h) * 0.15f;
        float px = Math.min(w * 0.84f, w - R * 1.35f);
        float py = h * 0.32f + bob * 1.6f;
        if (mood == Mood.ALARM) {
            px += (float) Math.sin(t * Math.PI * 24) * w * 0.012f;
        }
        if (mood == Mood.TRIP || mood == Mood.ALARM) {
            float pulse = (t % 0.5f) * 2f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3f);
            paint.setColor(Color.argb((int) (140 * (1 - pulse)),
                    0x00, 0x7A, 0xFF));
            c.drawCircle(px, py + R * 1.5f, R * (0.6f + pulse * 1.1f), paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(0xFF7C3AED);
        Path p = new Path();
        p.moveTo(px - R * 0.7f, py + R * 0.35f);
        p.lineTo(px + R * 0.7f, py + R * 0.35f);
        p.lineTo(px, py + R * 1.6f);
        p.close();
        c.drawPath(p, paint);
        c.drawCircle(px, py, R, paint);
        paint.setColor(Color.WHITE);
        c.drawCircle(px, py, R * 0.48f, paint);
        // bell dot
        paint.setColor(0xFFFFCC00);
        c.drawCircle(px, py, R * 0.22f, paint);
        if (mood == Mood.ALARM) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(w * 0.016f);
            paint.setColor(0xFFFFCC00);
            for (float rr : new float[]{R * 1.35f, R * 1.7f}) {
                rect.set(px - rr, py - rr, px + rr, py + rr);
                c.drawArc(rect, -50, 100, false, paint);
                c.drawArc(rect, 130, 100, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
