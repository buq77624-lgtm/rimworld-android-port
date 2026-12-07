package com.local.waylith.port;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.SeekBar;

import java.util.ArrayList;
import java.util.List;

/**
 * Finger-following horizontal page swipe between launcher tabs (pure Android SDK, no ViewPager).
 *  - Intercepts clearly horizontal drags across lists/buttons (|dx| > 1.35 |dy| past touch slop)
 *  - Also handles horizontal drags starting directly on non-clickable canvas/header/toolbar areas
 *    via onTouchEvent(ACTION_DOWN -> true)
 *  - Yields to horizontal scrollers that can scroll in the drag direction, SeekBars, non-empty
 *    focused EditTexts, mod drag handles ("drag_handle"), and anything tagged "no_swipe"
 *  - Tracks the finger 1:1 with rubber-band resistance at the first/last page
 *  - Commits on distance (14% width) or horizontal fling velocity, else springs back smoothly
 */
final class SwipeTabFrame extends FrameLayout
{
    interface Host
    {
        int currentIndex();
        int pageCount();
        boolean swipeAllowed();
        void onSwipeProgress(float pagePosition);
        void onSwipeCommit(int targetIndex, int direction);
        void onSwipeCancel();
    }

    private final Host host;
    private final int touchSlop;
    private final int minFling;
    private final float density;

    private float downX, downY;
    private boolean dragging = false;
    private boolean blocked = false;
    private float dragOriginX;
    private VelocityTracker velocity;
    private final List<View> hScrollers = new ArrayList<View>();

    private static final PathInterpolator EASE_OUT = new PathInterpolator(0.16f, 1f, 0.3f, 1f);
    private static final PathInterpolator EASE_IN = new PathInterpolator(0.5f, 0f, 0.9f, 0.6f);

    SwipeTabFrame(Context c, Host host)
    {
        super(c);
        this.host = host;
        ViewConfiguration vc = ViewConfiguration.get(c);
        this.touchSlop = vc.getScaledTouchSlop();
        this.density = c.getResources().getDisplayMetrics().density;
        this.minFling = Math.max(vc.getScaledMinimumFlingVelocity() * 4, (int) (360f * density));
    }

