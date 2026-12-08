package com.local.waylith.port;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Interactive coach-mark spotlight overlay anchored directly over live Launcher UI controls.
 *  - Draws a smooth hardware-accelerated EVEN_ODD cutout around the real target View
 *  - Renders animated breathing glow ring, tactical corner brackets, curved leader arrow,
 *    and an optional horizontal swipe-gesture trail directly on screen
 *  - Morphs seamlessly from one real UI control to the next across tab switches
 */
final class GuideSpotlightOverlay extends FrameLayout
{
    interface Callback
    {
        void onRequestStep(int stepIndex, int direction);
        void onFinish(boolean completed);
    }

    static final class StepSpec
    {
        final String kicker;
        final String title;
        final String body;
        final String markerLabel;
        final String[] badges;
        final boolean showSwipeHint;

        StepSpec(String kicker, String title, String body, String markerLabel, String[] badges, boolean showSwipeHint)
        {
            this.kicker = kicker;
            this.title = title;
            this.body = body;
            this.markerLabel = markerLabel;
            this.badges = badges;
            this.showSwipeHint = showSwipeHint;
        }
    }

    private final LauncherUi.Palette pal;
    private final int totalSteps;
    private final Callback callback;
    private final float density;

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint swipePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path scrimPath = new Path();
    private final Path arrowPath = new Path();
    private final RectF curRect = new RectF();
    private final RectF startRect = new RectF();
    private final RectF endRect = new RectF();
    private final RectF glowRect = new RectF();
    private final RectF badgeRect = new RectF();

    private boolean hasRect = false;
    private boolean showSwipeHint = false;
    private String curMarkerLabel = "";
    private int curStep = 0;
    private float pulsePhase = 0f;
    private float swipePhase = 0f;
    private int cardPlacement = 0; // 0=below, 1=above, 2=right, 3=left
    private float plannedCardX = 0f;
    private float plannedCardY = 0f;

    private ValueAnimator morphAnim;
    private ValueAnimator pulseAnim;

    private final LinearLayout calloutCard;
    private final TextView stepCounterTv;
    private final View[] dotViews;
    private final LinearLayout stepBodyWrap;
    private final TextView prevBtn;
    private final TextView nextBtn;

    private int insetLeft, insetTop, insetRight, insetBottom;

    GuideSpotlightOverlay(Context c, LauncherUi.Palette pal, int totalSteps, Callback callback)
    {
        super(c);
        this.pal = pal;
        this.totalSteps = totalSteps;
        this.callback = callback;
        this.density = c.getResources().getDisplayMetrics().density;

        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);

        scrimPaint.setStyle(Paint.Style.FILL);
        scrimPaint.setColor(pal.dark ? 0xBD090B0E : 0xA8111318);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setColor(pal.accent);

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(2.2f * density);
        ringPaint.setColor(pal.accent);

        bracketPaint.setStyle(Paint.Style.STROKE);
        bracketPaint.setStrokeWidth(3.0f * density);
        bracketPaint.setStrokeCap(Paint.Cap.ROUND);
        bracketPaint.setColor(0xFFFFFFFF);

        arrowPaint.setStyle(Paint.Style.STROKE);
        arrowPaint.setStrokeWidth(2.2f * density);
        arrowPaint.setStrokeCap(Paint.Cap.ROUND);
        arrowPaint.setStrokeJoin(Paint.Join.ROUND);
        arrowPaint.setPathEffect(new DashPathEffect(new float[] { 6f * density, 5f * density }, 0f));
        arrowPaint.setColor(0xFFFFFFFF);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(pal.accent);

        tagBgPaint.setStyle(Paint.Style.FILL);
        tagBgPaint.setColor(pal.accent);

        tagTextPaint.setColor(pal.dark ? 0xFF141816 : 0xFFFFFFFF);
        tagTextPaint.setTextSize(12f * density);
        tagTextPaint.setTypeface(LauncherUi.FONT_MEDIUM);

