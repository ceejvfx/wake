package com.cjd.ziijhaywake;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Drawn maneuver arrow for the next-turn banner and steps list. */
public class ArrowView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private NavLogic.Arrow arrow = NavLogic.Arrow.STRAIGHT;
    private int color = Color.WHITE;

    public ArrowView(Context ctx) {
        super(ctx);
    }

    public void setArrow(NavLogic.Arrow a, int color) {
        arrow = a == null ? NavLogic.Arrow.STRAIGHT : a;
        this.color = color;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float u = Math.min(w, h) / 100f; // design units
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(11 * u);

        if (arrow == NavLogic.Arrow.ARRIVE) {
            // flag on a pole
            c.drawLine(cx - 16 * u, cy + 34 * u, cx - 16 * u,
                    cy - 34 * u, paint);
            paint.setStyle(Paint.Style.FILL);
            Path flag = new Path();
            flag.moveTo(cx - 16 * u, cy - 34 * u);
            flag.lineTo(cx + 30 * u, cy - 22 * u);
            flag.lineTo(cx - 16 * u, cy - 8 * u);
            flag.close();
            c.drawPath(flag, paint);
            return;
        }
        if (arrow == NavLogic.Arrow.ROUNDABOUT) {
            paint.setStyle(Paint.Style.STROKE);
            c.drawArc(cx - 26 * u, cy - 26 * u, cx + 26 * u,
                    cy + 26 * u, 40, 280, false, paint);
            head(c, cx + 24 * u, cy - 14 * u, -50, u);
            c.drawLine(cx, cy + 44 * u, cx, cy + 26 * u, paint);
            return;
        }
        if (arrow == NavLogic.Arrow.UTURN) {
            Path p = new Path();
            p.moveTo(cx + 18 * u, cy + 38 * u);
            p.lineTo(cx + 18 * u, cy - 8 * u);
            p.arcTo(cx - 20 * u, cy - 34 * u, cx + 18 * u,
                    cy + 14 * u, 0, -180, false);
            p.lineTo(cx - 20 * u, cy + 18 * u);
            c.drawPath(p, paint);
            head(c, cx - 20 * u, cy + 30 * u, 180, u);
            return;
        }
        float angle;
        switch (arrow) {
            case LEFT: angle = -90; break;
            case RIGHT: angle = 90; break;
            case SLIGHT_LEFT: angle = -45; break;
            case SLIGHT_RIGHT: angle = 45; break;
            case SHARP_LEFT: angle = -135; break;
            case SHARP_RIGHT: angle = 135; break;
            case DEPART: angle = 0; break;
            default: angle = 0;
        }
        // shaft: up from bottom, then bend toward the turn
        Path p = new Path();
        p.moveTo(cx, cy + 38 * u);
        p.lineTo(cx, cy + 2 * u);
        double rad = Math.toRadians(angle - 90);
        float tipX = cx + (float) Math.cos(rad) * 36 * u;
        float tipY = cy + 2 * u + (float) Math.sin(rad) * 36 * u;
        if (angle == 0) {
            p.lineTo(cx, cy - 34 * u);
            tipX = cx; tipY = cy - 38 * u;
        } else {
            p.quadTo(cx, cy - 12 * u, tipX, tipY);
        }
        c.drawPath(p, paint);
        head(c, tipX, tipY, angle, u);
        if (arrow == NavLogic.Arrow.DEPART) {
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy + 42 * u, 6 * u, paint);
        }
    }

    /** Arrowhead at (x, y); angle 0 = pointing up, clockwise. */
    private void head(Canvas c, float x, float y, float angle, float u) {
        paint.setStyle(Paint.Style.STROKE);
        for (float spread : new float[]{-140, 140}) {
            double rad = Math.toRadians(angle + spread - 90);
            c.drawLine(x, y,
                    x + (float) Math.cos(rad) * 20 * u,
                    y + (float) Math.sin(rad) * 20 * u, paint);
        }
    }
}