    private boolean canStartHorizontalSwipe(float dx, float dy)
    {
        if (Math.abs(dy) > touchSlop * 1.25f && Math.abs(dy) > Math.abs(dx))
        {
            blocked = true;
            return false;
        }
        if (Math.abs(dx) > touchSlop * 1.15f && Math.abs(dx) > Math.abs(dy) * 1.35f)
        {
            int scrollDir = dx > 0 ? -1 : 1;
            for (View v : hScrollers)
            {
                if (v.canScrollHorizontally(scrollDir))
                {
                    blocked = true;
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev)
    {
        switch (ev.getActionMasked())
        {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                dragging = false;
                hScrollers.clear();
                blocked = !host.swipeAllowed() || collectBlockers(this, ev.getRawX(), ev.getRawY());
                trackVelocity(ev, true);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (blocked || dragging) return dragging;
                trackVelocity(ev, false);
                if (canStartHorizontalSwipe(ev.getX() - downX, ev.getY() - downY))
                {
                    startDrag(ev.getX());
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                recycleVelocity();
                return false;
        }
        return false;
    }

    private void startDrag(float x)
    {
        dragging = true;
        dragOriginX = x;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        for (int i = 0; i < getChildCount(); i++)
        {
            getChildAt(i).animate().setListener(null).cancel();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev)
    {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN)
        {
            if (blocked) return false;
            trackVelocity(ev, true);
            // Accept stream when no child consumed DOWN (e.g. non-clickable canvas, header, toolbar gaps)
            return true;
        }

        if (!dragging)
        {
            if (blocked) return false;
            trackVelocity(ev, false);
            if (action == MotionEvent.ACTION_MOVE)
            {
                if (canStartHorizontalSwipe(ev.getX() - downX, ev.getY() - downY))
                {
                    startDrag(ev.getX());
                }
                return !blocked;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
            {
                recycleVelocity();
            }
            return false;
        }

        trackVelocity(ev, false);
        int w = Math.max(1, getWidth());
        int idx = host.currentIndex();
        int last = host.pageCount() - 1;
        switch (action)
        {
            case MotionEvent.ACTION_MOVE:
            {
                float off = ev.getX() - dragOriginX;
                boolean atEdge = (idx == 0 && off > 0) || (idx == last && off < 0);
                if (atEdge) off = rubberBand(off, w);
                applyOffset(off, w);
                float prog = -off / w;
                host.onSwipeProgress(Math.max(0f, Math.min(last, idx + prog)));
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
            {
                float off = ev.getX() - dragOriginX;
                float vx = 0f;
                if (velocity != null)
                {
                    velocity.computeCurrentVelocity(1000);
                    vx = velocity.getXVelocity();
                }
                recycleVelocity();
                dragging = false;
                int dir = off < 0 ? 1 : -1;
                int target = idx + dir;
                boolean far = Math.abs(off) > w * 0.14f;
                boolean fling = Math.abs(vx) > minFling && Math.signum(vx) == Math.signum(off);
                if (action == MotionEvent.ACTION_UP && (far || fling) && target >= 0 && target <= last)
                {
                    commit(target, dir, w);
                }
                else
                {
                    springBack();
                }
                return true;
            }
        }
        return true;
    }

    private void applyOffset(float off, int w)
    {
        float a = 1f - Math.min(0.50f, Math.abs(off) / w * 0.85f);
        for (int i = 0; i < getChildCount(); i++)
        {
            View ch = getChildAt(i);
            if (ch.getVisibility() != View.VISIBLE) continue;
            ch.setTranslationX(off);
            ch.setAlpha(a);
        }
    }

    private float rubberBand(float off, int w)
    {
        float s = Math.signum(off);
        float x = Math.abs(off);
        float limit = w * 0.12f;
        return s * limit * (1f - (float) Math.exp(-x / limit));
    }

    private void commit(final int target, final int dir, int w)
    {
        boolean first = true;
        for (int i = 0; i < getChildCount(); i++)
        {
            View ch = getChildAt(i);
            if (ch.getVisibility() != View.VISIBLE) continue;
            final boolean notify = first;
            first = false;
            ch.animate().translationX(-dir * w * 0.38f).alpha(0f).setDuration(125L).setInterpolator(EASE_IN)
                .setListener(notify ? new AnimatorListenerAdapter()
                {
                    boolean done = false;
                    @Override public void onAnimationEnd(Animator a)
                    {
                        if (done) return;
                        done = true;
                        host.onSwipeCommit(target, dir);
                    }
                } : null).start();
        }
        if (first) host.onSwipeCommit(target, dir);
    }

    private void springBack()
    {
        for (int i = 0; i < getChildCount(); i++)
        {
            View ch = getChildAt(i);
            ch.animate().translationX(0f).alpha(1f).setDuration(340L)
                .setInterpolator(new OvershootInterpolator(1.05f)).setListener(null).start();
        }
        host.onSwipeCancel();
    }

    /** Clears any leftover swipe transform (called before a new page enters). */
    void resetChildren()
    {
        for (int i = 0; i < getChildCount(); i++)
        {
            View ch = getChildAt(i);
            ch.animate().setListener(null).cancel();
            ch.setTranslationX(0f);
            ch.setAlpha(1f);
        }
    }

    private boolean collectBlockers(View v, float rawX, float rawY)
    {
        if (v.getVisibility() != View.VISIBLE || !hitRaw(v, rawX, rawY)) return false;
        Object tag = v.getTag();
        if ("drag_handle".equals(tag) || "no_swipe".equals(tag) || v instanceof SeekBar) return true;
        if (v instanceof EditText && v.isFocused() && ((EditText) v).getText().length() > 0) return true;
        if (v instanceof HorizontalScrollView) hScrollers.add(v);
        if (v instanceof ViewGroup)
        {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--)
            {
                if (collectBlockers(g.getChildAt(i), rawX, rawY)) return true;
            }
        }
        return false;
    }

    private final int[] loc = new int[2];

    private boolean hitRaw(View v, float rawX, float rawY)
    {
        v.getLocationOnScreen(loc);
        int pad = v instanceof SeekBar || "drag_handle".equals(v.getTag()) ? (int) (10 * density) : 0;
        return rawX >= loc[0] - pad && rawX < loc[0] + v.getWidth() + pad
            && rawY >= loc[1] - pad && rawY < loc[1] + v.getHeight() + pad;
    }

    private void trackVelocity(MotionEvent ev, boolean reset)
    {
        if (velocity == null) velocity = VelocityTracker.obtain();
        else if (reset) velocity.clear();
        velocity.addMovement(ev);
    }

    private void recycleVelocity()
    {
        if (velocity != null) { velocity.recycle(); velocity = null; }
    }

    static PathInterpolator easeOut() { return EASE_OUT; }
}
