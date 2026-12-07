package com.local.waylith.port;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ListView;

/**
 * 120fps touch drag-and-drop ListView for RimWorld mobile Mod Manager load-order editing.
 * Drag begins cleanly when sliding vertically on any row child tagged "drag_handle",
 * while quick taps still pass through as normal clicks (to enter Visual Pick-Up Mode).
 */
public final class DragReorderListView extends ListView
{
    public interface DragListener
    {
        boolean canDragItem(int position);
        String getDragLabel(int fromPos, int insertGap);
        void onDrop(int fromPos, int toPos);
    }

    public interface SwipeSelectListener
    {
        boolean canSwipeSelect(int position);
        boolean isItemSelected(int position);
        void onSwipeSelectStart(int anchorPos, boolean targetChecked);
        void onSwipeSelectRange(int anchorPos, int currentPos, boolean targetChecked);
        void onSwipeSelectEnd();
    }

    private DragListener dragListener;
    private boolean dragEnabled = true;

    private SwipeSelectListener swipeSelectListener;
    private boolean swipeSelectEnabled = false;
    private final int swipeRailWidthPx;
    private final int swipeSlopPx;
    private int swipePendingPos = -1;
    private boolean swipeActive = false;
    private int swipeAnchorPos = -1;
    private int swipeLastPos = -1;
    private boolean swipeTargetChecked = true;
    private float swipeDownX = 0f;
    private float swipeDownY = 0f;
    private float swipeLastY = 0f;
    private boolean swipeAutoScrollPosted = false;
    private int swipeAutoScrollDelta = 0;

    private final Runnable swipeAutoScrollRunnable = new Runnable()
    {
        @Override public void run()
        {
            swipeAutoScrollPosted = false;
            if (!swipeActive || swipeAutoScrollDelta == 0) return;
            scrollListBy(swipeAutoScrollDelta);
            updateSwipeSelectAt(swipeLastY);
            postSwipeAutoScrollIfNeeded();
        }
    };

    private final int dragSlopPx;
    private final int edgeZonePx;
    private final int minScrollPx;
    private final int maxScrollPx;
    private final int[] screenLocBuf = new int[2];

    private int pendingPos = -1;
    private float downX = 0f;
    private float downY = 0f;
    private float lastMoveY = 0f;

    private int draggingPos = -1;
    private int insertGap = -1;
    private int touchOffsetY = 0;
    private int dragTopY = 0;
    private int dragItemHeight = 0;
    private int dragRowLeft = 0;
    private int dragRowWidth = 0;
    private Bitmap ghostBitmap = null;

    private int accentColor = 0xFF3B82F6;
    private int hudBgColor = 0xEE0F172A;
    private int hudInkColor = 0xFFFFFFFF;
    private int ghostFillColor = 0xFF141B26;
    private int ghostBorderColor = 0xFF60A5FA;

    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lineGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hudTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tempRectF = new RectF();
    private final Rect tempBounds = new Rect();

    private boolean autoScrollPosted = false;
    private int autoScrollDelta = 0;

    private final Runnable autoScrollRunnable = new Runnable()
    {
        @Override public void run()
        {
            autoScrollPosted = false;
            if (draggingPos < 0 || autoScrollDelta == 0) return;
            scrollListBy(autoScrollDelta);
            updateInsertGapFromCurrentTop();
            invalidate();
            postAutoScrollIfNeeded();
        }
    };

    public DragReorderListView(Context context)
    {
        super(context);
        dragSlopPx = dp(4.5f);
        swipeSlopPx = dp(6f);
        swipeRailWidthPx = dp(64f);
        edgeZonePx = dp(58f);
        minScrollPx = Math.max(2, dp(4f));
        maxScrollPx = Math.max(8, dp(17f));
        initPaints();
    }

