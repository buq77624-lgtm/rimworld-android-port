package com.local.waylith.port;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.util.Random;

/**
 * Frontier atmosphere backdrop:
 *  - Warm matte basalt (dark) / mineral survey paper (light) base
 *  - One large low planet limb with a thin atmospheric rim, drifting at 0.35x parallax with the page
 *  - Faint topographic contour arcs + pre-baked film grain (tiled BitmapShader, zero per-frame alloc of noise)
 *  - Parallax is driven continuously by the horizontal page position (finger-coupled during swipes),
 *    and is idle (0% CPU) whenever nothing moves.
 */
final class AmbientBackdropView extends View
{
    private boolean dark;
    private String uiStyle = "default";
    private String bgPreset = "auto";
    private String customBgPath = "";
    private long customBgStamp = 0L;
    private int customOpacityPct = 100;
    private int customDimPct = 16;
    private final float density;
    private Bitmap bgBitmap;
    private String loadedBgAsset = "";
    private final Paint bgBmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint bgVeilPaint = new Paint();
    private final android.graphics.Rect srcBgRect = new android.graphics.Rect();
    private final android.graphics.RectF dstBgRect = new android.graphics.RectF();

    /** Continuous page position: 0..5 (fractional while swiping). */
    private float page = 0f;
    private ValueAnimator pageAnim;

    private final Paint bgPaint = new Paint();
    private final Paint limbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hazePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint contourPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grainPaint = new Paint();
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nebula2Paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path fourStarUnit = new android.graphics.Path();

    private static final int STAR_COUNT = 24;
    private final float[] starX = new float[STAR_COUNT];
    private final float[] starY = new float[STAR_COUNT];
    private final float[] starR = new float[STAR_COUNT];

    /** { xFrac, yFrac, radiusDp, tintKind (0=iris, 1=ice-cyan, 2=orchid) } */
    private static final float[][] FOUR_STARS = new float[][] {
        { 0.09f, 0.14f, 6.2f, 0f },
        { 0.91f, 0.17f, 5.4f, 1f },
        { 0.87f, 0.80f, 5.8f, 0f },
        { 0.78f, 0.09f, 4.0f, 1f },
        { 0.21f, 0.07f, 3.5f, 2f },
        { 0.13f, 0.84f, 4.2f, 2f },
        { 0.05f, 0.48f, 3.8f, 2f },
        { 0.95f, 0.56f, 3.6f, 1f }
    };

    private static final float[] CONST_A = new float[] {
        0.09f, 0.14f,
        0.16f, 0.10f,
        0.21f, 0.07f,
        0.27f, 0.13f
    };

    private static final float[] CONST_B = new float[] {
        0.78f, 0.09f,
        0.85f, 0.12f,
        0.91f, 0.17f,
        0.88f, 0.24f
    };

    private final android.graphics.Path facetPath = new android.graphics.Path();
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** { xFrac, yFrac, sizeDp, kind (0=circle, 1=plus, 2=cross, 3=triangle) } */
    private static final float[][] BA_GLYPHS = new float[][] {
        { 0.08f, 0.16f, 9f, 0f },
        { 0.14f, 0.21f, 8f, 1f },
        { 0.87f, 0.13f, 8.5f, 2f },
        { 0.92f, 0.19f, 9.5f, 3f },
        { 0.10f, 0.81f, 8.5f, 3f },
        { 0.85f, 0.77f, 9f, 0f },
        { 0.91f, 0.83f, 7.5f, 1f },
        { 0.52f, 0.07f, 7f, 2f }
    };

    private int builtW = -1, builtH = -1;
    private boolean builtDark;
    private String builtUiStyle = "";

    AmbientBackdropView(Context c, boolean dark)
    {
        this(c, dark, "default");
    }

    AmbientBackdropView(Context c, boolean dark, boolean gemini)
    {
        this(c, dark, gemini ? "gemini" : "default");
    }

    AmbientBackdropView(Context c, boolean dark, String uiStyle)
    {
        this(c, dark, uiStyle, "auto");
    }

    AmbientBackdropView(Context c, boolean dark, String uiStyle, String bgPreset)
    {
        this(c, dark, uiStyle, bgPreset, "", 0L, 100, 16);
    }