        swipePaint.setStyle(Paint.Style.STROKE);
        swipePaint.setStrokeWidth(2.6f * density);
        swipePaint.setStrokeCap(Paint.Cap.ROUND);
        swipePaint.setStrokeJoin(Paint.Join.ROUND);
        swipePaint.setColor(0xFFFFFFFF);

        // Floating anchored callout card
        calloutCard = new LinearLayout(c);
        calloutCard.setOrientation(LinearLayout.VERTICAL);
        calloutCard.setBackground(LauncherUi.roundRect(c, pal.card, pal.cardBorder, 18f));
        calloutCard.setElevation(LauncherUi.dp(c, 12f));
        int hPad = LauncherUi.dp(c, 18f);
        calloutCard.setPadding(hPad, LauncherUi.dp(c, 15f), hPad, LauncherUi.dp(c, 14f));
        calloutCard.setClickable(true);

        // Header row: step counter + morphing dots + dismiss
        LinearLayout topRow = LauncherUi.row(c);
        stepCounterTv = LauncherUi.goldTag(c, pal, "01 / 0" + totalSteps);
        stepCounterTv.setTypeface(LauncherUi.FONT_MONO);
        topRow.addView(stepCounterTv);
        topRow.addView(LauncherUi.hGap(c, 10));

        LinearLayout dotsWrap = LauncherUi.row(c);
        dotViews = new View[totalSteps];
        for (int i = 0; i < totalSteps; i++)
        {
            final int targetIdx = i;
            View dv = new View(c);
            dv.setClickable(true);
            dv.setFocusable(true);
            dv.setOnClickListener(new OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    if (targetIdx != curStep && GuideSpotlightOverlay.this.callback != null)
                    {
                        GuideSpotlightOverlay.this.callback.onRequestStep(targetIdx, targetIdx > curStep ? 1 : -1);
                    }
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LauncherUi.dp(c, i == 0 ? 22f : 6.5f), LauncherUi.dp(c, 6.5f));
            if (i < totalSteps - 1) dlp.rightMargin = LauncherUi.dp(c, 5f);
            dotsWrap.addView(dv, dlp);
            dotViews[i] = dv;
        }
        topRow.addView(dotsWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = LauncherUi.text(c, "退出引导", 12.5f, pal.secondary, true);
        closeBtn.setPadding(LauncherUi.dp(c, 8f), LauncherUi.dp(c, 4f), LauncherUi.dp(c, 2f), LauncherUi.dp(c, 4f));
        closeBtn.setClickable(true);
        closeBtn.setFocusable(true);
        closeBtn.setOnClickListener(new OnClickListener()
        {
            @Override public void onClick(View v) { dismissAnimated(false); }
        });
        LauncherUi.attachPressMotion(closeBtn);
        topRow.addView(closeBtn);
        calloutCard.addView(topRow);

        stepBodyWrap = new LinearLayout(c);
        stepBodyWrap.setOrientation(LinearLayout.VERTICAL);
        stepBodyWrap.setPadding(0, LauncherUi.dp(c, 10f), 0, LauncherUi.dp(c, 12f));
        calloutCard.addView(stepBodyWrap);

        // Footer row: prev + next/done
        LinearLayout foot = LauncherUi.row(c);
        prevBtn = LauncherUi.neutralButton(c, pal, "‹ 上一步", new OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (curStep > 0 && GuideSpotlightOverlay.this.callback != null)
                {
                    GuideSpotlightOverlay.this.callback.onRequestStep(curStep - 1, -1);
                }
            }
        });
        foot.addView(prevBtn);
        foot.addView(LauncherUi.flexSpacer(c));

        nextBtn = LauncherUi.primaryButton(c, pal, "下一步 ›", new OnClickListener()
        {
            @Override public void onClick(View v)
            {
                if (curStep < GuideSpotlightOverlay.this.totalSteps - 1)
                {
                    if (GuideSpotlightOverlay.this.callback != null)
                    {
                        GuideSpotlightOverlay.this.callback.onRequestStep(curStep + 1, 1);
                    }
                }
                else
                {
                    dismissAnimated(true);
                }
            }
        });
        foot.addView(nextBtn);
        calloutCard.addView(foot);

        int maxCardW = LauncherUi.dialogWidthPx(c, 430);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(maxCardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.TOP | Gravity.START;
        addView(calloutCard, clp);

        // Tap outside callout advances to next step smoothly
        setOnTouchListener(new OnTouchListener()
        {
            @Override public boolean onTouch(View v, MotionEvent ev)
            {
                if (ev.getActionMasked() == MotionEvent.ACTION_UP)
                {
                    float x = ev.getX(), y = ev.getY();
                    boolean inCard = x >= calloutCard.getX() && x <= calloutCard.getX() + calloutCard.getWidth()
                        && y >= calloutCard.getY() && y <= calloutCard.getY() + calloutCard.getHeight();
                    if (!inCard)
                    {
                        if (curStep < GuideSpotlightOverlay.this.totalSteps - 1)
                        {
                            if (GuideSpotlightOverlay.this.callback != null)
                            {
                                GuideSpotlightOverlay.this.callback.onRequestStep(curStep + 1, 1);
                            }
                        }
                        else
                        {
                            dismissAnimated(true);
                        }
                        return true;
                    }
                }
                return true;
            }
        });

        startPulseLoop();
        setAlpha(0f);
        animate().alpha(1f).setDuration(240L).setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
    }

    void setSafeInsets(int l, int t, int r, int b)
    {
        insetLeft = l;
        insetTop = t;
        insetRight = r;
        insetBottom = b;
    }

    private void startPulseLoop()
    {
        pulseAnim = ValueAnimator.ofFloat(0f, 1f);
        pulseAnim.setDuration(1500L);
        pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
        pulseAnim.setInterpolator(new LinearInterpolator());
        pulseAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener()
        {
            @Override public void onAnimationUpdate(ValueAnimator animation)
            {
                float f = (Float) animation.getAnimatedValue();
                pulsePhase = f;
                swipePhase = f;
                invalidate();
            }
        });
        pulseAnim.start();
    }

    void showStep(int stepIndex, int direction, StepSpec spec, RectF targetRectInParent)
    {
        showStep(stepIndex, direction, spec, targetRectInParent, null);
    }

    void showStep(int stepIndex, int direction, StepSpec spec, RectF targetRectInParent, View extraView)
    {
        this.curStep = stepIndex;
        this.showSwipeHint = spec.showSwipeHint;
        this.curMarkerLabel = spec.markerLabel != null ? spec.markerLabel : "";

        stepCounterTv.setText(String.format(Locale.US, "%02d / %02d", stepIndex + 1, totalSteps));
        LauncherUi.popBadge(stepCounterTv);

        // Animate morphing step dots
        for (int i = 0; i < totalSteps; i++)
        {
            final View dv = dotViews[i];
            boolean active = (i == stepIndex);
            dv.setBackground(LauncherUi.roundRect(getContext(),
                active ? pal.accent : (i < stepIndex ? ((pal.accent & 0x00FFFFFF) | 0x66000000) : pal.inputBg), 0, 99f));
            final int targetW = LauncherUi.dp(getContext(), active ? 22f : 6.5f);
            final ViewGroup.LayoutParams lp = dv.getLayoutParams();
            if (lp.width != targetW)
            {
                ValueAnimator wa = ValueAnimator.ofInt(lp.width, targetW);
                wa.setDuration(220L);
                wa.setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f));
                wa.addUpdateListener(new ValueAnimator.AnimatorUpdateListener()
                {
                    @Override public void onAnimationUpdate(ValueAnimator a)
                    {
                        lp.width = (Integer) a.getAnimatedValue();
                        dv.setLayoutParams(lp);
                    }
                });
                wa.start();
            }
        }

        prevBtn.setVisibility(stepIndex > 0 ? View.VISIBLE : View.INVISIBLE);
        nextBtn.setText(stepIndex == totalSteps - 1 ? "开始使用 ✓" : "下一步 ›");

        // Build callout card body
        stepBodyWrap.removeAllViews();
        LinearLayout content = new LinearLayout(getContext());
        content.setOrientation(LinearLayout.VERTICAL);

        content.addView(LauncherUi.kicker(getContext(), pal, spec.kicker));
        content.addView(LauncherUi.vGap(getContext(), 3));
        content.addView(LauncherUi.text(getContext(), spec.title, 16.5f, pal.label, true));
        content.addView(LauncherUi.vGap(getContext(), 5));
        TextView bodyTv = LauncherUi.text(getContext(), spec.body, 13f, pal.secondary, false);
        bodyTv.setLineSpacing(LauncherUi.dp(getContext(), 3f), 1f);
        content.addView(bodyTv);

        if (spec.badges != null && spec.badges.length > 0)
        {
            content.addView(LauncherUi.vGap(getContext(), 9));
            android.widget.HorizontalScrollView hsv = new android.widget.HorizontalScrollView(getContext());
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout chipRow = LauncherUi.row(getContext());
            for (int i = 0; i < spec.badges.length; i++)
            {
                TextView chip = LauncherUi.tag(getContext(), spec.badges[i],
                    i == 0 ? pal.accentTint : pal.inputBg,
                    i == 0 ? pal.accent : pal.label);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < spec.badges.length - 1) clp.rightMargin = LauncherUi.dp(getContext(), 6f);
                chip.setAlpha(0f);
                chip.setTranslationY(LauncherUi.dp(getContext(), 5f));
                chip.animate().alpha(1f).translationY(0f).setStartDelay(55L + i * 40L).setDuration(220L)
                    .setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
                chipRow.addView(chip, clp);
            }
            hsv.addView(chipRow);
            content.addView(hsv);
        }

        if (extraView != null)
        {
            content.addView(LauncherUi.vGap(getContext(), 10));
            content.addView(extraView);
        }

        stepBodyWrap.addView(content);
        LauncherUi.animateViewSlideIn(content, direction);

        // Animate spotlight cutout rect morphing onto target view
        if (morphAnim != null) morphAnim.cancel();
        if (targetRectInParent != null && targetRectInParent.width() > 4f && targetRectInParent.height() > 4f)
        {
            endRect.set(targetRectInParent);
            if (!hasRect)
            {
                curRect.set(endRect);
                hasRect = true;
                positionCalloutCard(false);
                invalidate();
            }
            else
            {
                startRect.set(curRect);
                morphAnim = ValueAnimator.ofFloat(0f, 1f);
                morphAnim.setDuration(360L);
                morphAnim.setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f));
                morphAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener()
                {
                    @Override public void onAnimationUpdate(ValueAnimator a)
                    {
                        float t = (Float) a.getAnimatedValue();
                        curRect.set(
                            lerp(startRect.left, endRect.left, t),
                            lerp(startRect.top, endRect.top, t),
                            lerp(startRect.right, endRect.right, t),
                            lerp(startRect.bottom, endRect.bottom, t)
                        );
                        invalidate();
                    }
                });
                morphAnim.start();
                positionCalloutCard(true);
            }
        }
        else
        {
            hasRect = false;
            positionCalloutCard(true);
            invalidate();
        }
    }

    private void positionCalloutCard(final boolean animate)
    {
        calloutCard.post(new Runnable()
        {
            @Override public void run()
            {
                int w = getWidth();
                int h = getHeight();
                if (w <= 0 || h <= 0) return;
                int cw = calloutCard.getWidth();
                int ch = calloutCard.getHeight();
                if (cw <= 0 || ch <= 0)
                {
                    calloutCard.measure(
                        MeasureSpec.makeMeasureSpec(LauncherUi.dialogWidthPx(getContext(), 430), MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST));
                    cw = calloutCard.getMeasuredWidth();
                    ch = calloutCard.getMeasuredHeight();
                }
                int margin = LauncherUi.dp(getContext(), 16f);
                int gap = LauncherUi.dp(getContext(), 28f);
                float minX = insetLeft + margin;
                float maxX = Math.max(minX, w - insetRight - margin - cw);
                float minY = insetTop + margin;
                float maxY = Math.max(minY, h - insetBottom - margin - ch);

                float targetX;
                float targetY;
                if (hasRect)
                {
                    float spaceBelow = (h - insetBottom - margin) - endRect.bottom;
                    float spaceAbove = endRect.top - (insetTop + margin);
                    float spaceRight = (w - insetRight - margin) - endRect.right;
                    float spaceLeft = endRect.left - (insetLeft + margin);

                    // Prefer side placement on wide screens when the spotlight occupies a single column
                    if (spaceRight >= cw + gap)
                    {
                        cardPlacement = 2; // right
                        targetX = endRect.right + gap;
                        targetY = endRect.centerY() - ch * 0.5f;
                    }
                    else if (spaceLeft >= cw + gap)
                    {
                        cardPlacement = 3; // left
                        targetX = endRect.left - gap - cw;
                        targetY = endRect.centerY() - ch * 0.5f;
                    }
                    else if (spaceBelow >= ch + gap || spaceBelow >= spaceAbove)
                    {
                        cardPlacement = 0; // below
                        targetX = endRect.centerX() - cw * 0.5f;
                        targetY = endRect.bottom + gap;
                    }
                    else
                    {
                        cardPlacement = 1; // above
                        targetX = endRect.centerX() - cw * 0.5f;
                        targetY = endRect.top - gap - ch;
                    }
                }
                else
                {
                    cardPlacement = 0;
                    targetX = (w - cw) * 0.5f;
                    targetY = (h - ch) * 0.5f;
                }

                targetX = Math.max(minX, Math.min(maxX, targetX));
                targetY = Math.max(minY, Math.min(maxY, targetY));
                plannedCardX = targetX;
                plannedCardY = targetY;

                calloutCard.animate().cancel();
                if (animate && calloutCard.getAlpha() > 0.1f)
                {
                    calloutCard.animate().x(targetX).y(targetY).alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(320L)
                        .setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
                }
                else
                {
                    calloutCard.setX(targetX);
                    calloutCard.setY(targetY + LauncherUi.dp(getContext(), 16f));
                    calloutCard.setAlpha(0f);
                    calloutCard.setScaleX(0.95f);
                    calloutCard.setScaleY(0.95f);
                    calloutCard.animate().y(targetY).alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(260L)
                        .setInterpolator(new PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
                }
                invalidate();
            }
        });
    }

    void dismissAnimated(final boolean completed)
    {
        if (pulseAnim != null) pulseAnim.cancel();
        if (morphAnim != null) morphAnim.cancel();
        animate().alpha(0f).setDuration(200L).setListener(new AnimatorListenerAdapter()
        {
            @Override public void onAnimationEnd(Animator animation)
            {
                if (getParent() instanceof ViewGroup)
                {
                    ((ViewGroup) getParent()).removeView(GuideSpotlightOverlay.this);
                }
                if (callback != null) callback.onFinish(completed);
            }
        }).start();
    }

    @Override
    protected void onDetachedFromWindow()
    {
        super.onDetachedFromWindow();
        if (pulseAnim != null) pulseAnim.cancel();
        if (morphAnim != null) morphAnim.cancel();
    }

    @Override
    protected void onDraw(Canvas canvas)
    {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float radius = 15f * density;

        // 1. Hardware-accelerated EVEN_ODD cutout scrim
        scrimPath.reset();
        scrimPath.setFillType(Path.FillType.EVEN_ODD);
        scrimPath.addRect(0f, 0f, w, h, Path.Direction.CW);
        if (hasRect)
        {
            scrimPath.addRoundRect(curRect, radius, radius, Path.Direction.CW);
        }
        canvas.drawPath(scrimPath, scrimPaint);

        if (!hasRect) return;

        // 2. Animated breathing outer halo ring
        float pulseExpand = pulsePhase * 11f * density;
        int haloAlpha = Math.round((1f - pulsePhase) * 180f);
        glowPaint.setAlpha(Math.max(0, Math.min(255, haloAlpha)));
        glowPaint.setStrokeWidth((2.5f - pulsePhase * 1.2f) * density);
        glowRect.set(
            curRect.left - pulseExpand,
            curRect.top - pulseExpand,
            curRect.right + pulseExpand,
            curRect.bottom + pulseExpand
        );
        canvas.drawRoundRect(glowRect, radius + pulseExpand * 0.5f, radius + pulseExpand * 0.5f, glowPaint);

        // 3. Crisp inner accent highlight border
        canvas.drawRoundRect(curRect, radius, radius, ringPaint);

        // 4. Tactical L-shaped corner brackets hugging the spotlight
        float arm = Math.min(12f * density, Math.min(curRect.width(), curRect.height()) * 0.25f);
        float off = 3.5f * density;
        float l = curRect.left - off, t = curRect.top - off, r = curRect.right + off, b = curRect.bottom + off;
        // Top-left
        canvas.drawLine(l, t + arm, l, t, bracketPaint);
        canvas.drawLine(l, t, l + arm, t, bracketPaint);
        // Top-right
        canvas.drawLine(r - arm, t, r, t, bracketPaint);
        canvas.drawLine(r, t, r, t + arm, bracketPaint);
        // Bottom-left
        canvas.drawLine(l, b - arm, l, b, bracketPaint);
        canvas.drawLine(l, b, l + arm, b, bracketPaint);
        // Bottom-right
        canvas.drawLine(r - arm, b, r, b, bracketPaint);
        canvas.drawLine(r, b, r, b - arm, bracketPaint);

        // 5. Floating marker badge pinned directly on the spotlight border ("这是干什么的" 视觉标识)
        if (!curMarkerLabel.isEmpty())
        {
            float tw = tagTextPaint.measureText(curMarkerLabel);
            float padH = 10f * density;
            float bh = 24f * density;
            float bw = tw + padH * 2f;
            float bx = Math.max(insetLeft + 10f * density, Math.min(w - insetRight - 10f * density - bw, curRect.left + 8f * density));
            float by = (cardPlacement == 1) ? (curRect.bottom + 8f * density) : (curRect.top - bh - 8f * density);
            if (by < insetTop + 6f * density) by = curRect.bottom + 8f * density;
            if (by + bh > h - insetBottom - 6f * density) by = curRect.top - bh - 8f * density;
            badgeRect.set(bx, by, bx + bw, by + bh);
            canvas.drawRoundRect(badgeRect, bh * 0.5f, bh * 0.5f, tagBgPaint);
            Paint.FontMetrics fm = tagTextPaint.getFontMetrics();
            float textY = badgeRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(curMarkerLabel, bx + padH, textY, tagTextPaint);
        }

        // 6. Dashed curved leader arrow connecting spotlight edge to the floating callout card
        float cw = calloutCard.getWidth();
        float ch = calloutCard.getHeight();
        if (cw > 0 && ch > 0)
        {
            float cx = calloutCard.getX();
            float cy = calloutCard.getY();
            float startX, startY, endX, endY, ctrlX, ctrlY;
            float axDir = 0f, ayDir = 0f;
            if (cardPlacement == 2) // card to right of spotlight
            {
                startX = curRect.right + 5f * density;
                startY = Math.max(curRect.top + 18f * density, Math.min(curRect.bottom - 18f * density, cy + ch * 0.5f));
                endX = cx - 4f * density;
                endY = cy + ch * 0.5f;
                ctrlX = (startX + endX) * 0.5f;
                ctrlY = startY;
                axDir = -1f;
            }
            else if (cardPlacement == 3) // card to left of spotlight
            {
                startX = curRect.left - 5f * density;
                startY = Math.max(curRect.top + 18f * density, Math.min(curRect.bottom - 18f * density, cy + ch * 0.5f));
                endX = cx + cw + 4f * density;
                endY = cy + ch * 0.5f;
                ctrlX = (startX + endX) * 0.5f;
                ctrlY = startY;
                axDir = 1f;
            }
            else if (cardPlacement == 1) // card above spotlight
            {
                startX = Math.max(curRect.left + 18f * density, Math.min(curRect.right - 18f * density, cx + cw * 0.5f));
                startY = curRect.top - 5f * density;
                endX = cx + cw * 0.5f;
                endY = cy + ch + 4f * density;
                ctrlX = startX;
                ctrlY = (startY + endY) * 0.5f;
                ayDir = 1f;
            }
            else // card below spotlight
            {
                startX = Math.max(curRect.left + 18f * density, Math.min(curRect.right - 18f * density, cx + cw * 0.5f));
                startY = curRect.bottom + 5f * density;
                endX = cx + cw * 0.5f;
                endY = cy - 4f * density;
                ctrlX = startX;
                ctrlY = (startY + endY) * 0.5f;
                ayDir = -1f;
            }

            float dist = (float) Math.hypot(endX - startX, endY - startY);
            if (dist > 10f * density)
            {
                arrowPath.reset();
                arrowPath.moveTo(startX, startY);
                arrowPath.quadTo(ctrlX, ctrlY, endX, endY);
                canvas.drawPath(arrowPath, arrowPaint);
                canvas.drawCircle(startX, startY, 4.2f * density, dotPaint);
                float ah = 6.5f * density;
                if (axDir != 0f)
                {
                    canvas.drawLine(startX, startY, startX - axDir * ah, startY - ah * 0.7f, bracketPaint);
                    canvas.drawLine(startX, startY, startX - axDir * ah, startY + ah * 0.7f, bracketPaint);
                }
                else
                {
                    canvas.drawLine(startX, startY, startX - ah * 0.7f, startY - ayDir * ah, bracketPaint);
                    canvas.drawLine(startX, startY, startX + ah * 0.7f, startY - ayDir * ah, bracketPaint);
                }
            }
        }

        // 7. Optional animated horizontal swipe hint (← 左右滑动 →) drawn live above the Dock
        if (showSwipeHint)
        {
            float cy = Math.max(insetTop + 56f * density, curRect.top - 34f * density);
            if (cardPlacement == 1 && calloutCard.getY() > 0)
            {
                cy = Math.max(insetTop + 44f * density, calloutCard.getY() - 28f * density);
            }
            float cx = w * 0.5f;
            float span = 68f * density;
            float osc = (float) Math.sin(swipePhase * Math.PI * 2.0) * span;
            float px = cx + osc;
            swipePaint.setAlpha(135);
            canvas.drawLine(cx - span, cy, cx + span, cy, swipePaint);
            float chev = 7f * density;
            canvas.drawLine(cx - span + chev, cy - chev, cx - span, cy, swipePaint);
            canvas.drawLine(cx - span + chev, cy + chev, cx - span, cy, swipePaint);
            canvas.drawLine(cx + span - chev, cy - chev, cx + span, cy, swipePaint);
            canvas.drawLine(cx + span - chev, cy + chev, cx + span, cy, swipePaint);
            canvas.drawCircle(px, cy, 8f * density, dotPaint);
            swipePaint.setAlpha(245);
            canvas.drawCircle(px, cy, 11f * density, swipePaint);
        }
    }

    private static float lerp(float a, float b, float t)
    {
        return a + (b - a) * t;
    }
}