    private void initPaints()
    {
        shadowPaint.setColor(0x44000000);
        shadowPaint.setStyle(Paint.Style.FILL);

        ghostBorderPaint.setStyle(Paint.Style.STROKE);
        ghostBorderPaint.setStrokeWidth(dp(1.6f));

        lineGlowPaint.setStyle(Paint.Style.FILL);
        linePaint.setStyle(Paint.Style.FILL);

        hudBgPaint.setStyle(Paint.Style.FILL);
        hudBorderPaint.setStyle(Paint.Style.STROKE);
        hudBorderPaint.setStrokeWidth(dp(1f));

        hudTextPaint.setTextSize(sp(12f));
        hudTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hudTextPaint.setTextAlign(Paint.Align.CENTER);
        applyPaletteColors();
    }

    public void setDragListener(DragListener listener)
    {
        this.dragListener = listener;
    }

    public void setDragEnabled(boolean enabled)
    {
        this.dragEnabled = enabled;
        if (!enabled && draggingPos >= 0)
        {
            cancelDrag();
        }
    }

    public void setSwipeSelectListener(SwipeSelectListener listener)
    {
        this.swipeSelectListener = listener;
    }

    public void setSwipeSelectEnabled(boolean enabled)
    {
        this.swipeSelectEnabled = enabled;
        if (!enabled)
        {
            finishSwipeSelect();
        }
    }

    public void setPaletteColors(int accent, int hudBg, int hudInk, int ghostFill, int ghostBorder)
    {
        this.accentColor = accent;
        this.hudBgColor = hudBg;
        this.hudInkColor = hudInk;
        this.ghostFillColor = ghostFill;
        this.ghostBorderColor = ghostBorder;
        applyPaletteColors();
        invalidate();
    }

    private void applyPaletteColors()
    {
        ghostBorderPaint.setColor(ghostBorderColor);
        lineGlowPaint.setColor((accentColor & 0x00FFFFFF) | 0x38000000);
        linePaint.setColor(accentColor);
        hudBgPaint.setColor(hudBgColor);
        hudBorderPaint.setColor(accentColor);
        hudTextPaint.setColor(hudInkColor);
    }

