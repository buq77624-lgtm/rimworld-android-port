package com.local.waylith.port;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;

/** Fixed IDs, variable slot order. Only translations change while a finger is down. */
final class MovableGrid extends ViewGroup {
    interface Listener {
        void onLift(boolean lifted);
        void onOrderChanged(String encoded);
    }

    private static final int PREV = 0x010200fe, NEXT = 0x010200ff;
    private static final PathInterpolator SETTLE = new PathInterpolator(.19f, .93f, .28f, 1f);
    final DashboardOrder order;
    private final int columns, gap, lift, radius;
    private final Paint slotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Listener listener;
    private float x, y, downX, downY;
    private int original = -1, dragging = -1, slot = -1;
    private int cellHeight, stride;
    private boolean touching;

    MovableGrid(Context c, DashboardOrder order, int columns, int gapDp, int tint, Listener listener) {
        super(c);
        this.order = order;
        this.columns = columns;
        this.gap = LauncherUi.dp(c, gapDp);
        this.listener = listener;
        lift = LauncherUi.dp(c, 9);
        radius = LauncherUi.dp(c, columns == order.size() ? 26 : 20);
        slotPaint.setColor(tint);
        setClipChildren(false);
        setClipToPadding(false);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
    }

    void addTile(View v) {
        final int id = getChildCount();
        v.setFocusable(true);
        v.setOnLongClickListener(view -> {
            if (!touching || dragging >= 0 || stride < 1) return false;
            dragging = id;
            original = slot = order.slotOf(id);
            getParent().requestDisallowInterceptTouchEvent(true);
            view.animate().cancel();
            view.setPressed(false);
            view.setTranslationZ(lift);
            view.animate().scaleX(1.035f).scaleY(1.035f).setDuration(150).setInterpolator(SETTLE).start();
            listener.onLift(true);
            invalidate();
            return true;
        });
        v.setAccessibilityDelegate(new AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                int pos = order.slotOf(id);
                if (pos > 0) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(PREV, "向前移动"));
                if (pos + 1 < order.size()) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(NEXT, "向后移动"));
            }
            @Override public boolean performAccessibilityAction(View host, int action, Bundle args) {
                if (action == PREV || action == NEXT) {
                    int pos = order.slotOf(id);
                    return move(pos, pos + (action == PREV ? -1 : 1));
                }
                return super.performAccessibilityAction(host, action, args);
            }
        });
        addView(v, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    boolean isDragging() { return dragging >= 0; }

    boolean move(int from, int to) {
        if (isDragging() || !order.move(from, to)) return false;
        settle(true);
        return true;
    }

    private int leftOf(int index) { return getPaddingLeft() + (index % columns) * stride; }
    private int topOf(int index) { return getPaddingTop() + index / columns * (cellHeight + gap); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        stride = Math.max(1, (width - getPaddingLeft() - getPaddingRight() + gap) / columns);
        int cellSpec = MeasureSpec.makeMeasureSpec(Math.max(1, stride - gap), MeasureSpec.EXACTLY);
        int rows = (order.size() + columns - 1) / columns;
        int base = getPaddingTop() + getPaddingBottom() + (rows - 1) * gap;
        cellHeight = 0;
        for (int i = 0; i < getChildCount(); ++i) {
            View v = getChildAt(i);
            v.measure(cellSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            cellHeight = Math.max(cellHeight, v.getMeasuredHeight());
        }
        int height = resolveSize(base + rows * cellHeight, heightSpec);
        cellHeight = Math.max(1, (height - base) / rows);
        int hSpec = MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY);
        for (int i = 0; i < getChildCount(); ++i) getChildAt(i).measure(cellSpec, hSpec);
        setMeasuredDimension(width, height);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); ++i) {
            View v = getChildAt(order.idAt(i));
            int left = leftOf(i), top = topOf(i);
            v.layout(left, top, left + v.getMeasuredWidth(), top + cellHeight);
        }
    }

    @Override protected void dispatchDraw(Canvas c) {
        if (isDragging()) {
            int l = leftOf(slot), t = topOf(slot);
            c.drawRoundRect(l, t, l + stride - gap, t + cellHeight, radius, radius, slotPaint);
        }
        super.dispatchDraw(c);
    }

    private void drag() {
        View v = getChildAt(dragging);
        float dx = x - downX, dy = columns == order.size() ? 0 : y - downY;
        float left = Math.max(0, Math.min(getWidth() - v.getWidth(), v.getLeft() + dx));
        float top = Math.max(0, Math.min(getHeight() - v.getHeight(), v.getTop() + dy));
        v.setX(left);
        v.setY(top);
        int col = Math.max(0, Math.min(columns - 1, (int)((left + stride / 2f - getPaddingLeft()) / stride)));
        int row = Math.max(0, (int)((top + (cellHeight + gap) / 2f - getPaddingTop()) / (cellHeight + gap)));
        int target = Math.min(order.size() - 1, row * columns + col);
        if (target == slot) return;
        slot = target;
        for (int i = 0; i < order.size(); ++i) {
            if (i == original) continue;
            int dst = (i > original && i <= slot) ? i - 1 : (i < original && i >= slot) ? i + 1 : i;
            View item = getChildAt(order.idAt(i));
            item.animate().translationX(leftOf(dst) - item.getLeft()).translationY(topOf(dst) - item.getTop())
                .setDuration(165).setInterpolator(SETTLE).start();
        }
        invalidate();
    }

    private void settle(boolean changed) {
        boolean wasDragging = isDragging();
        dragging = -1;
        for (int i = 0; i < order.size(); ++i) {
            View v = getChildAt(order.idAt(i));
            float oldX = v.getX(), oldY = v.getY();
            v.animate().cancel();
            v.offsetLeftAndRight(leftOf(i) - v.getLeft());
            v.offsetTopAndBottom(topOf(i) - v.getTop());
            v.setX(oldX);
            v.setY(oldY);
            v.animate().translationX(0).translationY(0).translationZ(0).scaleX(1).scaleY(1)
                .setDuration(220).setInterpolator(SETTLE).start();
        }
        if (changed) listener.onOrderChanged(order.encode());
        if (wasDragging) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            listener.onLift(false);
        }
        invalidate();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        x = e.getX();
        y = e.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            touching = true;
            downX = x;
            downY = y;
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP ||
                action == MotionEvent.ACTION_POINTER_DOWN) touching = false;
        if (!isDragging()) return super.dispatchTouchEvent(e);
        if (action == MotionEvent.ACTION_MOVE) drag();
        if (!touching) {
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            settle(action == MotionEvent.ACTION_UP && order.move(original, slot));
        }
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        touching = false;
        if (isDragging()) settle(false);
        super.onDetachedFromWindow();
    }
}
