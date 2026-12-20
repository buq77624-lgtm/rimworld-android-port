package com.local.waylith.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Sliding dock highlight drawn as a capsule (or -10deg skewed plate in BA mode). */
final class DockIndicatorView extends View
{
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path skewPath = new Path();
    private final boolean skewed;
    private final float density;
    private float left, right, top, bottom;
    private boolean hasSpan = false;

    DockIndicatorView(Context c, int fill, int rimColor)
    {
        this(c, fill, rimColor, false);
    }

    DockIndicatorView(Context c, int fill, int rimColor, boolean skewed)
    {
        super(c);
        this.skewed = skewed;
        this.density = c.getResources().getDisplayMetrics().density;
        paint.setColor(fill);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1f, this.density * (skewed ? 0.9f : 0.7f)));
        rim.setColor(rimColor);
        if (skewed)
        {
            CornerPathEffect cpe = new CornerPathEffect(this.density * 6f);
            paint.setPathEffect(cpe);
            rim.setPathEffect(cpe);
        }
    }

    void setSpan(float l, float rgt, float t, float b)
    {
        left = l; right = rgt; top = t; bottom = b;
        hasSpan = true;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec)
    {
        // Contribute zero size so the WRAP_CONTENT dock hugs its tabs; FrameLayout re-measures us EXACTLY afterwards.
        int w = MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(widthSpec) : 0;
        int h = MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightSpec) : 0;
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas)
    {
        if (!hasSpan || right <= left) return;
        if (skewed)
        {
            float h = Math.max(1f, bottom - top);
            float w = right - left;
            float dx = Math.min(w * 0.16f, h * 0.176f);
            skewPath.reset();
            skewPath.moveTo(left + dx, top);
            skewPath.lineTo(right, top);
            skewPath.lineTo(right - dx, bottom);
            skewPath.lineTo(left, bottom);
            skewPath.close();
            canvas.drawPath(skewPath, paint);
            if (rim.getColor() != 0) canvas.drawPath(skewPath, rim);
            return;
        }
        r.set(left, top, right, bottom);
        float rad = (bottom - top) / 2f;
        canvas.drawRoundRect(r, rad, rad, paint);
        if (rim.getColor() != 0) canvas.drawRoundRect(r, rad, rad, rim);
    }
}