    private int dp(float v)
    {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private float sp(float v)
    {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev)
    {
        int action = ev.getActionMasked();
        if (draggingPos >= 0 || swipeActive) return true;

        if (swipeSelectEnabled && swipeSelectListener != null && getCount() > 0)
        {
            switch (action)
            {
                case MotionEvent.ACTION_DOWN:
                    swipePendingPos = -1;
                    swipeDownX = ev.getX();
                    swipeDownY = ev.getY();
                    swipeLastY = swipeDownY;
                    int sPos = pointToPosition((int) swipeDownX, (int) swipeDownY);
                    if (sPos != INVALID_POSITION && sPos < getCount() && swipeSelectListener.canSwipeSelect(sPos))
                    {
                        boolean inRail = (getWidth() > 0 && swipeDownX >= getWidth() - swipeRailWidthPx);
                        if (!inRail)
                        {
                            int cIdx = sPos - getFirstVisiblePosition();
                            View sRow = (cIdx >= 0 && cIdx < getChildCount()) ? getChildAt(cIdx) : null;
                            if (sRow != null)
                            {
                                View badge = sRow.findViewWithTag("select_handle");
                                if (badge != null && badge.getVisibility() == View.VISIBLE
                                    && isPointNearView(ev.getRawX(), ev.getRawY(), badge, dp(16f)))
                                {
                                    inRail = true;
                                }
                            }
                        }
                        if (inRail)
                        {
                            swipePendingPos = sPos;
                            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                            return false;
                        }
                    }
                    break;

                case MotionEvent.ACTION_MOVE:
                    if (swipePendingPos >= 0)
                    {
                        float dx = Math.abs(ev.getX() - swipeDownX);
                        float dy = Math.abs(ev.getY() - swipeDownY);
                        if (dx > swipeSlopPx * 2.5f && dx > dy * 1.4f)
                        {
                            swipePendingPos = -1;
                        }
                        else if (dy >= swipeSlopPx)
                        {
                            beginSwipeSelect(swipePendingPos, ev.getY());
                            return true;
                        }
                        else
                        {
                            return false;
                        }
                    }
                    break;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    swipePendingPos = -1;
                    break;
            }
            return super.onInterceptTouchEvent(ev);
        }

        if (!dragEnabled || dragListener == null || getCount() <= 1)
        {
            if (action == MotionEvent.ACTION_DOWN) pendingPos = -1;
            return super.onInterceptTouchEvent(ev);
        }

        switch (action)
        {
            case MotionEvent.ACTION_DOWN:
                pendingPos = -1;
                downX = ev.getX();
                downY = ev.getY();
                lastMoveY = downY;
                int pos = pointToPosition((int) downX, (int) downY);
                if (pos != INVALID_POSITION && pos < getCount() && dragListener.canDragItem(pos))
                {
                    int childIdx = pos - getFirstVisiblePosition();
                    View row = (childIdx >= 0 && childIdx < getChildCount()) ? getChildAt(childIdx) : null;
                    if (row != null)
                    {
                        View handle = row.findViewWithTag("drag_handle");
                        if (handle != null && handle.getVisibility() == View.VISIBLE && isPointNearView(ev.getRawX(), ev.getRawY(), handle, dp(6f)))
                        {
                            pendingPos = pos;
                            touchOffsetY = (int) downY - row.getTop();
                            dragItemHeight = Math.max(dp(42f), row.getHeight());
                            dragRowLeft = row.getLeft();
                            dragRowWidth = row.getWidth();
                            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                            return false;
                        }
                    }
                }
                break;

            case MotionEvent.ACTION_MOVE:
                if (pendingPos >= 0)
                {
                    float dx = Math.abs(ev.getX() - downX);
                    float dy = Math.abs(ev.getY() - downY);
                    if (dx > dragSlopPx * 2.2f && dx > dy * 1.4f)
                    {
                        pendingPos = -1;
                    }
                    else if (dy >= dragSlopPx)
                    {
                        if (beginDrag(pendingPos, ev.getY()))
                        {
                            return true;
                        }
                        pendingPos = -1;
                    }
                    else
                    {
                        return false;
                    }
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                pendingPos = -1;
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev)
    {
        if (swipeActive)
        {
            switch (ev.getActionMasked())
            {
                case MotionEvent.ACTION_MOVE:
                    swipeLastY = ev.getY();
                    updateSwipeSelectAt(swipeLastY);
                    updateSwipeAutoScrollSpeed(swipeLastY);
                    return true;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    finishSwipeSelect();
                    return true;
            }
            return true;
        }

        if (draggingPos < 0)
        {
            return super.onTouchEvent(ev);
        }

        switch (ev.getActionMasked())
        {
            case MotionEvent.ACTION_MOVE:
                lastMoveY = ev.getY();
                updateDragPosition(lastMoveY);
                updateAutoScrollSpeed(lastMoveY);
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
                finishDrag();
                return true;

            case MotionEvent.ACTION_CANCEL:
                cancelDrag();
                return true;
        }
        return true;
    }

    private boolean isPointNearView(float rawX, float rawY, View target, int padPx)
    {
        target.getLocationOnScreen(screenLocBuf);
        int l = screenLocBuf[0] - padPx;
        int t = screenLocBuf[1] - padPx;
        int r = screenLocBuf[0] + target.getWidth() + padPx;
        int b = screenLocBuf[1] + target.getHeight() + padPx;
        return rawX >= l && rawX <= r && rawY >= t && rawY <= b;
    }

    private boolean beginDrag(int pos, float y)
    {
        int childIdx = pos - getFirstVisiblePosition();
        View row = (childIdx >= 0 && childIdx < getChildCount()) ? getChildAt(childIdx) : null;
        if (row == null || row.getWidth() <= 0 || row.getHeight() <= 0) return false;

        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);

        View handle = row.findViewWithTag("drag_handle");
        if (handle != null)
        {
            handle.animate().cancel();
            handle.setScaleX(1f);
            handle.setScaleY(1f);
        }
        row.setAlpha(1f);

        recycleGhost();
        try
        {
            Bitmap bmp = Bitmap.createBitmap(row.getWidth(), row.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            c.drawColor(ghostFillColor);
            row.draw(c);
            ghostBitmap = bmp;
        }
        catch (Throwable ignored)
        {
            ghostBitmap = null;
        }

        draggingPos = pos;
        pendingPos = -1;
        insertGap = pos;
        lastMoveY = y;
        updateDragPosition(y);
        invalidate();
        return true;
    }

    private void updateDragPosition(float y)
    {
        int maxTop = Math.max(0, getHeight() - dragItemHeight);
        dragTopY = Math.max(0, Math.min(maxTop, (int) y - touchOffsetY));
        updateInsertGapFromCurrentTop();
    }

    private void updateInsertGapFromCurrentTop()
    {
        if (getCount() <= 0 || getChildCount() <= 0) return;
        int first = getFirstVisiblePosition();
        int centerY = dragTopY + dragItemHeight / 2;
        int nextGap = first + getChildCount();
        for (int i = 0; i < getChildCount(); i++)
        {
            View ch = getChildAt(i);
            int mid = (ch.getTop() + ch.getBottom()) / 2;
            if (centerY < mid)
            {
                nextGap = first + i;
                break;
            }
        }
        nextGap = Math.max(0, Math.min(getCount(), nextGap));
        if (nextGap != insertGap)
        {
            insertGap = nextGap;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private void updateAutoScrollSpeed(float y)
    {
        int h = getHeight();
        if (h <= 0)
        {
            autoScrollDelta = 0;
            return;
        }
        if (y < edgeZonePx && canScrollVertically(-1))
        {
            float ratio = Math.max(0.15f, Math.min(1f, (edgeZonePx - y) / edgeZonePx));
            autoScrollDelta = -Math.round(minScrollPx + ratio * (maxScrollPx - minScrollPx));
            postAutoScrollIfNeeded();
        }
        else if (y > h - edgeZonePx && canScrollVertically(1))
        {
            float ratio = Math.max(0.15f, Math.min(1f, (y - (h - edgeZonePx)) / edgeZonePx));
            autoScrollDelta = Math.round(minScrollPx + ratio * (maxScrollPx - minScrollPx));
            postAutoScrollIfNeeded();
        }
        else
        {
            autoScrollDelta = 0;
            removeCallbacks(autoScrollRunnable);
            autoScrollPosted = false;
        }
    }

    private void postAutoScrollIfNeeded()
    {
        if (autoScrollDelta != 0 && !autoScrollPosted && draggingPos >= 0)
        {
            autoScrollPosted = true;
            postOnAnimation(autoScrollRunnable);
        }
    }

    private void finishDrag()
    {
        int fromPos = draggingPos;
        int gap = insertGap;
        resetDragVisuals();
        if (fromPos >= 0 && dragListener != null && getCount() > 0)
        {
            int toPos = (gap > fromPos) ? (gap - 1) : gap;
            toPos = Math.max(0, Math.min(getCount() - 1, toPos));
            if (toPos != fromPos)
            {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dragListener.onDrop(fromPos, toPos);
            }
        }
    }

    private void cancelDrag()
    {
        resetDragVisuals();
    }

    private void resetDragVisuals()
    {
        autoScrollDelta = 0;
        removeCallbacks(autoScrollRunnable);
        autoScrollPosted = false;
        pendingPos = -1;
        draggingPos = -1;
        insertGap = -1;
        for (int i = 0; i < getChildCount(); i++)
        {
            getChildAt(i).setAlpha(1f);
        }
        recycleGhost();
        invalidate();
    }

    private void recycleGhost()
    {
        if (ghostBitmap != null)
        {
            try { ghostBitmap.recycle(); } catch (Throwable ignored) {}
            ghostBitmap = null;
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas)
    {
        int first = getFirstVisiblePosition();
        for (int i = 0; i < getChildCount(); i++)
        {
            View ch = getChildAt(i);
            float targetAlpha = (draggingPos >= 0 && (first + i) == draggingPos) ? 0.16f : 1.0f;
            if (ch.getAlpha() != targetAlpha) ch.setAlpha(targetAlpha);
        }

        super.dispatchDraw(canvas);

        if (draggingPos < 0) return;

        // 1. Glowing Cobalt Drop Insertion Bar
        int visIdx = insertGap - first;
        int lineY;
        if (getChildCount() == 0)
        {
            lineY = dp(4f);
        }
        else if (visIdx <= 0)
        {
            lineY = Math.max(dp(3f), getChildAt(0).getTop());
        }
        else if (visIdx >= getChildCount())
        {
            lineY = Math.min(getHeight() - dp(3f), getChildAt(getChildCount() - 1).getBottom());
        }
        else
        {
            View prev = getChildAt(visIdx - 1);
            View next = getChildAt(visIdx);
            lineY = (prev.getBottom() + next.getTop()) / 2;
        }
        lineY = Math.max(dp(3f), Math.min(getHeight() - dp(3f), lineY));

        int padX = dp(8f);
        int leftX = Math.max(padX, dragRowLeft + dp(4f));
        int rightX = Math.min(getWidth() - padX, dragRowLeft + dragRowWidth - dp(4f));
        if (rightX <= leftX) { leftX = padX; rightX = getWidth() - padX; }

        tempRectF.set(leftX, lineY - dp(4f), rightX, lineY + dp(4f));
        canvas.drawRoundRect(tempRectF, dp(4f), dp(4f), lineGlowPaint);
        tempRectF.set(leftX, lineY - dp(1.5f), rightX, lineY + dp(1.5f));
        canvas.drawRoundRect(tempRectF, dp(2f), dp(2f), linePaint);
        canvas.drawCircle(leftX, lineY, dp(4.5f), linePaint);
        canvas.drawCircle(rightX, lineY, dp(4.5f), linePaint);

        // 2. Elevated Floating Ghost Row
        if (ghostBitmap != null && !ghostBitmap.isRecycled())
        {
            int gLeft = dragRowLeft;
            int gRight = gLeft + ghostBitmap.getWidth();
            int gTop = dragTopY;
            int gBottom = gTop + ghostBitmap.getHeight();
            float r = dp(10f);

            tempRectF.set(gLeft - dp(2f), gTop + dp(4f), gRight + dp(2f), gBottom + dp(7f));
            canvas.drawRoundRect(tempRectF, r, r, shadowPaint);

            canvas.drawBitmap(ghostBitmap, gLeft, gTop, null);

            tempRectF.set(gLeft + dp(1f), gTop + dp(1f), gRight - dp(1f), gBottom - dp(1f));
            canvas.drawRoundRect(tempRectF, r, r, ghostBorderPaint);
        }

        // 3. Live Destination HUD Pill (flips to bottom if dragging near the top!)
        if (dragListener != null)
        {
            String hud = dragListener.getDragLabel(draggingPos, insertGap);
            if (hud != null && !hud.isEmpty())
            {
                hudTextPaint.getTextBounds(hud, 0, hud.length(), tempBounds);
                int pillW = Math.min(getWidth() - dp(24f), Math.round(hudTextPaint.measureText(hud)) + dp(28f));
                int pillH = dp(30f);
                int pillX = (getWidth() - pillW) / 2;
                boolean nearTop = dragTopY < dp(56f);
                int pillY = nearTop ? Math.max(dp(8f), getHeight() - pillH - dp(12f)) : dp(10f);
                tempRectF.set(pillX, pillY, pillX + pillW, pillY + pillH);
                canvas.drawRoundRect(tempRectF, dp(99f), dp(99f), hudBgPaint);
                canvas.drawRoundRect(tempRectF, dp(99f), dp(99f), hudBorderPaint);

                Paint.FontMetrics fm = hudTextPaint.getFontMetrics();
                float textY = pillY + pillH / 2f - (fm.ascent + fm.descent) / 2f;
                canvas.save();
                canvas.clipRect(pillX + dp(10f), pillY, pillX + pillW - dp(10f), pillY + pillH);
                canvas.drawText(hud, pillX + pillW / 2f, textY, hudTextPaint);
                canvas.restore();
            }
        }
    }

    private void beginSwipeSelect(int anchorPos, float y)
    {
        swipeActive = true;
        swipeAnchorPos = anchorPos;
        swipeLastPos = anchorPos;
        swipePendingPos = -1;
        swipeLastY = y;
        swipeTargetChecked = swipeSelectListener == null || !swipeSelectListener.isItemSelected(anchorPos);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        if (swipeSelectListener != null)
        {
            swipeSelectListener.onSwipeSelectStart(anchorPos, swipeTargetChecked);
        }
        updateSwipeSelectAt(y);
        updateSwipeAutoScrollSpeed(y);
    }

    private void updateSwipeSelectAt(float y)
    {
        if (!swipeActive || swipeSelectListener == null || getCount() <= 0) return;
        int h = getHeight();
        int cy = h > 4 ? Math.max(2, Math.min(h - 2, (int) y)) : 0;
        int pos = pointToPosition(Math.max(4, getWidth() / 2), cy);
        if (pos == INVALID_POSITION && getChildCount() > 0)
        {
            if (y <= getChildAt(0).getTop())
            {
                pos = getFirstVisiblePosition();
            }
            else if (y >= getChildAt(getChildCount() - 1).getBottom())
            {
                pos = Math.min(getCount() - 1, getLastVisiblePosition());
            }
        }
        if (pos != INVALID_POSITION && pos >= 0 && pos < getCount() && pos != swipeLastPos)
        {
            swipeLastPos = pos;
            swipeSelectListener.onSwipeSelectRange(swipeAnchorPos, pos, swipeTargetChecked);
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private void updateSwipeAutoScrollSpeed(float y)
    {
        int h = getHeight();
        if (h <= 0 || !swipeActive)
        {
            swipeAutoScrollDelta = 0;
            return;
        }
        if (y < edgeZonePx)
        {
            float ratio = Math.min(1f, Math.max(0f, (edgeZonePx - y) / edgeZonePx));
            swipeAutoScrollDelta = -Math.round(minScrollPx + (maxScrollPx - minScrollPx) * ratio * ratio);
            postSwipeAutoScrollIfNeeded();
        }
        else if (y > h - edgeZonePx)
        {
            float ratio = Math.min(1f, Math.max(0f, (y - (h - edgeZonePx)) / edgeZonePx));
            swipeAutoScrollDelta = Math.round(minScrollPx + (maxScrollPx - minScrollPx) * ratio * ratio);
            postSwipeAutoScrollIfNeeded();
        }
        else
        {
            swipeAutoScrollDelta = 0;
        }
    }

    private void postSwipeAutoScrollIfNeeded()
    {
        if (!swipeAutoScrollPosted && swipeActive && swipeAutoScrollDelta != 0)
        {
            swipeAutoScrollPosted = true;
            postDelayed(swipeAutoScrollRunnable, 16L);
        }
    }

    private void finishSwipeSelect()
    {
        boolean wasActive = swipeActive;
        swipeActive = false;
        swipePendingPos = -1;
        swipeAnchorPos = -1;
        swipeLastPos = -1;
        swipeAutoScrollDelta = 0;
        swipeAutoScrollPosted = false;
        removeCallbacks(swipeAutoScrollRunnable);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        if (wasActive && swipeSelectListener != null)
        {
            swipeSelectListener.onSwipeSelectEnd();
        }
    }

    @Override
    protected void onDetachedFromWindow()
    {
        cancelDrag();
        finishSwipeSelect();
        super.onDetachedFromWindow();
    }
}
