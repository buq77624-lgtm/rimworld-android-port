package com.local.waylith.port;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;

import java.util.Random;

/**
 * Cold-start launch overlay supporting:
 *  - STYLE_DEFAULT: Arknights-inspired tactical silver reticle + RimWorld 5-point star
 *  - STYLE_GEMINI_STARLIGHT: Optional "双子星" heterochromia starlight & mascot cutout choreography (4.2s)
 *  - STYLE_GEMINI_DESK: Optional "双子星" midnight coding desk compact choreography (2.6s)
 * Tap anywhere at any moment to skip cleanly.
 */
final class LaunchSplashOverlay extends View
{
    static final String STYLE_DEFAULT = "default";
    static final String STYLE_GEMINI_STARLIGHT = "gemini_starlight";
    static final String STYLE_GEMINI_DESK = "gemini_desk";
    static final String STYLE_SCHALE_SHITTIM = "schale_shittim";
    static final String STYLE_ORBITAL_DROP = "orbital_drop";

    private static final long TOTAL_MS = 3350L;
    private static final long STARLIGHT_MS = 4200L;
    private static final long DESK_MS = 2600L;
    private static final long SCHALE_MS = 3200L;
    private static final long ORBITAL_MS = 2800L;

    private final String style;
    private final long totalMs;
    private final String tagline;
    private final String versionLabel;
    private final Runnable onFinished;
    private final float density;

    private float timeSec = 0f;
    private ValueAnimator animator;
    private boolean dismissed = false;
    private Bitmap geminiBitmap;
    private Bitmap aronaBitmap;
    private Bitmap planaBitmap;

    // Reusable drawing tools (zero allocations in onDraw for 120/165Hz smoothness)
    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hairlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reticlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint orbitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint monoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint accentPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint earPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private final Path starPath = new Path();
    private final Path starSegment = new Path();
    private final Path ringArc1 = new Path();
    private final Path ringArc2 = new Path();
    private final Path ringSeg1 = new Path();
    private final Path ringSeg2 = new Path();
    private final Path sheenClipPath = new Path();
    private final Path fourStarUnitPath = new Path();
    private final Path earTriPath = new Path();
    private final Path tailPath = new Path();
    private final Path spinnerPath = new Path();
    private final RectF tempRect = new RectF();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final PathMeasure pmStar = new PathMeasure();
    private final PathMeasure pmRing1 = new PathMeasure();
    private final PathMeasure pmRing2 = new PathMeasure();

    // Deterministic starfield & cached Gemini shaders
    private final float[] bgStarX = new float[28];
    private final float[] bgStarY = new float[28];
    private final float[] bgStarR = new float[28];
    private final float[] bgStarPh = new float[28];
    private Shader crimsonGlowShader;
    private Shader amberGlowShader;
    private Shader prismGlowShader;
    private Shader prismStarShader;
    private Shader deskVigShader;
    private Shader deskLampShader;
    private Shader deskWaveShader;
    private int geminiBuiltW = -1, geminiBuiltH = -1;

    // Cached shaders for Schale Shittim Chest & Orbital Drop (zero per-frame alloc)
    private Shader schaleBgShader;
    private Shader schaleCyanGlow;
    private Shader schaleRoseGlow;
    private Shader schaleHaloSweep;
    private Shader schaleScanShader;
    private Shader schaleBarShader;
    private Shader orbitalBgShader;
    private Shader orbitalRimShader;
    private Shader orbitalLimbShader;
    private Shader orbitalAmberGlow;
    private Shader orbitalTealGlow;
    private int extraBuiltW = -1, extraBuiltH = -1;
    private final Path extraPath = new Path();
    private final float[] schaleGlyphX = { 0.09f, 0.16f, 0.84f, 0.91f, 0.12f, 0.88f, 0.48f, 0.54f };
    private final float[] schaleGlyphY = { 0.18f, 0.28f, 0.19f, 0.30f, 0.78f, 0.76f, 0.11f, 0.88f };
    private final float[] schaleGlyphSz = { 8f, 6.5f, 7.5f, 8.5f, 7f, 6.5f, 6f, 7f };
    private final int[] schaleGlyphKind = { 0, 1, 2, 3, 3, 0, 2, 1 };

    private float builtSize = -1f;
    private float builtCx = 0f, builtCy = 0f;
    private float emblemRadius = 0f;

    LaunchSplashOverlay(Context c, String customTagline, String versionText, Runnable onFinished)
    {
        this(c, STYLE_DEFAULT, customTagline, versionText, onFinished);
    }