    AmbientBackdropView(Context c, boolean dark, String uiStyle, String bgPreset,
                        String customBgPath, long customBgStamp, int customOpacityPct, int customDimPct)
    {
        super(c);
        this.dark = dark;
        this.uiStyle = normalizeStyle(uiStyle);
        this.bgPreset = normalizeBgPreset(bgPreset);
        this.customBgPath = customBgPath != null ? customBgPath : "";
        this.customBgStamp = customBgStamp;
        this.customOpacityPct = Math.max(20, Math.min(100, customOpacityPct));
        this.customDimPct = Math.max(0, Math.min(80, customDimPct));
        this.density = c.getResources().getDisplayMetrics().density;
        bgVeilPaint.setStyle(Paint.Style.FILL);
        rimPaint.setStyle(Paint.Style.STROKE);
        contourPaint.setStyle(Paint.Style.STROKE);
        contourPaint.setStrokeWidth(Math.max(1f, 0.8f * density));
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1f, 0.9f * density));
        glyphPaint.setStyle(Paint.Style.STROKE);
        glyphPaint.setStrokeCap(Paint.Cap.ROUND);
        glyphPaint.setStrokeJoin(Paint.Join.ROUND);
        glyphPaint.setStrokeWidth(Math.max(1.2f, 1.35f * density));
        grainPaint.setShader(new BitmapShader(buildGrain(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        starPaint.setStyle(Paint.Style.FILL);
        Random sr = new Random(1707L);
        for (int i = 0; i < STAR_COUNT; i++)
        {
            starX[i] = 0.04f + 0.92f * sr.nextFloat();
            starY[i] = 0.05f + 0.82f * sr.nextFloat();
            starR[i] = (0.85f + 1.15f * sr.nextFloat()) * density;
        }
    }

    private static Bitmap buildGrain()
    {
        int s = 160;
        int[] px = new int[s * s];
        Random r = new Random(17);
        for (int i = 0; i < px.length; i++)
        {
            int v = r.nextInt(256);
            int a = r.nextInt(100) < 50 ? 10 + r.nextInt(12) : 0;
            px[i] = (a << 24) | (v << 16) | (v << 8) | v;
        }
        return Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888);
    }

    private static String normalizeStyle(String s)
    {
        if ("gemini".equals(s)) return "gemini";
        if ("ba".equals(s)) return "ba";
        return "default";
    }

    void setDarkMode(boolean dark)
    {
        this.dark = dark;
        builtW = -1;
        invalidate();
    }

    void setTheme(boolean dark, boolean gemini)
    {
        setTheme(dark, gemini ? "gemini" : "default");
    }

    private static String normalizeBgPreset(String s)
    {
        if ("arona_sky".equals(s) || "plana_night".equals(s) || "schale_duo".equals(s)
            || "vector".equals(s) || "custom".equals(s)) return s;
        return "auto";
    }

    private String resolveBgAsset()
    {
        if ("vector".equals(bgPreset) || "custom".equals(bgPreset)) return null;
        if ("arona_sky".equals(bgPreset)) return "ba_bg_arona_sky.jpg";
        if ("plana_night".equals(bgPreset)) return "ba_bg_plana_night.jpg";
        if ("schale_duo".equals(bgPreset)) return dark ? "ba_bg_duo_dark.jpg" : "ba_bg_duo_light.jpg";
        if ("ba".equals(uiStyle)) return dark ? "ba_bg_plana_night.jpg" : "ba_bg_arona_sky.jpg";
        return null;
    }

    private static Bitmap loadFileBitmap(String path, int maxSidePx)
    {
        if (path == null || path.isEmpty()) return null;
        java.io.File f = new java.io.File(path);
        if (!f.isFile() || f.length() <= 0) return null;
        try
        {
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(path, bounds);
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            if (maxSide <= 0) return null;
            int sample = 1;
            int cap = Math.max(256, maxSidePx);
            while (maxSide / (sample * 2) >= cap) sample *= 2;
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            return android.graphics.BitmapFactory.decodeFile(path, opts);
        }
        catch (Throwable ignored)
        {
            return null;
        }
    }

    private void syncBgBitmap()
    {
        String wantAsset = resolveBgAsset();
        boolean wantCustom = "custom".equals(bgPreset) && !customBgPath.isEmpty();
        String wantKey = wantCustom ? ("file:" + customBgPath + "#" + customBgStamp) : (wantAsset == null ? "" : ("asset:" + wantAsset));
        if (wantKey.equals(loadedBgAsset)) return;
        loadedBgAsset = wantKey;
        if (bgBitmap != null && !bgBitmap.isRecycled())
        {
            bgBitmap.recycle();
        }
        if (wantCustom)
        {
            bgBitmap = loadFileBitmap(customBgPath, 1920);
        }
        else
        {
            bgBitmap = wantAsset != null ? LauncherUi.loadThemeAssetBitmap(getContext(), wantAsset, 1280) : null;
        }
    }

    @Override
    protected void onDetachedFromWindow()
    {
        super.onDetachedFromWindow();
        if (bgBitmap != null && !bgBitmap.isRecycled())
        {
            bgBitmap.recycle();
        }
        bgBitmap = null;
        loadedBgAsset = "";
    }

    void setTheme(boolean dark, String uiStyle)
    {
        setTheme(dark, uiStyle, bgPreset);
    }

    void setTheme(boolean dark, String uiStyle, String bgPreset)
    {
        setTheme(dark, uiStyle, bgPreset, customBgPath, customBgStamp, customOpacityPct, customDimPct);
    }

    void setTheme(boolean dark, String uiStyle, String bgPreset,
                  String customBgPath, long customBgStamp, int customOpacityPct, int customDimPct)
    {
        this.dark = dark;
        this.uiStyle = normalizeStyle(uiStyle);
        this.bgPreset = normalizeBgPreset(bgPreset);
        this.customBgPath = customBgPath != null ? customBgPath : "";
        this.customBgStamp = customBgStamp;
        this.customOpacityPct = Math.max(20, Math.min(100, customOpacityPct));
        this.customDimPct = Math.max(0, Math.min(80, customDimPct));
        builtW = -1;
        syncBgBitmap();
        invalidate();
    }

    void setCustomTuning(int customOpacityPct, int customDimPct)
    {
        this.customOpacityPct = Math.max(20, Math.min(100, customOpacityPct));
        this.customDimPct = Math.max(0, Math.min(80, customDimPct));
        invalidate();
    }

    /** Finger-coupled parallax: set the fractional page position directly (no animation). */
    void setPagePosition(float p)
    {
        if (pageAnim != null) pageAnim.cancel();
        if (Math.abs(p - page) < 0.0005f) return;
        page = p;
        invalidate();
    }

    void transitionToTab(int tabIndex)
    {
        final float from = page;
        final float to = Math.max(0, Math.min(5, tabIndex));
        if (pageAnim != null) pageAnim.cancel();
        if (Math.abs(to - from) < 0.001f) { page = to; invalidate(); return; }
        pageAnim = ValueAnimator.ofFloat(0f, 1f);
        pageAnim.setDuration(560L);
        pageAnim.setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f));
        pageAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener()
        {
            @Override public void onAnimationUpdate(ValueAnimator va)
            {
                float t = (Float) va.getAnimatedValue();
                page = from + (to - from) * t;
                invalidate();
            }
        });
        pageAnim.start();
    }

    private void ensureShaders(int w, int h)
    {
        if (w == builtW && h == builtH && dark == builtDark && uiStyle.equals(builtUiStyle)) return;
        builtW = w; builtH = h; builtDark = dark; builtUiStyle = uiStyle;
        syncBgBitmap();
        float limbR = Math.max(w, h) * 0.95f;
        boolean isGemini = "gemini".equals(uiStyle);
        boolean isBa = "ba".equals(uiStyle);
        if (isBa)
        {
            bgPaint.setShader(new LinearGradient(0, 0, w * 0.35f, h,
                dark
                    ? new int[] { 0xFF0E1220, 0xFF13192C, 0xFF101423 }
                    : new int[] { 0xFFF3FAFF, 0xFFEAF4FB, 0xFFE1F0FB },
                new float[] { 0f, 0.55f, 1f },
                Shader.TileMode.CLAMP));
            hazePaint.setShader(new RadialGradient(w * 0.85f, h * 0.14f, Math.max(w, h) * 0.65f,
                new int[] { dark ? 0x1EE83654 : 0x2272DAFF, dark ? 0x12E9C2DA : 0x10FFD340, 0x00000000 },
                new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP));
            nebula2Paint.setShader(new RadialGradient(w * 0.14f, h * 0.86f, Math.max(w, h) * 0.60f,
                new int[] { dark ? 0x1C3B4875 : 0x1C128AFA, 0x00000000 },
                new float[] { 0f, 1f }, Shader.TileMode.CLAMP));
        }
        else if (isGemini)
        {
            bgPaint.setShader(null);
            int core = dark ? 0xFF1E1F42 : 0xFFE7E5FA;
            int edge = dark ? 0xFF151632 : 0xFFF2F1FC;
            limbPaint.setShader(new RadialGradient(0, 0, limbR,
                new int[] { core, edge }, new float[] { 0.48f, 1f }, Shader.TileMode.CLAMP));
            rimPaint.setStrokeWidth(Math.max(1.5f, 1.8f * density));
            hazePaint.setShader(new RadialGradient(w * 0.16f, h * 0.15f, Math.max(w, h) * 0.68f,
                new int[] { dark ? 0x287B8CFF : 0x1E7B8CFF, dark ? 0x169D7BFF : 0x129D7BFF, 0x00000000 },
                new float[] { 0f, 0.46f, 1f }, Shader.TileMode.CLAMP));
            nebula2Paint.setShader(new RadialGradient(w * 0.84f, h * 0.78f, Math.max(w, h) * 0.62f,
                new int[] { dark ? 0x226CD6E8 : 0x181B8FA8, dark ? 0x18E88CE6 : 0x10B849B0, 0x00000000 },
                new float[] { 0f, 0.48f, 1f }, Shader.TileMode.CLAMP));
            if (fourStarUnit.isEmpty())
            {
                fourStarUnit.moveTo(0f, -1f);
                fourStarUnit.quadTo(0.1125f, -0.1125f, 1f, 0f);
                fourStarUnit.quadTo(0.1125f, 0.1125f, 0f, 1f);
                fourStarUnit.quadTo(-0.1125f, 0.1125f, -1f, 0f);
                fourStarUnit.quadTo(-0.1125f, -0.1125f, 0f, -1f);
                fourStarUnit.close();
            }
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeWidth(Math.max(1f, 0.9f * density));
            starHaloPaint.setStyle(Paint.Style.FILL);
        }
        else
        {
            bgPaint.setShader(null);
            // Planet body: soft dim sphere, lit from upper-left
            int core = dark ? 0xFF1E1C18 : 0xFFE4DFD5;
            int edge = dark ? 0xFF171613 : 0xFFE9E5DD;
            limbPaint.setShader(new RadialGradient(0, 0, limbR,
                new int[] { core, edge }, new float[] { 0.55f, 1f }, Shader.TileMode.CLAMP));
            rimPaint.setStrokeWidth(Math.max(1.5f, 1.6f * density));
            hazePaint.setShader(new LinearGradient(0, 0, 0, h,
                new int[] { dark ? 0x00000000 : 0x00FFFFFF, dark ? 0x22000000 : 0x10FFFFFF },
                null, Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected void onDraw(Canvas canvas)
    {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        ensureShaders(w, h);

        boolean isGemini = "gemini".equals(uiStyle);
        boolean isBa = "ba".equals(uiStyle);
        float drift = page / 5f;

        if (bgBitmap != null && !bgBitmap.isRecycled())
        {
            boolean isCustom = "custom".equals(bgPreset);
            if (isCustom && customOpacityPct < 100)
            {
                bgPaint.setShader(null);
                bgPaint.setColor(isGemini
                    ? (dark ? 0xFF12132A : 0xFFF2F1FC)
                    : (isBa ? (dark ? 0xFF0E1220 : 0xFFF3FAFF) : (dark ? 0xFF131210 : 0xFFEDEAE3)));
                canvas.drawRect(0, 0, w, h, bgPaint);
            }
            float bw = bgBitmap.getWidth();
            float bh = bgBitmap.getHeight();
            float scale = Math.max(w / Math.max(1f, bw), h / Math.max(1f, bh));
            float drawW = bw * scale;
            float drawH = bh * scale;
            float slackX = Math.max(0f, drawW - w);
            float panX = -slackX * (0.35f + 0.30f * drift);
            float drawY = (h - drawH) * 0.5f;
            srcBgRect.set(0, 0, (int) bw, (int) bh);
            dstBgRect.set(panX, drawY, panX + drawW, drawY + drawH);
            bgBmpPaint.setAlpha(isCustom ? Math.round(255f * (customOpacityPct / 100f)) : 255);
            canvas.drawBitmap(bgBitmap, srcBgRect, dstBgRect, bgBmpPaint);
            if (isCustom && customDimPct > 0)
            {
                int a = Math.round(255f * (customDimPct / 100f));
                bgVeilPaint.setColor((a << 24) | (dark ? 0x000B0E14 : 0x00F6F7FA));
                canvas.drawRect(0, 0, w, h, bgVeilPaint);
            }
            return;
        }

        if (isBa)
        {
            canvas.drawRect(0, 0, w, h, bgPaint);
            canvas.drawRect(0, 0, w, h, hazePaint);
            canvas.drawRect(0, 0, w, h, nebula2Paint);

            // Subtle architectural blueprint crosshairs (Schale drafting table)
            float step = 42f * density;
            float gxShift = (-0.08f * drift * w) % step;
            gridPaint.setColor(dark ? 0x127889B8 : 0x142D4C72);
            float arm = 3.2f * density;
            for (float gx = gxShift; gx < w + step; gx += step)
            {
                if (gx < -step) continue;
                for (float gy = step * 0.5f; gy < h; gy += step)
                {
                    canvas.drawLine(gx - arm, gy, gx + arm, gy, gridPaint);
                    canvas.drawLine(gx, gy - arm, gx, gy + arm, gridPaint);
                }
            }

            // Subtle faceted angular accent corner planes (minimal, no repeating chevrons)
            float polyDrift = -0.14f * drift * w;
            facetPath.reset();
            facetPath.moveTo(w * 0.54f + polyDrift, 0f);
            facetPath.lineTo(w * 1.12f + polyDrift, 0f);
            facetPath.lineTo(w * 1.12f + polyDrift, h * 0.42f);
            facetPath.close();
            starPaint.setColor(dark ? 0x1C2A3354 : 0x1E72DAFF);
            canvas.drawPath(facetPath, starPaint);

            facetPath.reset();
            facetPath.moveTo(w * 0.72f + polyDrift * 0.7f, 0f);
            facetPath.lineTo(w * 1.04f + polyDrift * 0.7f, h * 0.25f);
            facetPath.lineTo(w * 0.86f + polyDrift * 0.7f, h * 0.34f);
            facetPath.close();
            starPaint.setColor(dark ? 0x18E83654 : 0x14FFFFFF);
            canvas.drawPath(facetPath, starPaint);

            facetPath.reset();
            facetPath.moveTo(-w * 0.08f - polyDrift * 0.5f, h * 0.68f);
            facetPath.lineTo(w * 0.36f - polyDrift * 0.5f, h);
            facetPath.lineTo(-w * 0.08f - polyDrift * 0.5f, h);
            facetPath.close();
            starPaint.setColor(dark ? 0x18252E4A : 0x18BCE6FA);
            canvas.drawPath(facetPath, starPaint);

            // Delicate floating Shittim Chest watermark glyphs: O + X Δ
            float glyphDrift = -0.10f * drift * w;
            for (int i = 0; i < BA_GLYPHS.length; i++)
            {
                float[] g = BA_GLYPHS[i];
                float gx = g[0] * w + glyphDrift;
                float gy = g[1] * h;
                float sz = g[2] * density * 0.5f;
                int kind = (int) g[3];
                if (dark)
                {
                    glyphPaint.setColor(kind == 0 ? 0x28E83654 : (kind == 3 ? 0x22E9C2DA : 0x208896BF));
                }
                else
                {
                    glyphPaint.setColor(kind == 0 ? 0x2C128AFA : (kind == 3 ? 0x26D9A50B : 0x242D4C72));
                }
                if (kind == 0)
                {
                    canvas.drawCircle(gx, gy, sz, glyphPaint);
                }
                else if (kind == 1)
                {
                    canvas.drawLine(gx - sz, gy, gx + sz, gy, glyphPaint);
                    canvas.drawLine(gx, gy - sz, gx, gy + sz, glyphPaint);
                }
                else if (kind == 2)
                {
                    float d = sz * 0.78f;
                    canvas.drawLine(gx - d, gy - d, gx + d, gy + d, glyphPaint);
                    canvas.drawLine(gx + d, gy - d, gx - d, gy + d, glyphPaint);
                }
                else
                {
                    facetPath.reset();
                    facetPath.moveTo(gx, gy - sz);
                    facetPath.lineTo(gx + sz * 0.92f, gy + sz * 0.78f);
                    facetPath.lineTo(gx - sz * 0.92f, gy + sz * 0.78f);
                    facetPath.close();
                    canvas.drawPath(facetPath, glyphPaint);
                }
            }
            return;
        }

        bgPaint.setColor(isGemini
            ? (dark ? 0xFF12132A : 0xFFF2F1FC)
            : (dark ? 0xFF131210 : 0xFFEDEAE3));
        canvas.drawRect(0, 0, w, h, bgPaint);

        // Planet limb rising from the lower right; drifts left at 0.35x parallax as pages advance
        float limbR = Math.max(w, h) * 0.95f;
        float cx = w * (1.02f - 0.38f * drift);
        float cy = h + limbR * 0.72f;
        canvas.save();
        canvas.translate(cx, cy);
        canvas.drawCircle(0, 0, limbR, limbPaint);
        canvas.restore();

        // Thin atmospheric rim
        rimPaint.setShader(new LinearGradient(cx - limbR * 0.6f, 0, cx + limbR * 0.6f, 0,
            isGemini
                ? new int[] { 0x00000000, dark ? 0x667B8CFF : 0x455D4AE0, dark ? 0x556CD6E8 : 0x361B8FA8, dark ? 0x44E88CE6 : 0x2CB849B0, 0x00000000 }
                : new int[] { 0x00000000, dark ? 0x5593C2AC : 0x402E6B5E, 0x00000000 },
            isGemini ? new float[] { 0f, 0.28f, 0.56f, 0.80f, 1f } : new float[] { 0f, 0.5f, 1f },
            Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, limbR, rimPaint);

        // Faint topographic contour arcs, slower parallax layer
        contourPaint.setColor(isGemini
            ? (dark ? 0x14A99BFF : 0x145D4AE0)
            : (dark ? 0x0FFFFFFF : 0x121C1A16));
        float ccx = w * (0.18f - 0.12f * drift);
        float ccy = h * 0.08f;
        for (int i = 1; i <= 5; i++)
        {
            canvas.drawCircle(ccx, ccy, (110f + i * 64f) * density, contourPaint);
        }

        if (isGemini)
        {
            canvas.drawRect(0, 0, w, h, nebula2Paint);

            float starDriftX = -0.15f * drift * w;
            linePaint.setColor(dark ? 0x2AA99BFF : 0x265D4AE0);
            drawConstellation(canvas, CONST_A, w, h, starDriftX);
            drawConstellation(canvas, CONST_B, w, h, starDriftX);

            for (int i = 0; i < STAR_COUNT; i++)
            {
                float sx = ((starX[i] - 0.10f * drift + 1f) % 1f) * w;
                float sy = starY[i] * h;
                if (i % 4 == 0) starPaint.setColor(dark ? 0x666CD6E8 : 0x421B8FA8);
                else if (i % 4 == 1) starPaint.setColor(dark ? 0x5CE89AE6 : 0x38B849B0);
                else starPaint.setColor(dark ? 0x62EAE8FF : 0x345D4AE0);
                canvas.drawCircle(sx, sy, starR[i], starPaint);
            }

            for (int i = 0; i < FOUR_STARS.length; i++)
            {
                float[] st = FOUR_STARS[i];
                float sx = st[0] * w + starDriftX;
                float sy = st[1] * h;
                float rad = st[2] * density;
                int kind = (int) st[3];
                int col;
                int haloCol;
                if (kind == 1)
                {
                    col = dark ? 0xCC6CD6E8 : 0x7A1B8FA8;
                    haloCol = dark ? 0x1E6CD6E8 : 0x141B8FA8;
                }
                else if (kind == 2)
                {
                    col = dark ? 0xC4E89AE6 : 0x70B849B0;
                    haloCol = dark ? 0x1CE89AE6 : 0x14B849B0;
                }
                else
                {
                    col = dark ? 0xCCA99BFF : 0x805D4AE0;
                    haloCol = dark ? 0x22A99BFF : 0x165D4AE0;
                }
                if (i < 3)
                {
                    starHaloPaint.setColor(haloCol);
                    canvas.drawCircle(sx, sy, rad * 2.2f, starHaloPaint);
                    canvas.drawCircle(sx, sy, rad * 1.35f, starHaloPaint);
                }
                starPaint.setColor(col);
                canvas.save();
                canvas.translate(sx, sy);
                canvas.scale(rad, rad);
                canvas.drawPath(fourStarUnit, starPaint);
                canvas.restore();
            }
        }

        // Vignette haze + film grain
        canvas.drawRect(0, 0, w, h, hazePaint);
        canvas.drawRect(0, 0, w, h, grainPaint);
    }

    private void drawConstellation(Canvas canvas, float[] pts, int w, int h, float shiftX)
    {
        for (int i = 0; i + 3 < pts.length; i += 2)
        {
            float x0 = pts[i] * w + shiftX;
            float y0 = pts[i + 1] * h;
            float x1 = pts[i + 2] * w + shiftX;
            float y1 = pts[i + 3] * h;
            canvas.drawLine(x0, y0, x1, y1, linePaint);
        }
    }
}
