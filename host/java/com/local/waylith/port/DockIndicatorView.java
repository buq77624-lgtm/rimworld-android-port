package com.local.waylith.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Sliding dock highlight drawn as a single rounded capsule whose edges move independently (liquid stretch). */
final class DockIndicatorView extends View
{
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float left, right, top, bottom;
    private boolean hasSpan = false;

    DockIndicatorView(Context c, int fill, int rimColor)
    {
        super(c);
        paint.setColor(fill);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(Math.max(1f, c.getResources().getDisplayMetrics().density * 0.7f));
        rim.setColor(rimColor);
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
        r.set(left, top, right, bottom);
        float rad = (bottom - top) / 2f;
        canvas.drawRoundRect(r, rad, rad, paint);
        if (rim.getColor() != 0) canvas.drawRoundRect(r, rad, rad, rim);
    }
}