    LaunchSplashOverlay(Context c, String splashStyle, String customTagline, String versionText, Runnable onFinished)
    {
        super(c);
        this.density = c.getResources().getDisplayMetrics().density;
        String cleanStyle = splashStyle != null ? splashStyle.trim() : STYLE_DEFAULT;
        if (!STYLE_GEMINI_STARLIGHT.equals(cleanStyle)
            && !STYLE_GEMINI_DESK.equals(cleanStyle)
            && !STYLE_SCHALE_SHITTIM.equals(cleanStyle)
            && !STYLE_ORBITAL_DROP.equals(cleanStyle))
        {
            cleanStyle = STYLE_DEFAULT;
        }
        this.style = cleanStyle;
        this.totalMs = STYLE_GEMINI_STARLIGHT.equals(cleanStyle) ? STARLIGHT_MS
            : (STYLE_GEMINI_DESK.equals(cleanStyle) ? DESK_MS
            : (STYLE_SCHALE_SHITTIM.equals(cleanStyle) ? SCHALE_MS
            : (STYLE_ORBITAL_DROP.equals(cleanStyle) ? ORBITAL_MS : TOTAL_MS)));
        this.tagline = (customTagline != null && !customTagline.trim().isEmpty())
            ? customTagline.trim()
            : "请为坠落边缘世界的人类命名";
        this.versionLabel = (versionText != null && !versionText.trim().isEmpty()) ? versionText.trim() : "1.7";
        this.onFinished = onFinished;

        setClickable(true);
        setFocusable(true);

        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(STYLE_DEFAULT.equals(cleanStyle) ? 0xFF131210
            : (STYLE_SCHALE_SHITTIM.equals(cleanStyle) ? 0xFF0A1224
            : (STYLE_ORBITAL_DROP.equals(cleanStyle) ? 0xFF090C11 : 0xFF0E0C1F)));

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1f, 0.7f * density));
        gridPaint.setColor(0xFFFFFFFF);

        hairlinePaint.setStyle(Paint.Style.STROKE);
        hairlinePaint.setStrokeWidth(Math.max(1f, 1.0f * density));
        hairlinePaint.setColor(0xFFFFFFFF);

        reticlePaint.setStyle(Paint.Style.STROKE);
        reticlePaint.setStrokeWidth(2.0f * density);
        reticlePaint.setStrokeCap(Paint.Cap.SQUARE);
        reticlePaint.setColor(0xFFE6ECF5);

        orbitPaint.setStyle(Paint.Style.STROKE);
        orbitPaint.setStrokeWidth(1.1f * density);
        orbitPaint.setPathEffect(new DashPathEffect(new float[] { 4f * density, 6f * density }, 0f));
        orbitPaint.setColor(0xFFFFFFFF);

        ringStrokePaint.setStyle(Paint.Style.STROKE);
        ringStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        ringStrokePaint.setColor(0xFFEFF3F8);

        starStrokePaint.setStyle(Paint.Style.STROKE);
        starStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        starStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        starStrokePaint.setColor(0xFFF5F8FC);

        fillPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
        keyPaint.setStyle(Paint.Style.FILL);
        earPaint.setStyle(Paint.Style.FILL);

        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titlePaint.setTextAlign(Paint.Align.CENTER);
        titlePaint.setColor(0xFFF4F6FA);

        monoPaint.setTypeface(Typeface.MONOSPACE);
        monoPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10.5f, c.getResources().getDisplayMetrics()));
        monoPaint.setColor(0xFF9EA8B8);

        accentPaint.setStyle(Paint.Style.FILL);
        accentPaint.setColor(0xFF93C2AC);

        if (STYLE_GEMINI_STARLIGHT.equals(cleanStyle))
        {
            geminiBitmap = LauncherUi.loadThemeAssetBitmap(c, "gemini_cutout.png", 920);
        }
        else if (STYLE_GEMINI_DESK.equals(cleanStyle))
        {
            geminiBitmap = LauncherUi.loadThemeAssetBitmap(c, "gemini_desk.jpg", 1280);
        }
        else if (STYLE_SCHALE_SHITTIM.equals(cleanStyle))
        {
            aronaBitmap = LauncherUi.loadThemeAssetBitmap(c, "ba_arona_etched_light.png", 512);
            planaBitmap = LauncherUi.loadThemeAssetBitmap(c, "ba_plana_etched_dark.png", 512);
        }

        buildGeminiUnitGeometry();

        // Tap anywhere to skip smoothly
        setOnClickListener(new OnClickListener()
        {
            @Override public void onClick(View v) { skipNow(); }
        });
    }

    private void buildGeminiUnitGeometry()
    {
        float r = 0.28f;
        fourStarUnitPath.reset();
        fourStarUnitPath.moveTo(0f, -1f);
        fourStarUnitPath.quadTo(r * 0.55f, -r * 0.55f, 1f, 0f);
        fourStarUnitPath.quadTo(r * 0.55f, r * 0.55f, 0f, 1f);
        fourStarUnitPath.quadTo(-r * 0.55f, r * 0.55f, -1f, 0f);
        fourStarUnitPath.quadTo(-r * 0.55f, -r * 0.55f, 0f, -1f);
        fourStarUnitPath.close();

        earTriPath.reset();
        earTriPath.moveTo(-1f, 0f);
        earTriPath.lineTo(0f, -1.4f);
        earTriPath.lineTo(1f, 0f);
        earTriPath.close();

        spinnerPath.reset();
        for (int a = 0; a < 18; a++)
        {
            float rad = a * 0.36f;
            float rr = (a * 0.62f) * density;
            float px = (float) (Math.cos(rad) * rr);
            float py = (float) (Math.sin(rad) * rr);
            if (a == 0) spinnerPath.moveTo(px, py);
            else spinnerPath.lineTo(px, py);
        }

        Random rnd = new Random(2026L);
        for (int i = 0; i < bgStarX.length; i++)
        {
            bgStarX[i] = 0.03f + 0.94f * rnd.nextFloat();
            bgStarY[i] = 0.04f + 0.90f * rnd.nextFloat();
            bgStarR[i] = (0.9f + (i % 3) * 0.6f) * density;
            bgStarPh[i] = i * 1.17f;
        }
    }

    void start()
    {
        float scale = 1f;
        try
        {
            scale = Settings.Global.getFloat(getContext().getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        }
        catch (Throwable ignored) {}
        if (scale <= 0.01f)
        {
            timeSec = Math.max(0.1f, totalMs / 1000f - 0.55f);
            invalidate();
            postDelayed(new Runnable()
            {
                @Override public void run() { finishAndDetach(); }
            }, 550L);
            return;
        }

        animator = ValueAnimator.ofFloat(0f, totalMs / 1000f);
        animator.setDuration(totalMs);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener()
        {
            @Override public void onAnimationUpdate(ValueAnimator va)
            {
                timeSec = (Float) va.getAnimatedValue();
                invalidate();
            }
        });
        animator.addListener(new AnimatorListenerAdapter()
        {
            @Override public void onAnimationEnd(Animator animation)
            {
                finishAndDetach();
            }
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow()
    {
        super.onDetachedFromWindow();
        if (animator != null)
        {
            animator.cancel();
            animator = null;
        }
        if (geminiBitmap != null && !geminiBitmap.isRecycled())
        {
            geminiBitmap.recycle();
            geminiBitmap = null;
        }
        if (aronaBitmap != null && !aronaBitmap.isRecycled())
        {
            aronaBitmap.recycle();
            aronaBitmap = null;
        }
        if (planaBitmap != null && !planaBitmap.isRecycled())
        {
            planaBitmap.recycle();
            planaBitmap = null;
        }
    }

    private void skipNow()
    {
        if (dismissed) return;
        dismissed = true;
        if (animator != null) animator.cancel();
        animate().alpha(0f).setDuration(180L).setListener(new AnimatorListenerAdapter()
        {
            @Override public void onAnimationEnd(Animator animation)
            {
                detachSelf();
            }
        }).start();
    }

    private void finishAndDetach()
    {
        if (dismissed) return;
        dismissed = true;
        detachSelf();
    }

    private void detachSelf()
    {
        if (geminiBitmap != null && !geminiBitmap.isRecycled())
        {
            geminiBitmap.recycle();
            geminiBitmap = null;
        }
        if (aronaBitmap != null && !aronaBitmap.isRecycled())
        {
            aronaBitmap.recycle();
            aronaBitmap = null;
        }
        if (planaBitmap != null && !planaBitmap.isRecycled())
        {
            planaBitmap.recycle();
            planaBitmap = null;
        }
        if (getParent() instanceof ViewGroup)
        {
            ((ViewGroup) getParent()).removeView(this);
        }
        if (onFinished != null) onFinished.run();
    }

    private void ensureGeometry(int w, int h)
    {
        float minDim = Math.min(w, h);
        float cx = w * 0.5f;
        float cy = h < 440f * density ? h * 0.38f : h * 0.43f;
        if (Math.abs(minDim - builtSize) < 1f && Math.abs(cx - builtCx) < 1f && Math.abs(cy - builtCy) < 1f) return;
        builtSize = minDim;
        builtCx = cx;
        builtCy = cy;
        emblemRadius = Math.min(82f * density, Math.min(minDim * 0.145f, h * 0.145f));

        float ringStroke = emblemRadius * 0.24f;
        ringStrokePaint.setStrokeWidth(ringStroke);
        starStrokePaint.setStrokeWidth(2.4f * density);

        // Two counter-sweeping 180-degree ring arcs (top -> bottom left & right)
        float rMid = emblemRadius;
        tempRect.set(cx - rMid, cy - rMid, cx + rMid, cy + rMid);
        ringArc1.reset();
        ringArc1.addArc(tempRect, -90f, 180f);
        ringArc2.reset();
        ringArc2.addArc(tempRect, 90f, 180f);
        pmRing1.setPath(ringArc1, false);
        pmRing2.setPath(ringArc2, false);

        // Exact RimWorld 5-pointed sheriff star with crisp rounded tips
        buildRimWorldStarPath(starPath, cx, cy, emblemRadius * 0.67f, emblemRadius * 0.34f);
        pmStar.setPath(starPath, false);

        // Clip path for diagonal metallic sheen sweep (ring + star silhouette)
        sheenClipPath.reset();
        sheenClipPath.addCircle(cx, cy, emblemRadius + ringStroke * 0.55f, Path.Direction.CW);

        // Brushed vertical silver gradient matching original RimWorld emblem
        LinearGradient metallic = new LinearGradient(
            cx, cy - emblemRadius * 1.15f,
            cx, cy + emblemRadius * 1.15f,
            new int[] { 0xFFFFFFFF, 0xFFD9DFE8, 0xFF9EA7B4 },
            new float[] { 0f, 0.52f, 1f },
            Shader.TileMode.CLAMP);
        fillPaint.setShader(metallic);
        ringStrokePaint.setShader(metallic);

        float textSizePx = Math.min(24f * density, Math.max(12f * density, w * 0.025f));
        titlePaint.setLetterSpacing(0.22f);
        titlePaint.setTextSize(textSizePx);
        while (textSizePx > 11f * density && titlePaint.measureText(tagline) > w * 0.84f)
        {
            textSizePx -= 1f * density;
            titlePaint.setTextSize(textSizePx);
        }
    }

    private static void buildRimWorldStarPath(Path out, float cx, float cy, float outerR, float innerR)
    {
        out.reset();
        for (int i = 0; i < 10; i++)
        {
            double angle = Math.toRadians(-90.0 + i * 36.0);
            float r = (i % 2 == 0) ? outerR : innerR;
            float x = cx + (float) (Math.cos(angle) * r);
            float y = cy + (float) (Math.sin(angle) * r);
            if (i == 0) out.moveTo(x, y);
            else out.lineTo(x, y);
        }
        out.close();
    }

    @Override
    protected void onDraw(Canvas canvas)
    {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (STYLE_GEMINI_STARLIGHT.equals(style))
        {
            drawGeminiStarlight(canvas, w, h);
            return;
        }
        if (STYLE_GEMINI_DESK.equals(style))
        {
            drawGeminiDesk(canvas, w, h);
            return;
        }
        if (STYLE_SCHALE_SHITTIM.equals(style))
        {
            drawSchaleShittim(canvas, w, h);
            return;
        }
        if (STYLE_ORBITAL_DROP.equals(style))
        {
            drawOrbitalDrop(canvas, w, h);
            return;
        }

        ensureGeometry(w, h);

        float t = timeSec;
        // Beat 5 exit fade (2.85s .. 3.35s)
        float exitP = ramp(t, 2.85f, 0.50f);
        float masterAlpha = 1f - easeInOutCubic(exitP);
        if (masterAlpha <= 0.004f) return;

        // Subtle continuous camera push-in (SlowPushIn: 1.00 -> 1.028 across entire sequence)
        float camScale = 1f + 0.028f * clamp01(t / 3.35f) + 0.02f * easeOutCubic(exitP);

        // Background matte Arknights architectural slate
        bgPaint.setAlpha((int) (255 * masterAlpha));
        canvas.drawRect(0, 0, w, h, bgPaint);

        canvas.save();
        canvas.scale(camScale, camScale, builtCx, builtCy);

        // 1. Subtle tactical architectural grid + corner crosshairs
        float gridAlpha = easeOutCubic(ramp(t, 0.0f, 0.40f)) * masterAlpha;
        drawArchitecturalGrid(canvas, w, h, gridAlpha);

        // 2. Central horizontal horizon split line (Arknights signature line)
        float horizonP = easeOutCubic(ramp(t, 0.04f, 0.42f));
        if (horizonP > 0f)
        {
            float halfW = w * 0.36f * horizonP;
            hairlinePaint.setAlpha((int) (42 * masterAlpha));
            canvas.drawLine(builtCx - halfW, builtCy, builtCx + halfW, builtCy, hairlinePaint);
        }

        // 3. Rotating dotted orbital track (OrbitRingTitleOpen)
        float orbitP = easeOutCubic(ramp(t, 0.18f, 0.45f));
        if (orbitP > 0f)
        {
            float orbitR = emblemRadius * (1.42f + 0.18f * (1f - orbitP));
            orbitPaint.setAlpha((int) (68 * orbitP * masterAlpha));
            canvas.save();
            canvas.rotate(t * 14f, builtCx, builtCy);
            canvas.drawCircle(builtCx, builtCy, orbitR, orbitPaint);
            // Single orbital drop-pod marker dot on ring
            accentPaint.setAlpha((int) (210 * orbitP * masterAlpha));
            canvas.drawCircle(builtCx + orbitR, builtCy, 3.0f * density, accentPaint);
            canvas.restore();
        }

        // 4. ReticleLockOn (video-shotcraft: 2.1x -> 0.94x swift overshoot -> 1.0x + 4-frame bite)
        float retEnter = ramp(t, 0.06f, 0.36f);
        if (retEnter > 0f)
        {
            float shrink;
            if (t < 0.38f)
            {
                shrink = mix(2.15f, 0.94f, easeOutQuart(ramp(t, 0.06f, 0.32f)));
            }
            else
            {
                shrink = mix(0.94f, 1.00f, easeOutCubic(ramp(t, 0.38f, 0.12f)));
            }
            // Crisp bite pulse right at lock-on (0.46s .. 0.58s)
            float bite = 0f;
            if (t >= 0.44f && t <= 0.56f)
            {
                float bp = (t - 0.44f) / 0.12f;
                bite = (float) Math.sin(bp * Math.PI);
            }
            float boxHalf = emblemRadius * 1.56f * shrink - 4.5f * density * bite;
            float arm = 16f * density;
            float retAlpha = Math.min(1f, retEnter * 2.2f) * (0.48f + 0.35f * bite) * masterAlpha;
            reticlePaint.setAlpha((int) (255 * retAlpha));
            drawReticleCorners(canvas, builtCx, builtCy, boxHalf, arm);
        }

        // 5. RimWorld Metallic Ring + 5-Pointed Sheriff Star (StrokeSegmentBuild -> Metallic Fill -> Single Sheen)
        float ringDraw = easeOutCubic(ramp(t, 0.28f, 0.58f));
        if (ringDraw > 0f)
        {
            ringStrokePaint.setAlpha((int) (255 * Math.min(1f, ringDraw * 1.6f) * masterAlpha));
            ringSeg1.reset();
            ringSeg2.reset();
            pmRing1.getSegment(0f, pmRing1.getLength() * ringDraw, ringSeg1, true);
            pmRing2.getSegment(0f, pmRing2.getLength() * ringDraw, ringSeg2, true);
            canvas.drawPath(ringSeg1, ringStrokePaint);
            canvas.drawPath(ringSeg2, ringStrokePaint);
        }

        float starDraw = easeOutCubic(ramp(t, 0.45f, 0.55f));
        float starFill = easeOutCubic(ramp(t, 0.80f, 0.34f));
        if (starDraw > 0f)
        {
            if (starFill < 0.99f)
            {
                starStrokePaint.setAlpha((int) (235 * (1f - starFill * 0.5f) * masterAlpha));
                starSegment.reset();
                pmStar.getSegment(0f, pmStar.getLength() * starDraw, starSegment, true);
                canvas.drawPath(starSegment, starStrokePaint);
            }
            if (starFill > 0f)
            {
                fillPaint.setAlpha((int) (255 * starFill * masterAlpha));
                canvas.drawPath(starPath, fillPaint);
                // 5 signature round tip orbs matching the authentic RimWorld sheriff star
                float tipR = emblemRadius * 0.67f;
                float orbR = emblemRadius * 0.088f * easeOutCubic(ramp(t, 0.78f, 0.30f));
                if (orbR > 0.5f)
                {
                    for (int i = 0; i < 5; i++)
                    {
                        double ang = Math.toRadians(-90.0 + i * 72.0);
                        float ox = builtCx + (float) (Math.cos(ang) * tipR);
                        float oy = builtCy + (float) (Math.sin(ang) * tipR);
                        canvas.drawCircle(ox, oy, orbR, fillPaint);
                    }
                }
            }
        }

        // Single restrained diagonal metallic sheen sweep (0.98s .. 1.38s)
        float sheenP = ramp(t, 0.98f, 0.42f);
        if (sheenP > 0f && sheenP < 1f)
        {
            float sweepX = mix(builtCx - emblemRadius * 2.2f, builtCx + emblemRadius * 2.2f, easeInOutCubic(sheenP));
            float bandW = emblemRadius * 0.55f;
            LinearGradient sheenGrad = new LinearGradient(
                sweepX - bandW, builtCy - bandW,
                sweepX + bandW, builtCy + bandW,
                new int[] { 0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF },
                new float[] { 0f, 0.5f, 1f },
                Shader.TileMode.CLAMP);
            sheenPaint.setShader(sheenGrad);
            sheenPaint.setAlpha((int) (255 * masterAlpha));
            canvas.save();
            canvas.clipPath(sheenClipPath);
            canvas.drawRect(builtCx - emblemRadius * 1.4f, builtCy - emblemRadius * 1.4f,
                builtCx + emblemRadius * 1.4f, builtCy + emblemRadius * 1.4f, sheenPaint);
            canvas.restore();
        }

        // 6. Arknights Wide-Tracking Tagline Materialize ("请为坠落边缘世界的人类命名")
        float textP = easeOutCubic(ramp(t, 1.05f, 0.58f));
        if (textP > 0f)
        {
            float textY = builtCy + emblemRadius * 2.02f + (1f - textP) * 11f * density;
            // Subtle rule bar above title
            float barHalf = 22f * density * textP;
            accentPaint.setAlpha((int) (220 * textP * masterAlpha));
            canvas.drawRect(builtCx - barHalf, textY - 28f * density, builtCx + barHalf, textY - 26f * density, accentPaint);

            // Wide tracking settle (0.34 -> 0.16) reminiscent of Arknights loading/title screens
            titlePaint.setLetterSpacing(mix(0.32f, 0.15f, textP));
            titlePaint.setAlpha((int) (248 * textP * masterAlpha));
            canvas.drawText(tagline, builtCx, textY, titlePaint);

            // Clean micro-caption underneath
            float subP = easeOutCubic(ramp(t, 1.30f, 0.42f));
            if (subP > 0f)
            {
                monoPaint.setTextAlign(Paint.Align.CENTER);
                monoPaint.setLetterSpacing(0.24f);
                monoPaint.setAlpha((int) (135 * subP * masterAlpha));
                canvas.drawText("RimWorld · Port17", builtCx, textY + 26f * density, monoPaint);
            }
        }

        canvas.restore();

        // 7. Arknights Corner Telemetry & Skip Hint (unscaled screen-space HUD)
        float hudP = easeOutCubic(ramp(t, 0.48f, 0.40f));
        if (hudP > 0f)
        {
            float padX = Math.max(18f * density, Math.min(28f * density, w * 0.045f));
            float topPadY = Math.max(24f * density, getPaddingTop() + 14f * density);
            float botPadY = Math.max(22f * density, getPaddingBottom() + 14f * density);
            monoPaint.setLetterSpacing(0.12f);
            monoPaint.setAlpha((int) (115 * hudP * masterAlpha));

            monoPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText("RimeGua 启动器", padX, topPadY + 12f * density, monoPaint);
            canvas.drawText("BUILD " + versionLabel.toUpperCase(java.util.Locale.US), padX, h - botPadY, monoPaint);

            monoPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("ARM64 · Vulkan", w - padX, topPadY + 12f * density, monoPaint);
            monoPaint.setAlpha((int) (135 * hudP * masterAlpha));
            canvas.drawText("轻点任意处跳过", w - padX, h - botPadY, monoPaint);
        }
    }

    private void drawArchitecturalGrid(Canvas canvas, int w, int h, float alpha)
    {
        if (alpha <= 0.01f) return;
        float step = 56f * density;
        gridPaint.setAlpha((int) (15 * alpha));
        for (float x = (w * 0.5f) % step; x < w; x += step)
        {
            canvas.drawLine(x, 0, x, h, gridPaint);
        }
        for (float y = builtCy % step; y < h; y += step)
        {
            canvas.drawLine(0, y, w, y, gridPaint);
        }
    }

    private void drawReticleCorners(Canvas canvas, float cx, float cy, float half, float arm)
    {
        float l = cx - half, r = cx + half, t = cy - half, b = cy + half;
        // Top-Left
        canvas.drawLine(l, t, l + arm, t, reticlePaint);
        canvas.drawLine(l, t, l, t + arm, reticlePaint);
        // Top-Right
        canvas.drawLine(r, t, r - arm, t, reticlePaint);
        canvas.drawLine(r, t, r, t + arm, reticlePaint);
        // Bottom-Left
        canvas.drawLine(l, b, l + arm, b, reticlePaint);
        canvas.drawLine(l, b, l, b - arm, reticlePaint);
        // Bottom-Right
        canvas.drawLine(r, b, r - arm, b, reticlePaint);
        canvas.drawLine(r, b, r, b - arm, reticlePaint);
    }

    private void ensureExtraShaders(int w, int h)
    {
        if (w == extraBuiltW && h == extraBuiltH) return;
        extraBuiltW = w;
        extraBuiltH = h;
        float unitGlowR = 36f * density;
        schaleBgShader = new LinearGradient(0f, 0f, w * 0.4f, h,
            new int[] { 0xFF0A1428, 0xFF0E1B36, 0xFF0B1122 },
            new float[] { 0f, 0.52f, 1f }, Shader.TileMode.CLAMP);
        schaleCyanGlow = new RadialGradient(0f, 0f, unitGlowR,
            new int[] { 0x7A38BDF8, 0x26128AFA, 0x00128AFA }, new float[] { 0f, 0.52f, 1f }, Shader.TileMode.CLAMP);
        schaleRoseGlow = new RadialGradient(0f, 0f, unitGlowR,
            new int[] { 0x7AF04E6B, 0x24C03558, 0x00C03558 }, new float[] { 0f, 0.52f, 1f }, Shader.TileMode.CLAMP);
        schaleHaloSweep = new SweepGradient(0f, 0f,
            new int[] { 0xFF72DAFF, 0xFFFFFFFF, 0xFFFFD666, 0xFFF04E6B, 0xFF72DAFF }, null);
        float scanBand = 46f * density;
        schaleScanShader = new LinearGradient(0f, -scanBand, 0f, scanBand,
            new int[] { 0x0072DAFF, 0x4472DAFF, 0x0072DAFF }, new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP);
        schaleBarShader = new LinearGradient(0f, 0f, Math.max(120f * density, w * 0.45f), 0f,
            new int[] { 0xFF128AFA, 0xFF72DAFF, 0xFFF04E6B }, new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP);

        orbitalBgShader = new LinearGradient(0f, 0f, 0f, h,
            new int[] { 0xFF06090F, 0xFF0B121B, 0xFF0F1922 },
            new float[] { 0f, 0.62f, 1f }, Shader.TileMode.CLAMP);
        float limbR = Math.max(w, h) * 1.05f;
        orbitalLimbShader = new RadialGradient(0f, 0f, limbR,
            new int[] { 0xFF182530, 0xFF0E151D }, new float[] { 0.55f, 1f }, Shader.TileMode.CLAMP);
        orbitalRimShader = new LinearGradient(-w * 0.6f, 0f, w * 0.6f, 0f,
            new int[] { 0x00000000, 0xAA4FD1C5, 0x88EAB308, 0x00000000 },
            new float[] { 0f, 0.36f, 0.66f, 1f }, Shader.TileMode.CLAMP);
        orbitalAmberGlow = new RadialGradient(0f, 0f, unitGlowR,
            new int[] { 0xCCFFB84D, 0x44FF6B35, 0x00FF6B35 }, new float[] { 0f, 0.48f, 1f }, Shader.TileMode.CLAMP);
        orbitalTealGlow = new RadialGradient(0f, 0f, unitGlowR,
            new int[] { 0xAA5EEAD4, 0x262DD4BF, 0x002DD4BF }, new float[] { 0f, 0.55f, 1f }, Shader.TileMode.CLAMP);
    }

    private void drawSchaleShittim(Canvas canvas, int w, int h)
    {
        ensureExtraShaders(w, h);
        float t = timeSec;
        boolean isPort = h > w;

        float exitP = ramp(t, 2.70f, 0.50f);
        float masterAlpha = 1f - easeInOutCubic(exitP);
        if (masterAlpha <= 0.004f) return;

        float camScale = 1f + 0.024f * clamp01(t / 3.20f) + 0.025f * easeOutCubic(exitP);
        bgPaint.setShader(schaleBgShader);
        bgPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawRect(0f, 0f, w, h, bgPaint);
        bgPaint.setShader(null);

        // Ambient corner dual halos (Arona cyan / Plana rose)
        float openP = easeOutCubic(ramp(t, 0f, 0.55f));
        drawGlow(canvas, w * 0.22f, h * 0.30f, Math.max(w, h) * 0.36f, schaleCyanGlow, (int) (130f * openP * masterAlpha));
        drawGlow(canvas, w * 0.78f, h * 0.68f, Math.max(w, h) * 0.36f, schaleRoseGlow, (int) (120f * openP * masterAlpha));

        canvas.save();
        canvas.scale(camScale, camScale, w * 0.5f, h * 0.45f);

        // Blueprint drafting crosshairs
        float step = 46f * density;
        float arm = 3.2f * density;
        gridPaint.setColor(0xFF72DAFF);
        gridPaint.setAlpha((int) (24f * openP * masterAlpha));
        for (float gx = step * 0.5f; gx < w; gx += step)
        {
            for (float gy = step * 0.5f; gy < h; gy += step)
            {
                canvas.drawLine(gx - arm, gy, gx + arm, gy, gridPaint);
                canvas.drawLine(gx, gy - arm, gx, gy + arm, gridPaint);
            }
        }

        // Retracting diagonal cyan/crimson corner shutters
        float shutterOut = easeOutQuart(ramp(t, 0.04f, 0.52f));
        float shShift = shutterOut * w * 0.26f;
        fillPaint.setShader(null);
        fillPaint.setColor(0xFF128AFA);
        fillPaint.setAlpha((int) (46f * (1f - shutterOut * 0.55f) * masterAlpha));
        extraPath.reset();
        extraPath.moveTo(-shShift, 0f);
        extraPath.lineTo(w * 0.24f - shShift, 0f);
        extraPath.lineTo(-shShift, h * 0.34f);
        extraPath.close();
        canvas.drawPath(extraPath, fillPaint);

        fillPaint.setColor(0xFFF04E6B);
        fillPaint.setAlpha((int) (42f * (1f - shutterOut * 0.55f) * masterAlpha));
        extraPath.reset();
        extraPath.moveTo(w + shShift, h);
        extraPath.lineTo(w * 0.74f + shShift, h);
        extraPath.lineTo(w + shShift, h * 0.64f);
        extraPath.close();
        canvas.drawPath(extraPath, fillPaint);

        // Floating Shittim glyphs (O + X Δ)
        float glyphP = easeOutCubic(ramp(t, 0.35f, 0.55f));
        if (glyphP > 0f)
        {
            reticlePaint.setStrokeCap(Paint.Cap.ROUND);
            reticlePaint.setStrokeWidth(Math.max(1.2f, 1.4f * density));
            for (int i = 0; i < schaleGlyphX.length; i++)
            {
                float driftY = (float) Math.sin(t * 2.2f + i * 1.1f) * 5f * density;
                float gx = schaleGlyphX[i] * w;
                float gy = schaleGlyphY[i] * h + driftY;
                float sz = schaleGlyphSz[i] * density;
                int kind = schaleGlyphKind[i];
                reticlePaint.setColor(kind == 0 ? 0xFFF04E6B : (kind == 3 ? 0xFFFFD666 : 0xFF72DAFF));
                reticlePaint.setAlpha((int) (96f * glyphP * masterAlpha));
                if (kind == 0)
                {
                    canvas.drawCircle(gx, gy, sz * 0.65f, reticlePaint);
                }
                else if (kind == 1)
                {
                    canvas.drawLine(gx - sz * 0.6f, gy, gx + sz * 0.6f, gy, reticlePaint);
                    canvas.drawLine(gx, gy - sz * 0.6f, gx, gy + sz * 0.6f, reticlePaint);
                }
                else if (kind == 2)
                {
                    float d = sz * 0.48f;
                    canvas.drawLine(gx - d, gy - d, gx + d, gy + d, reticlePaint);
                    canvas.drawLine(gx + d, gy - d, gx - d, gy + d, reticlePaint);
                }
                else
                {
                    extraPath.reset();
                    extraPath.moveTo(gx, gy - sz * 0.68f);
                    extraPath.lineTo(gx + sz * 0.62f, gy + sz * 0.52f);
                    extraPath.lineTo(gx - sz * 0.62f, gy + sz * 0.52f);
                    extraPath.close();
                    canvas.drawPath(extraPath, reticlePaint);
                }
            }
            reticlePaint.setStrokeCap(Paint.Cap.SQUARE);
            reticlePaint.setStrokeWidth(2.0f * density);
        }

        float cx = w * 0.5f;
        float cy = isPort ? h * 0.41f : h * 0.43f;
        float haloR = Math.min(isPort ? w * 0.25f : h * 0.23f, 108f * density);

        // Dual-layer rotating Halo ring
        float haloIn = overshoot(ramp(t, 0.14f, 0.62f), 1.35f);
        if (haloIn > 0f)
        {
            float r = haloR * haloIn;
            ringStrokePaint.setShader(schaleHaloSweep);
            ringStrokePaint.setStrokeWidth(Math.max(2.2f, 3.0f * density));
            ringStrokePaint.setAlpha((int) (235f * clamp01(haloIn) * masterAlpha));
            canvas.save();
            canvas.translate(cx, cy);
            canvas.rotate(t * 28f);
            canvas.scale(1f, 0.90f);
            canvas.drawCircle(0f, 0f, r, ringStrokePaint);
            canvas.restore();
            ringStrokePaint.setShader(null);

            orbitPaint.setColor(0xFF72DAFF);
            orbitPaint.setAlpha((int) (130f * clamp01(haloIn) * masterAlpha));
            canvas.save();
            canvas.translate(cx, cy);
            canvas.rotate(-t * 18f);
            canvas.drawCircle(0f, 0f, r * 1.24f, orbitPaint);
            canvas.restore();
        }

        // Arona (left) & Plana (right) etched crests gliding inward
        float crestP = easeOutCubic(ramp(t, 0.34f, 0.72f));
        if (crestP > 0f)
        {
            float crestSize = haloR * (isPort ? 1.12f : 1.22f);
            float spreadX = haloR * (isPort ? 0.66f : 0.92f) + (1f - crestP) * 34f * density;
            float bob = (float) Math.sin(t * 2.8f) * 3.5f * density;
            int ba = (int) (225f * crestP * masterAlpha);

            if (aronaBitmap != null && !aronaBitmap.isRecycled())
            {
                drawGlow(canvas, cx - spreadX, cy + bob, crestSize * 0.66f, schaleCyanGlow, (int) (110f * crestP * masterAlpha));
                bmpPaint.setAlpha(ba);
                srcRect.set(0, 0, aronaBitmap.getWidth(), aronaBitmap.getHeight());
                float half = crestSize * 0.5f;
                dstRect.set(cx - spreadX - half, cy + bob - half, cx - spreadX + half, cy + bob + half);
                canvas.drawBitmap(aronaBitmap, srcRect, dstRect, bmpPaint);
            }
            if (planaBitmap != null && !planaBitmap.isRecycled())
            {
                drawGlow(canvas, cx + spreadX, cy - bob, crestSize * 0.66f, schaleRoseGlow, (int) (110f * crestP * masterAlpha));
                bmpPaint.setAlpha(ba);
                srcRect.set(0, 0, planaBitmap.getWidth(), planaBitmap.getHeight());
                float half = crestSize * 0.5f;
                dstRect.set(cx + spreadX - half, cy - bob - half, cx + spreadX + half, cy - bob + half);
                canvas.drawBitmap(planaBitmap, srcRect, dstRect, bmpPaint);
            }
        }

        // Central Shittim tablet bezel & single cyan scanline sweep
        float frameP = easeOutCubic(ramp(t, 0.28f, 0.48f));
        float fw = Math.min(w * 0.78f, haloR * 3.4f);
        float fh = haloR * 2.0f;
        if (frameP > 0f)
        {
            reticlePaint.setColor(0xFF72DAFF);
            reticlePaint.setAlpha((int) (118f * frameP * masterAlpha));
            drawReticleCorners(canvas, cx, cy, Math.max(haloR * 1.1f, fw * 0.48f) * mix(1.18f, 1.0f, frameP), 14f * density);
        }
        float scanP = ramp(t, 0.65f, 0.95f);
        if (scanP > 0f && scanP < 1f)
        {
            float sy = mix(cy - fh * 0.65f, cy + fh * 0.65f, easeInOutCubic(scanP));
            fillPaint.setShader(schaleScanShader);
            fillPaint.setAlpha((int) (200f * masterAlpha));
            canvas.save();
            canvas.translate(0f, sy);
            canvas.drawRect(cx - fw * 0.52f, -46f * density, cx + fw * 0.52f, 46f * density, fillPaint);
            canvas.restore();
            fillPaint.setShader(null);
        }

        // Title + Tagline + Dual-accent progress hairline
        float textP = easeOutCubic(ramp(t, 0.95f, 0.58f));
        if (textP > 0f)
        {
            float textY = cy + haloR * 1.48f + (1f - textP) * 10f * density;
            float ruleW = 48f * density * textP;
            fillPaint.setShader(null);
            fillPaint.setColor(0xFF72DAFF);
            fillPaint.setAlpha((int) (230f * textP * masterAlpha));
            canvas.drawRect(cx - ruleW, textY - 30f * density, cx, textY - 28f * density, fillPaint);
            fillPaint.setColor(0xFFF04E6B);
            canvas.drawRect(cx, textY - 30f * density, cx + ruleW, textY - 28f * density, fillPaint);

            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setColor(0xFFF2F8FF);
            titlePaint.setTextSize(Math.min(22f * density, Math.max(15f * density, w * 0.028f)));
            titlePaint.setLetterSpacing(mix(0.32f, 0.16f, textP));
            titlePaint.setAlpha((int) (255f * textP * masterAlpha));
            canvas.drawText("SCHALE · 什亭之匣", cx, textY, titlePaint);

            float tagP = easeOutCubic(ramp(t, 1.18f, 0.48f));
            if (tagP > 0f)
            {
                titlePaint.setColor(0xFFAAD8FF);
                titlePaint.setLetterSpacing(0.06f);
                float tagSz = Math.min(13.5f * density, Math.max(11f * density, w * 0.019f));
                titlePaint.setTextSize(tagSz);
                while (tagSz > 10f * density && titlePaint.measureText(tagline) > w * 0.84f)
                {
                    tagSz -= 0.8f * density;
                    titlePaint.setTextSize(tagSz);
                }
                titlePaint.setAlpha((int) (235f * tagP * masterAlpha));
                canvas.drawText(tagline, cx, textY + 24f * density, titlePaint);
            }

            float barW = Math.min(isPort ? w * 0.68f : w * 0.40f, 340f * density);
            float barX = cx - barW * 0.5f;
            float barY = textY + 46f * density;
            fillPaint.setColor(0xFF28426B);
            fillPaint.setAlpha((int) (140f * masterAlpha));
            canvas.drawRect(barX, barY, barX + barW, barY + 2.4f * density, fillPaint);
            fillPaint.setShader(schaleBarShader);
            fillPaint.setAlpha((int) (250f * masterAlpha));
            canvas.drawRect(barX, barY, barX + barW * clamp01(t / 2.75f), barY + 2.4f * density, fillPaint);
            fillPaint.setShader(null);
        }

        canvas.restore();

        // Corner telemetry & skip hint
        float padL = Math.max(18f * density, getPaddingLeft() + 14f * density);
        float padR = Math.max(18f * density, getPaddingRight() + 14f * density);
        float topY = Math.max(24f * density, getPaddingTop() + 14f * density);
        float botY = Math.max(22f * density, getPaddingBottom() + 14f * density);
        monoPaint.setLetterSpacing(0.10f);
        monoPaint.setColor(0xFF8FB8E6);
        monoPaint.setAlpha((int) (185f * openP * masterAlpha));
        monoPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("SHITTIM CHEST · OS", padL, topY + 10f * density, monoPaint);
        canvas.drawText("RIMWORLD " + versionLabel.toUpperCase(java.util.Locale.US), padL, h - botY, monoPaint);

        monoPaint.setTextAlign(Paint.Align.RIGHT);
        if (t >= 0.45f) { monoPaint.setColor(0xFF72DAFF); canvas.drawText("CORE · CLR   OK", w - padR, topY + 10f * density, monoPaint); }
        if (t >= 0.75f) { monoPaint.setColor(0xFF7EE0B5); canvas.drawText("VULKAN       OK", w - padR, topY + 26f * density, monoPaint); }
        if (t >= 1.08f) { monoPaint.setColor(0xFFFFD666); canvas.drawText("SYNC   100%", w - padR, topY + 42f * density, monoPaint); }
        monoPaint.setColor(0xFF9AC0E8);
        monoPaint.setAlpha((int) (175f * masterAlpha));
        canvas.drawText("轻点任意处跳过", w - padR, h - botY, monoPaint);
    }

    private void drawOrbitalDrop(Canvas canvas, int w, int h)
    {
        ensureExtraShaders(w, h);
        float t = timeSec;
        boolean isPort = h > w;

        float exitP = ramp(t, 2.35f, 0.45f);
        float masterAlpha = 1f - easeInOutCubic(exitP);
        if (masterAlpha <= 0.004f) return;

        bgPaint.setShader(orbitalBgShader);
        bgPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawRect(0f, 0f, w, h, bgPaint);
        bgPaint.setShader(null);

        // Starfield
        float starsIn = easeOutCubic(ramp(t, 0f, 0.45f));
        fillPaint.setShader(null);
        for (int i = 0; i < bgStarX.length; i++)
        {
            float a = (0.20f + 0.55f * (0.5f + 0.5f * (float) Math.sin(t * 2.8f + bgStarPh[i]))) * starsIn * masterAlpha;
            fillPaint.setColor(i % 5 == 0 ? 0xFF99F6E4 : 0xFFE2E8F0);
            fillPaint.setAlpha((int) (255f * a));
            canvas.drawCircle(bgStarX[i] * w, bgStarY[i] * h * 0.72f, bgStarR[i], fillPaint);
        }

        // Curved planet limb with atmospheric rim
        float limbR = Math.max(w, h) * 1.05f;
        float lx = w * 0.5f;
        float ly = h * 0.80f + limbR;
        canvas.save();
        canvas.translate(lx, ly);
        fillPaint.setShader(orbitalLimbShader);
        fillPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawCircle(0f, 0f, limbR, fillPaint);
        fillPaint.setShader(null);
        ringStrokePaint.setShader(orbitalRimShader);
        ringStrokePaint.setStrokeWidth(Math.max(2f, 2.6f * density));
        ringStrokePaint.setAlpha((int) (210f * masterAlpha));
        canvas.drawCircle(0f, 0f, limbR, ringStrokePaint);
        ringStrokePaint.setShader(null);
        canvas.restore();

        // Landing beacon coordinates
        float landX = w * 0.5f;
        float landY = isPort ? h * 0.56f : h * 0.55f;
        float startX = w * 0.90f;
        float startY = h * 0.04f;
        float ctrlX = w * 0.66f;
        float ctrlY = h * 0.14f;

        // Subtle predicted trajectory dashed curve
        float arcP = easeOutCubic(ramp(t, 0.06f, 0.45f));
        if (arcP > 0f)
        {
            extraPath.reset();
            extraPath.moveTo(startX, startY);
            extraPath.quadTo(ctrlX, ctrlY, landX, landY);
            orbitPaint.setColor(0xFF5EEAD4);
            orbitPaint.setAlpha((int) (68f * arcP * masterAlpha));
            canvas.drawPath(extraPath, orbitPaint);
        }

        // Burning atmospheric drop-pod entry (0.24s .. 1.02s)
        float dropP = ramp(t, 0.24f, 0.78f);
        if (dropP > 0f && dropP <= 1f)
        {
            float e = dropP * dropP;
            float u = 1f - e;
            float px = u * u * startX + 2f * u * e * ctrlX + e * e * landX;
            float py = u * u * startY + 2f * u * e * ctrlY + e * e * landY;
            float tailE = Math.max(0f, e - 0.28f);
            float tu = 1f - tailE;
            float tx = tu * tu * startX + 2f * tu * tailE * ctrlX + tailE * tailE * landX;
            float ty = tu * tu * startY + 2f * tu * tailE * ctrlY + tailE * tailE * landY;

            hairlinePaint.setColor(0xFFFFB84D);
            hairlinePaint.setStrokeWidth(Math.max(2.6f, 3.6f * density));
            hairlinePaint.setAlpha((int) (210f * masterAlpha));
            canvas.drawLine(tx, ty, px, py, hairlinePaint);
            hairlinePaint.setColor(0xFFFFFFFF);
            hairlinePaint.setStrokeWidth(Math.max(1.2f, 1.8f * density));
            canvas.drawLine(mix(tx, px, 0.45f), mix(ty, py, 0.45f), px, py, hairlinePaint);
            hairlinePaint.setStrokeWidth(Math.max(1f, 1.0f * density));

            drawGlow(canvas, px, py, 30f * density, orbitalAmberGlow, (int) (220f * masterAlpha));
            fillPaint.setShader(null);
            fillPaint.setColor(0xFFFFF8E1);
            fillPaint.setAlpha((int) (255f * masterAlpha));
            canvas.drawCircle(px, py, 3.8f * density, fillPaint);
        }

        // Impact shockwave rings + beacon flash (1.00s ..)
        float hitP = ramp(t, 1.00f, 0.65f);
        if (hitP > 0f)
        {
            float wave1 = easeOutCubic(hitP);
            float r1 = mix(8f * density, (isPort ? w * 0.34f : h * 0.34f), wave1);
            ringStrokePaint.setColor(0xFFFFB84D);
            ringStrokePaint.setStrokeWidth(Math.max(1.4f, 2.8f * density * (1f - wave1 * 0.6f)));
            ringStrokePaint.setAlpha((int) (210f * (1f - wave1) * masterAlpha));
            canvas.drawCircle(landX, landY, r1, ringStrokePaint);

            float hitP2 = ramp(t, 1.12f, 0.72f);
            if (hitP2 > 0f)
            {
                float wave2 = easeOutCubic(hitP2);
                float r2 = mix(6f * density, (isPort ? w * 0.44f : h * 0.44f), wave2);
                ringStrokePaint.setColor(0xFF5EEAD4);
                ringStrokePaint.setStrokeWidth(Math.max(1f, 1.8f * density * (1f - wave2 * 0.5f)));
                ringStrokePaint.setAlpha((int) (165f * (1f - wave2) * masterAlpha));
                canvas.drawCircle(landX, landY, r2, ringStrokePaint);
            }

            if (hitP < 0.45f)
            {
                float flash = 1f - (hitP / 0.45f);
                drawGlow(canvas, landX, landY, 64f * density * (1f + (1f - flash) * 0.6f), orbitalAmberGlow, (int) (235f * flash * masterAlpha));
            }
        }

        // Colony beacon reticle & pulsing diamond
        float lockP = easeOutCubic(ramp(t, 0.96f, 0.42f));
        if (lockP > 0f)
        {
            float pulse = 0.85f + 0.15f * (float) Math.sin(t * 6.5f);
            drawGlow(canvas, landX, landY, 38f * density * pulse, orbitalTealGlow, (int) (125f * lockP * masterAlpha));
            reticlePaint.setColor(0xFF5EEAD4);
            reticlePaint.setAlpha((int) (175f * lockP * masterAlpha));
            drawReticleCorners(canvas, landX, landY, 34f * density * mix(1.85f, 1.0f, lockP), 10f * density);

            float d = 7.5f * density * lockP;
            fillPaint.setShader(null);
            fillPaint.setColor(0xFFFFD166);
            fillPaint.setAlpha((int) (240f * lockP * masterAlpha));
            extraPath.reset();
            extraPath.moveTo(landX, landY - d);
            extraPath.lineTo(landX + d, landY);
            extraPath.lineTo(landX, landY + d);
            extraPath.lineTo(landX - d, landY);
            extraPath.close();
            canvas.drawPath(extraPath, fillPaint);
        }

        // Title & Tagline above horizon
        float textP = easeOutCubic(ramp(t, 1.12f, 0.55f));
        if (textP > 0f)
        {
            float titleY = isPort ? h * 0.34f : h * 0.33f;
            float ruleHalf = 36f * density * textP;
            accentPaint.setColor(0xFFFFB84D);
            accentPaint.setAlpha((int) (230f * textP * masterAlpha));
            canvas.drawRect(landX - ruleHalf, titleY - 30f * density, landX + ruleHalf, titleY - 28f * density, accentPaint);
            accentPaint.setColor(0xFF93C2AC);

            titlePaint.setTextAlign(Paint.Align.CENTER);
            titlePaint.setColor(0xFFF8FAFC);
            titlePaint.setTextSize(Math.min(23f * density, Math.max(15f * density, w * 0.030f)));
            titlePaint.setLetterSpacing(mix(0.32f, 0.16f, textP));
            titlePaint.setAlpha((int) (255f * textP * masterAlpha));
            canvas.drawText("ORBITAL DROP · 坠落信标", landX, titleY, titlePaint);

            titlePaint.setColor(0xFF99F6E4);
            titlePaint.setLetterSpacing(0.06f);
            float tagSz = Math.min(13.5f * density, Math.max(11f * density, w * 0.019f));
            titlePaint.setTextSize(tagSz);
            while (tagSz > 10f * density && titlePaint.measureText(tagline) > w * 0.84f)
            {
                tagSz -= 0.8f * density;
                titlePaint.setTextSize(tagSz);
            }
            titlePaint.setAlpha((int) (235f * textP * masterAlpha));
            canvas.drawText(tagline, landX, titleY + 25f * density, titlePaint);
        }

        // Bottom landing progress bar & HUD corners
        float padL = Math.max(18f * density, getPaddingLeft() + 14f * density);
        float padR = Math.max(18f * density, getPaddingRight() + 14f * density);
        float topY = Math.max(24f * density, getPaddingTop() + 14f * density);
        float botY = Math.max(22f * density, getPaddingBottom() + 14f * density);
        float barW = Math.min(isPort ? w * 0.66f : w * 0.36f, 300f * density);
        float barX = landX - barW * 0.5f;
        float barY = landY + 54f * density;
        fillPaint.setShader(null);
        fillPaint.setColor(0xFF1F3640);
        fillPaint.setAlpha((int) (180f * masterAlpha));
        canvas.drawRect(barX, barY, barX + barW, barY + 2.2f * density, fillPaint);
        fillPaint.setColor(t >= 1.0f ? 0xFF5EEAD4 : 0xFFFFB84D);
        fillPaint.setAlpha((int) (245f * masterAlpha));
        canvas.drawRect(barX, barY, barX + barW * clamp01(t / 2.38f), barY + 2.2f * density, fillPaint);

        monoPaint.setLetterSpacing(0.10f);
        monoPaint.setColor(0xFF7DD3C7);
        monoPaint.setAlpha((int) (180f * starsIn * masterAlpha));
        monoPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("DROP ZONE · 01", padL, topY + 10f * density, monoPaint);
        canvas.drawText("BUILD " + versionLabel.toUpperCase(java.util.Locale.US), padL, h - botY, monoPaint);

        monoPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("ARM64 · Vulkan", w - padR, topY + 10f * density, monoPaint);
        monoPaint.setColor(0xFFE2E8F0);
        monoPaint.setAlpha((int) (170f * masterAlpha));
        canvas.drawText("轻点任意处跳过", w - padR, h - botY, monoPaint);
    }

    private void ensureGeminiShaders(int w, int h)
    {
        if (w == geminiBuiltW && h == geminiBuiltH) return;
        geminiBuiltW = w;
        geminiBuiltH = h;
        float unitGlowR = 36f * density;
        crimsonGlowShader = new RadialGradient(0f, 0f, unitGlowR,
            new int[] { 0x8CFF3366, 0x00FF3366 }, null, Shader.TileMode.CLAMP);
        amberGlowShader = new RadialGradient(0f, 0f, unitGlowR,
            new int[] { 0x8CFFD166, 0x00FFD166 }, null, Shader.TileMode.CLAMP);
        prismGlowShader = new RadialGradient(0f, 0f, unitGlowR * 1.8f,
            new int[] { 0x6EB07CFF, 0x00B07CFF }, null, Shader.TileMode.CLAMP);
        prismStarShader = new SweepGradient(0f, 0f,
            new int[] { 0xFF7B8CFF, 0xFFB07CFF, 0xFFFF8AD8, 0xFF7B8CFF }, null);
        deskVigShader = new LinearGradient(0f, 0f, 0f, h,
            new int[] { 0xB80E0C1F, 0x380E0C1F, 0xE00E0C1F }, new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP);
        deskLampShader = new RadialGradient(w * 0.28f, h * 0.26f, Math.max(w, h) * 0.52f,
            new int[] { 0xFFE9E6FF, 0x00000000 }, null, Shader.TileMode.CLAMP);
        float halfBand = 160f * density;
        deskWaveShader = new LinearGradient(-halfBand, 0f, halfBand, 0f,
            new int[] { 0x007B8CFF, 0x44B07CFF, 0x00FF8AD8 }, new float[] { 0f, 0.5f, 1f }, Shader.TileMode.CLAMP);
    }

    private void drawFourPointStar(Canvas canvas, float cx, float cy, float radiusPx, float rotDeg, Shader shader, int solidColor, int alpha255)
    {
        if (radiusPx <= 0.5f || alpha255 <= 1) return;
        fillPaint.setShader(shader);
        if (shader == null) fillPaint.setColor(solidColor);
        fillPaint.setAlpha(alpha255);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(rotDeg);
        canvas.scale(radiusPx, radiusPx);
        canvas.drawPath(fourStarUnitPath, fillPaint);
        canvas.restore();
        fillPaint.setShader(null);
    }

    private void drawGlow(Canvas canvas, float cx, float cy, float radiusPx, Shader shader, int alpha255)
    {
        if (radiusPx <= 1f || alpha255 <= 1 || shader == null) return;
        float baseR = 36f * density;
        float sc = radiusPx / Math.max(1f, baseR);
        glowPaint.setShader(shader);
        glowPaint.setAlpha(alpha255);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.scale(sc, sc);
        canvas.drawCircle(0f, 0f, baseR, glowPaint);
        canvas.restore();
        glowPaint.setShader(null);
    }

    private void drawGeminiStarlight(Canvas canvas, int w, int h)
    {
        ensureGeminiShaders(w, h);
        float t = timeSec;
        boolean isPort = h > w;

        // Global fade out 3.80s .. 4.20s
        float exitP = ramp(t, 3.80f, 0.40f);
        float masterAlpha = 1f - easeInOutCubic(exitP);
        if (masterAlpha <= 0.004f) return;

        float p0 = easeOutCubic(ramp(t, 0f, 0.60f));
        bgPaint.setColor(p0 > 0.5f ? 0xFF0E0C1F : 0xFF05040D);
        bgPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawRect(0f, 0f, w, h, bgPaint);

        // Ambient violet starlight glow
        drawGlow(canvas, w * 0.5f, h * 0.45f, Math.max(w, h) * 0.48f, prismGlowShader, (int) (72f * p0 * masterAlpha));

        // Twinkling 28 stars
        fillPaint.setShader(null);
        for (int i = 0; i < bgStarX.length; i++)
        {
            float a = (0.22f + 0.58f * (0.5f + 0.5f * (float) Math.sin(t * 4.0f + bgStarPh[i]))) * p0 * masterAlpha;
            fillPaint.setColor(0xFFF3EEFF);
            fillPaint.setAlpha((int) (255f * a));
            canvas.drawCircle(bgStarX[i] * w, bgStarY[i] * h, bgStarR[i], fillPaint);
        }

        // Mascot cutout sprite during P2-P3 (1.65s .. 4.20s)
        if (geminiBitmap != null && !geminiBitmap.isRecycled() && t > 1.65f)
        {
            float entryT = easeOutCubic(ramp(t, 1.65f, 0.85f));
            float bob = (float) Math.sin(t * 3.2f) * (isPort ? 5f : 4f) * density;
            float fadeCutout = t > 3.80f ? clamp01(1f - (t - 3.80f) / 0.40f) : 1f;
            float targetH = isPort ? h * 0.48f : h * 0.78f;
            float aspect = (float) geminiBitmap.getWidth() / Math.max(1f, (float) geminiBitmap.getHeight());
            float targetW = targetH * aspect;
            float cx = isPort ? w * 0.5f : mix(w * 0.82f, w * 0.76f, entryT);
            float cy = (isPort ? h * 0.34f : h * 0.53f) + bob;

            drawGlow(canvas, cx, cy, targetH * 0.42f, prismGlowShader, (int) (135f * entryT * fadeCutout * masterAlpha));
            bmpPaint.setAlpha((int) (235f * entryT * fadeCutout * masterAlpha));
            srcRect.set(0, 0, geminiBitmap.getWidth(), geminiBitmap.getHeight());
            dstRect.set(cx - targetW * 0.5f, cy - targetH * 0.5f, cx + targetW * 0.5f, cy + targetH * 0.5f);
            canvas.drawBitmap(geminiBitmap, srcRect, dstRect, bmpPaint);
        }

        float centerX = isPort ? w * 0.5f : (t > 1.70f ? mix(w * 0.5f, w * 0.34f, easeOutCubic(ramp(t, 1.70f, 0.70f))) : w * 0.5f);
        float centerY = isPort ? h * 0.65f : h * 0.44f;

        // P1: Heterochromia eyes (#FF3366 left / #FFD166 right +0.12s)
        if (t >= 0.60f && t < 2.15f)
        {
            float e1 = overshoot(ramp(t, 0.60f, 0.38f), 1.6f);
            float e2 = overshoot(ramp(t, 0.72f, 0.38f), 1.6f);
            float flyOut = t > 1.10f ? easeOutCubic(ramp(t, 1.10f, 0.62f)) : 0f;
            float backIn = t > 1.65f ? easeOutCubic(ramp(t, 1.65f, 0.45f)) : 0f;
            float spread = (isPort ? 50f : 72f) * density * (1f + flyOut * 1.45f) * (1f - backIn);
            float alpha = (backIn > 0f ? clamp01(1f - backIn) : 1f) * masterAlpha;
            int a255 = (int) (255f * alpha);

            if (t >= 0.60f)
            {
                float lx = centerX - spread;
                float ly = centerY - (float) Math.sin(flyOut * Math.PI) * 30f * density;
                drawGlow(canvas, lx, ly, 34f * density, crimsonGlowShader, (int) (185f * alpha));
                drawFourPointStar(canvas, lx, ly, Math.max(0.5f, 16f * density * e1), flyOut * 46f, null, 0xFFFF3366, a255);
            }
            if (t >= 0.72f)
            {
                float rx = centerX + spread;
                float ry = centerY + (float) Math.sin(flyOut * Math.PI) * 30f * density;
                drawGlow(canvas, rx, ry, 34f * density, amberGlowShader, (int) (185f * alpha));
                drawFourPointStar(canvas, rx, ry, Math.max(0.5f, 16f * density * e2), -flyOut * 46f, null, 0xFFFFD166, a255);
            }
        }

        // P2: Main converging 4-point Prism Gemini star
        if (t >= 1.70f)
        {
            float p2 = easeOutCubic(ramp(t, 1.70f, 0.60f));
            float p3 = t >= 3.00f ? easeOutCubic(ramp(t, 3.00f, 0.55f)) : 0f;
            float starR = mix(38f * density, 14f * density, p3) * p2;
            float starX = mix(centerX, isPort ? centerX - 96f * density : centerX - 108f * density, p3);
            float starY = mix(centerY, centerY - 22f * density, p3);
            float rotDeg = ((t - 1.70f) / 1.30f) * 90f;

            drawGlow(canvas, starX, starY, starR * 1.9f, prismGlowShader, (int) (160f * p2 * masterAlpha));
            drawFourPointStar(canvas, starX, starY, starR, rotDeg, prismStarShader, 0xFFB07CFF, (int) (255f * p2 * masterAlpha));
        }

        // Bottom keyboard backlight wave (3 rows)
        if (t >= 1.70f)
        {
            float kwAlpha = easeOutCubic(ramp(t, 1.70f, 0.40f)) * masterAlpha;
            int rows = 3;
            int cols = isPort ? 9 : 16;
            float kbW = isPort ? w * 0.84f : w * 0.54f;
            float kbStartX = isPort ? w * 0.08f : w * 0.06f;
            float kbStartY = h - (isPort ? 92f : 64f) * density;
            float gap = 4f * density;
            float keyW = (kbW - (cols - 1) * gap) / cols;
            float keyH = 7.5f * density;
            for (int r = 0; r < rows; r++)
            {
                for (int c = 0; c < cols; c++)
                {
                    float kx = kbStartX + c * (keyW + gap) + r * 3f * density;
                    float ky = kbStartY + r * 11f * density;
                    float wave = 0.5f + 0.5f * (float) Math.sin((t / 0.90f) * Math.PI * 2.0 - c * 0.42 - r * 0.5);
                    if (wave > 0.6f)
                    {
                        keyPaint.setColor(0xFFB07CFF);
                        keyPaint.setAlpha((int) ((0.20f + wave * 0.45f) * 0.72f * kwAlpha * 255f));
                    }
                    else
                    {
                        keyPaint.setColor(0xFF7B8CFF);
                        keyPaint.setAlpha((int) ((0.12f + wave * 0.24f) * 0.72f * kwAlpha * 255f));
                    }
                    tempRect.set(kx, ky, kx + Math.max(2f, keyW - density), ky + keyH);
                    canvas.drawRoundRect(tempRect, 2.5f * density, 2.5f * density, keyPaint);
                }
            }
        }

        // P3: Wordmark + spring cat ears + wagging ribbon tail + custom quote
        if (t >= 2.95f)
        {
            float p3 = easeOutCubic(ramp(t, 2.95f, 0.55f));
            float earScale = Math.max(0.05f, overshoot(ramp(t, 3.05f, 0.42f), 1.8f));
            float tx = centerX + 6f * density;
            float ty = centerY - 16f * density;
            int a255 = (int) (255f * p3 * masterAlpha);

            float earY = ty - 28f * density;
            float earSize = 10f * density;
            for (int side = -1; side <= 1; side += 2)
            {
                float ex = tx + side * 42f * density;
                canvas.save();
                canvas.translate(ex, earY);
                canvas.scale(earSize, earSize * earScale);
                earPaint.setColor(0xFF9F8CFF);
                earPaint.setAlpha(a255);
                canvas.drawPath(earTriPath, earPaint);
                canvas.scale(0.55f, 0.65f);
                earPaint.setColor(0xFFFF8AD8);
                earPaint.setAlpha(a255);
                canvas.drawPath(earTriPath, earPaint);
                canvas.restore();
            }

            titlePaint.setColor(0xFFF3EEFF);
            titlePaint.setLetterSpacing(0.06f);
            titlePaint.setTextSize((isPort ? 17f : 20f) * density);
            titlePaint.setAlpha(a255);
            canvas.drawText("RimWorld · 双子星", tx, ty, titlePaint);

            titlePaint.setColor(0xFFFFD166);
            titlePaint.setLetterSpacing(0.04f);
            titlePaint.setTextSize((isPort ? 12.5f : 13.5f) * density);
            titlePaint.setAlpha(a255);
            canvas.drawText(tagline, centerX, ty + 26f * density, titlePaint);

            float wag = (float) Math.sin(t * 12f) * 7f * density;
            hairlinePaint.setColor(0xFFB07CFF);
            hairlinePaint.setStrokeWidth(2.6f * density);
            hairlinePaint.setAlpha(a255);
            tailPath.reset();
            tailPath.moveTo(centerX - 36f * density, ty + 44f * density);
            tailPath.quadTo(centerX, ty + 44f * density + wag, centerX + 36f * density, ty + 42f * density - wag * 0.6f);
            canvas.drawPath(tailPath, hairlinePaint);
            hairlinePaint.setStrokeWidth(Math.max(1f, 1.0f * density));
        }

        // Champagne progress hairline + stage status
        float barW = isPort ? w * 0.70f : w * 0.42f;
        float barX = isPort ? (w - barW) * 0.5f : centerX - barW * 0.5f;
        float barY = isPort ? h - 122f * density : centerY + 60f * density;
        fillPaint.setShader(null);
        fillPaint.setColor(0xFFE8C98A);
        fillPaint.setAlpha((int) (42f * masterAlpha));
        canvas.drawRect(barX, barY, barX + barW, barY + 2f * density, fillPaint);
        fillPaint.setAlpha((int) (245f * masterAlpha));
        canvas.drawRect(barX, barY, barX + barW * clamp01(t / 4.0f), barY + 2f * density, fillPaint);

        String stage = t < 0.60f ? "系统 · 星夜唤醒"
            : (t < 1.70f ? "libcoreclr.so · 唤醒运行时"
            : (t < 2.35f ? "Unity · 搭建殖民地"
            : (t < 3.00f ? "PortHooks · 钩子就位"
            : "ModPrep · 模组就绪")));
        monoPaint.setTextAlign(Paint.Align.CENTER);
        monoPaint.setLetterSpacing(0.08f);
        monoPaint.setColor(0xFFC3BCE0);
        monoPaint.setAlpha((int) (230f * masterAlpha));
        canvas.drawText(stage, isPort ? w * 0.5f : centerX, barY + 18f * density, monoPaint);

        drawGeminiCornerSkipHint(canvas, w, h, masterAlpha);
    }

    private void drawGeminiDesk(Canvas canvas, int w, int h)
    {
        ensureGeminiShaders(w, h);
        float t = timeSec;
        boolean isPort = h > w;

        float exitP = ramp(t, 2.20f, 0.40f);
        float masterAlpha = 1f - easeInOutCubic(exitP);
        if (masterAlpha <= 0.004f) return;

        bgPaint.setColor(0xFF060510);
        bgPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawRect(0f, 0f, w, h, bgPaint);

        // Cover-fit desk illustration
        if (geminiBitmap != null && !geminiBitmap.isRecycled())
        {
            float bw = geminiBitmap.getWidth();
            float bh = geminiBitmap.getHeight();
            float s = Math.max((float) w / bw, (float) h / bh);
            float dw = bw * s;
            float dh = bh * s;
            float dx = (w - dw) * 0.62f;
            float dy = (h - dh) * 0.5f;
            float imgIn = mix(0.18f, 0.90f, easeOutCubic(ramp(t, 0f, 0.50f)));
            bmpPaint.setAlpha((int) (255f * imgIn * masterAlpha));
            srcRect.set(0, 0, (int) bw, (int) bh);
            dstRect.set(dx, dy, dx + dw, dy + dh);
            canvas.drawBitmap(geminiBitmap, srcRect, dstRect, bmpPaint);
        }

        // Dark readability vignette
        fillPaint.setShader(deskVigShader);
        fillPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawRect(0f, 0f, w, h, fillPaint);
        fillPaint.setShader(null);

        // Desk lamp double-flicker cone (0 .. 0.40s)
        float lampA = t < 0.16f ? 0.32f : (t < 0.24f ? 0.05f : (t < 0.34f ? 0.35f : 0.24f));
        glowPaint.setShader(deskLampShader);
        glowPaint.setAlpha((int) (255f * lampA * masterAlpha));
        canvas.drawRect(0f, 0f, w, h, glowPaint);
        glowPaint.setShader(null);

        // Sweeping RGB prism wave along lower third
        float waveP = (t % 1.20f) / 1.20f;
        float waveX = waveP * w;
        float halfBand = 160f * density;
        keyPaint.setShader(deskWaveShader);
        keyPaint.setAlpha((int) (255f * masterAlpha));
        canvas.save();
        canvas.translate(waveX, 0f);
        canvas.drawRect(-halfBand, h * 0.66f, halfBand, h, keyPaint);
        canvas.restore();
        keyPaint.setShader(null);

        // 21:9 cinema letterbox bars
        float barH = (isPort ? 36f : 18f) * density;
        float barSlide = easeOutCubic(ramp(t, 0f, 0.35f));
        fillPaint.setColor(0xFF04030A);
        fillPaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawRect(0f, 0f, w, barH * barSlide, fillPaint);
        canvas.drawRect(0f, h - barH * barSlide, w, h, fillPaint);

        // Top-right telemetry lines
        float padR = Math.max(18f * density, getPaddingRight() + 14f * density);
        float topY = barH + Math.max(22f * density, getPaddingTop() + 12f * density);
        monoPaint.setTextAlign(Paint.Align.RIGHT);
        monoPaint.setLetterSpacing(0.06f);
        monoPaint.setAlpha((int) (245f * masterAlpha));
        if (t >= 0.40f) { monoPaint.setColor(0xFF7EE0B5); canvas.drawText("CLR   0.31s  ✓", w - padR, topY, monoPaint); }
        if (t >= 0.62f) { monoPaint.setColor(0xFF7EE0B5); canvas.drawText("UNITY 1.12s  ✓", w - padR, topY + 17f * density, monoPaint); }
        if (t >= 0.84f) { monoPaint.setColor(0xFF9F8CFF); canvas.drawText("HOOKS 23/23  ✓", w - padR, topY + 34f * density, monoPaint); }
        if (t >= 1.08f) { monoPaint.setColor(0xFFFFD166); canvas.drawText("MODS  就绪", w - padR, topY + 51f * density, monoPaint); }

        // Bottom-left title + phrase
        float padL = Math.max(20f * density, getPaddingLeft() + 14f * density);
        float botY = h - barH - Math.max(14f * density, getPaddingBottom() + 8f * density);
        titlePaint.setTextAlign(Paint.Align.LEFT);
        titlePaint.setLetterSpacing(0.04f);
        titlePaint.setColor(0xFFF3EEFF);
        titlePaint.setTextSize((isPort ? 15f : 17f) * density);
        titlePaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawText("✦ RimWorld · 双子星", padL, botY - 22f * density, titlePaint);
        titlePaint.setColor(0xFFFFD166);
        titlePaint.setTextSize(12.5f * density);
        titlePaint.setAlpha((int) (255f * masterAlpha));
        canvas.drawText(tagline, padL, botY, titlePaint);
        titlePaint.setTextAlign(Paint.Align.CENTER);

        // Heterochromia stars with amber playful wink
        if (t >= 1.40f)
        {
            float gx = w - padR - 58f * density;
            float gy = botY - 28f * density;
            float wink = (t > 1.75f && t < 1.94f) ? 0.25f : 1f;
            int ga = (int) (255f * masterAlpha);
            drawFourPointStar(canvas, gx, gy, 9.5f * density, t * 110f, null, 0xFFFF3366, ga);
            canvas.save();
            canvas.translate(gx + 24f * density, gy);
            canvas.scale(1f, wink);
            drawFourPointStar(canvas, 0f, 0f, 9.5f * density, -t * 110f, null, 0xFFFFD166, ga);
            canvas.restore();
        }

        // Bottom-right spiral loader
        orbitPaint.setColor(0xFFB07CFF);
        orbitPaint.setPathEffect(null);
        orbitPaint.setStrokeWidth(2.4f * density);
        orbitPaint.setAlpha((int) (235f * masterAlpha));
        canvas.save();
        canvas.translate(w - padR - 14f * density, botY - 6f * density);
        canvas.rotate(t * 400f);
        canvas.drawPath(spinnerPath, orbitPaint);
        canvas.restore();
        orbitPaint.setColor(0xFFFFFFFF);
        orbitPaint.setStrokeWidth(1.1f * density);
        orbitPaint.setPathEffect(new DashPathEffect(new float[] { 4f * density, 6f * density }, 0f));

        drawGeminiCornerSkipHint(canvas, w, h, masterAlpha);
    }

    private void drawGeminiCornerSkipHint(Canvas canvas, int w, int h, float masterAlpha)
    {
        float padR = Math.max(18f * density, getPaddingRight() + 14f * density);
        float topY = Math.max(22f * density, getPaddingTop() + 12f * density);
        if (STYLE_GEMINI_STARLIGHT.equals(style))
        {
            monoPaint.setTextAlign(Paint.Align.RIGHT);
            monoPaint.setColor(0xFF9890BC);
            monoPaint.setAlpha((int) (175f * masterAlpha));
            canvas.drawText("轻点任意处跳过", w - padR, topY + 10f * density, monoPaint);
        }
    }

    private static float overshoot(float x, float k)
    {
        float u = clamp01(x) - 1f;
        return u * u * ((k + 1f) * u + k) + 1f;
    }

    private static float clamp01(float x) { return x < 0f ? 0f : (x > 1f ? 1f : x); }
    private static float ramp(float t, float start, float dur) { return clamp01((t - start) / dur); }
    private static float mix(float a, float b, float p) { return a + (b - a) * p; }
    private static float easeOutCubic(float p) { float u = 1f - p; return 1f - u * u * u; }
    private static float easeOutQuart(float p) { float u = 1f - p; return 1f - u * u * u * u; }
    private static float easeInOutCubic(float p) { return p < 0.5f ? 4f * p * p * p : 1f - (float) Math.pow(-2f * p + 2f, 3) / 2f; }
}
