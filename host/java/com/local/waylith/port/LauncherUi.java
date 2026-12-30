package com.local.waylith.port;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Apple iPadOS HIG inspired native Android UI kit (Light & Dark themes).
 * Combines iPadOS InsetGrouped cards, Apple segmented controls, custom iOS toggle switches,
 * unified modal sheets, and restrained typography (zero decorative emojis, single accent color,
 * red reserved strictly for destructive delete actions).
 */
final class LauncherUi
{
    static final class Palette
    {
        final boolean dark;
        final boolean gemini;
        final boolean ba;
        final String uiStyle;
        final int canvas;        // Fallback canvas background
        final int sidebar;       // Header / surface tint
        final int card;          // Translucent frosted glass Bento card
        final int cardBorder;    // Crisp glass rim border
        final int dockBg;        // Floating liquid-glass bottom dock
        final int dockBorder;    // Bright dock rim stroke
        final int inputBg;       // Text field / segment track background
        final int segThumb;      // Active segment thumb
        final int rowPressed;    // Subtle tap highlight
        final int separator;     // Hairline divider
        final int label;         // Primary ink
        final int secondary;     // Secondary muted ink
        final int tertiary;      // Tertiary hint ink
        final int primaryBg;     // Signature primary CTA fill
        final int primaryPressed;
        final int primaryInk;    // Contrast ink on primary CTA
        final int gold;          // Accent highlight
        final int goldInk;       // Crisp contrast ink on highlight
        final int accent;        // Editorial accent
        final int accentPressed;
        final int accentTint;    // Soft accent tint fill
        final int green;         // Ready / active switch green
        final int greenTint;
        final int orange;        // Warning / attention
        final int orangeTint;
        final int red;           // Destructive only
        final int redTint;

        Palette(boolean dark)
        {
            this(dark, "default");
        }

        Palette(boolean dark, boolean gemini)
        {
            this(dark, gemini ? "gemini" : "default");
        }

        Palette(boolean dark, String style)
        {
            String s = "gemini".equals(style) ? "gemini" : ("ba".equals(style) ? "ba" : "default");
            this.dark = dark;
            this.uiStyle = s;
            final boolean gemini = "gemini".equals(s);
            this.gemini = gemini;
            this.ba = "ba".equals(s);
            if (this.ba)
            {
                if (dark)
                {
                    // Plana Dark (普拉娜 · 暗色): dark navy trenchcoat + silver ink + crimson oval halo & paperclip
                    canvas         = 0xFF101422;
                    sidebar        = 0xFF15192A;
                    card           = 0xF2191F33;
                    cardBorder     = 0xFF343D5E;
                    dockBg         = 0xF5151929;
                    dockBorder     = 0xFF3B4468;
                    inputBg        = 0xFF222940;
                    segThumb       = 0xFF2F3756;
                    rowPressed     = 0xFF2B334F;
                    separator      = 0xFF2C344F;
                    label          = 0xFFF1F4FA;
                    secondary      = 0xFFB0BAD2;
                    tertiary       = 0xFF7B86A6;
                    primaryBg      = 0xFFE83654;
                    primaryPressed = 0xFFC72642;
                    primaryInk     = 0xFFFFFFFF;
                    gold           = 0xFFE9C2DA;
                    goldInk        = 0xFF171C2E;
                    accent         = 0xFFFF6B84;
                    accentPressed  = 0xFFE04863;
                    accentTint     = 0x2CE83654;
                    green          = 0xFF42D6A4;
                    greenTint      = 0x2442D6A4;
                    orange         = 0xFFFFB55C;
                    orangeTint     = 0x24FFB55C;
                    red            = 0xFFFF5A76;
                    redTint        = 0x28FF5A76;
                }
                else
                {
                    // Arona Light (阿罗娜 · 浅色): ba-frontend-style Schale sky paper + navy ink + #72DAFF cyan + #FFD340 yellow
                    canvas         = 0xFFEAF4FB;
                    sidebar        = 0xFFFFFFFF;
                    card           = 0xFCFFFFFF;
                    cardBorder     = 0xFFD4E2EB;
                    dockBg         = 0xF7FFFFFF;
                    dockBorder     = 0xFFB4D3EA;
                    inputBg        = 0xFFEAF4FF;
                    segThumb       = 0xFFFFFFFF;
                    rowPressed     = 0xFFD6ECFC;
                    separator      = 0xFFD4E2EB;
                    label          = 0xFF2D4664;
                    secondary      = 0xFF466397;
                    tertiary       = 0xFF5D7491;
                    primaryBg      = 0xFF72DAFF;
                    primaryPressed = 0xFF4BC8F8;
                    primaryInk     = 0xFF2D4664;
                    gold           = 0xFFFFD340;
                    goldInk        = 0xFF2D4664;
                    accent         = 0xFF127ED6;
                    accentPressed  = 0xFF0C65B3;
                    accentTint     = 0xFFE3F4FF;
                    green          = 0xFF16A36E;
                    greenTint      = 0x1A16A36E;
                    orange         = 0xFFD97706;
                    orangeTint     = 0x1AD97706;
                    red            = 0xFFE03E5A;
                    redTint        = 0x1CE03E5A;
                }
                return;
            }
            if (gemini)
            {
                if (!dark)
                {
                    // Twin Starlight · Prism Lilac (optional Gemini light theme)
                    canvas         = 0xFFF2F1FC;
                    sidebar        = 0xF5F2F1FC;
                    card           = 0xFFFCFBFF;
                    cardBorder     = 0xFFD9D6F0;
                    dockBg         = 0xF7FCFBFF;
                    dockBorder     = 0xFFCFCAE8;
                    inputBg        = 0xFFE8E5F8;
                    segThumb       = 0xFFFFFFFF;
                    rowPressed     = 0xFFE4E0F5;
                    separator      = 0xFFE1DDF2;
                    label          = 0xFF1B1938;
                    secondary      = 0xFF47436B;
                    tertiary       = 0xFF6F6B96;
                    primaryBg      = 0xFF262052;
                    primaryPressed = 0xFF37306E;
                    primaryInk     = 0xFFF6F5FF;
                    gold           = 0xFF6B56E8;
                    goldInk        = 0xFFFFFFFF;
                    accent         = 0xFF5D4AE0;
                    accentPressed  = 0xFF4B39C7;
                    accentTint     = 0x1A5D4AE0;
                    green          = 0xFF1B8FA8;
                    greenTint      = 0x1C1B8FA8;
                    orange         = 0xFFB849B0;
                    orangeTint     = 0x1CB849B0;
                    red            = 0xFFD02857;
                    redTint        = 0x16D02857;
                }
                else
                {
                    // Twin Starlight · Starlight Midnight (optional Gemini dark theme)
                    canvas         = 0xFF12132A;
                    sidebar        = 0xF512132A;
                    card           = 0xFF1B1C38;
                    cardBorder     = 0xFF2E305C;
                    dockBg         = 0xF2181933;
                    dockBorder     = 0xFF3E4075;
                    inputBg        = 0xFF242548;
                    segThumb       = 0xFF393B6E;
                    rowPressed     = 0xFF282A52;
                    separator      = 0xFF292B54;
                    label          = 0xFFF2F1FF;
                    secondary      = 0xFFC5C2E6;
                    tertiary       = 0xFF9793C2;
                    primaryBg      = 0xFFCDC2FF;
                    primaryPressed = 0xFFB8AAFA;
                    primaryInk     = 0xFF15132E;
                    gold           = 0xFF8F7BFF;
                    goldInk        = 0xFFFFFFFF;
                    accent         = 0xFFA99BFF;
                    accentPressed  = 0xFF8C7AE8;
                    accentTint     = 0x26A99BFF;
                    green          = 0xFF6CD6E8;
                    greenTint      = 0x246CD6E8;
                    orange         = 0xFFE89AE6;
                    orangeTint     = 0x24E89AE6;
                    red            = 0xFFFF6E91;
                    redTint        = 0x24FF6E91;
                }
            }
            else if (!dark)
            {
                // Mineral Paper — warm survey-map paper, ink-black type, deep oxidised-copper teal accent
                canvas         = 0xFFEDEAE3;
                sidebar        = 0xF5EDEAE3;
                card           = 0xFFFAF8F4;
                cardBorder     = 0xFFD8D2C6;
                dockBg         = 0xF7FAF8F4;
                dockBorder     = 0xFFD3CCBF;
                inputBg        = 0xFFE7E2D8;
                segThumb       = 0xFFFDFCF9;
                rowPressed     = 0xFFE9E4DA;
                separator      = 0xFFE2DCD1;
                label          = 0xFF1C1A16;
                secondary      = 0xFF48433B;
                tertiary       = 0xFF7A7367;
                primaryBg      = 0xFF1F1D19;
                primaryPressed = 0xFF35322C;
                primaryInk     = 0xFFF6F3EC;
                gold           = 0xFF2E6B5E;
                goldInk        = 0xFFF6F3EC;
                accent         = 0xFF2E6B5E;
                accentPressed  = 0xFF235448;
                accentTint     = 0x1A2E6B5E;
                green          = 0xFF3D7A3A;
                greenTint      = 0x1C3D7A3A;
                orange         = 0xFFB0561F;
                orangeTint     = 0x1CB0561F;
                red            = 0xFFB3261E;
                redTint        = 0x16B3261E;
            }
            else
            {
                // Night Camp — warm basalt graphite, bone-white CTA, lichen-sage accent (no blue SaaS, no black+yellow)
                canvas         = 0xFF131210;
                sidebar        = 0xF5131210;
                card           = 0xFF1C1B18;
                cardBorder     = 0xFF2F2C27;
                dockBg         = 0xF51E1C19;
                dockBorder     = 0xFF3A3630;
                inputBg        = 0xFF26241F;
                segThumb       = 0xFF3A3731;
                rowPressed     = 0xFF2A2823;
                separator      = 0xFF2A2722;
                label          = 0xFFF1ECE2;
                secondary      = 0xFFBDB4A6;
                tertiary       = 0xFF8A8275;
                primaryBg      = 0xFFE9E3D6;
                primaryPressed = 0xFFD2CBBC;
                primaryInk     = 0xFF161512;
                gold           = 0xFF8FBFA8;
                goldInk        = 0xFF121310;
                accent         = 0xFF93C2AC;
                accentPressed  = 0xFF7AAE96;
                accentTint     = 0x2493C2AC;
                green          = 0xFF8CC48A;
                greenTint      = 0x248CC48A;
                orange         = 0xFFE09A64;
                orangeTint     = 0x24E09A64;
                red            = 0xFFEF8A7E;
                redTint        = 0x24EF8A7E;
            }
        }
    }

    static final Typeface FONT_REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface FONT_MEDIUM  = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface FONT_MONO    = Typeface.MONOSPACE;

    static int dp(Context c, float dp)
    {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    static float screenWidthDp(Context c)
    {
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return dm.widthPixels / Math.max(0.5f, dm.density);
    }

    static float screenHeightDp(Context c)
    {
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return dm.heightPixels / Math.max(0.5f, dm.density);
    }

    static float smallestWidthDp(Context c)
    {
        return Math.min(screenWidthDp(c), screenHeightDp(c));
    }

    static boolean isPhone(Context c)
    {
        return smallestWidthDp(c) < 600f;
    }

    static boolean isPhonePortrait(Context c)
    {
        return isPhone(c) && screenWidthDp(c) < screenHeightDp(c);
    }

    static boolean isPhoneLandscape(Context c)
    {
        return isPhone(c) && screenWidthDp(c) >= screenHeightDp(c);
    }

    static int dialogWidthPx(Context c, int maxDp)
    {
        int screenW = c.getResources().getDisplayMetrics().widthPixels;
        float frac = isPhonePortrait(c) ? 0.95f : (screenWidthDp(c) < 500f ? 0.94f : 0.88f);
        return Math.min(dp(c, maxDp), Math.round(screenW * frac));
    }

    private static View wrapDialogButtons(Context c, LinearLayout btns)
    {
        HorizontalScrollView hsv = new HorizontalScrollView(c);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setFillViewport(true);
        hsv.addView(btns, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return hsv;
    }

    static int px1(Context c)
    {
        return Math.max(1, Math.round(c.getResources().getDisplayMetrics().density * 0.6f));
    }

    static GradientDrawable roundRect(Context c, int fill, int stroke, float radiusDp)
    {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, radiusDp));
        d.setColor(fill);
        if (stroke != 0)
        {
            d.setStroke(px1(c), stroke);
        }
        return d;
    }

    static StateListDrawable tapBg(Context c, int normal, int pressed, int stroke, float radiusDp)
    {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[] { android.R.attr.state_pressed }, roundRect(c, pressed, stroke, radiusDp));
        s.addState(new int[0], roundRect(c, normal, stroke, radiusDp));
        return s;
    }

    static TextView text(Context c, String s, float sp, int color, boolean medium)
    {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(medium ? FONT_MEDIUM : FONT_REGULAR);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    /** iPadOS uppercase/muted section caption sitting cleanly ABOVE a grouped card (slanted Schale bar + underline in BA mode). */
    static TextView groupLabel(Context c, Palette p, String title)
    {
        if (p.ba)
        {
            TextView tv = text(c, title, 13.5f, p.label, true);
            tv.setBackground(new BaSectionTitleDrawable(c, p));
            tv.setPadding(dp(c, 22), dp(c, 15), dp(c, 14), dp(c, 8));
            return tv;
        }
        TextView tv = text(c, title, 12.5f, p.secondary, true);
        tv.setPadding(dp(c, 14), dp(c, 14), dp(c, 14), dp(c, 6));
        return tv;
    }

    /** Optional footnote sitting cleanly BELOW a grouped card (iOS Settings footer style). */
    static TextView groupFooter(Context c, Palette p, String note)
    {
        TextView tv = text(c, note, 12f, p.tertiary, false);
        tv.setLineSpacing(dp(c, 2), 1f);
        tv.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 4));
        return tv;
    }

    /**
     * Quiet section label. Legacy "NN // ENGLISH" template kickers are reduced to their meaningful
     * Chinese part, and purely decorative English kickers are hidden entirely (no AI-template chrome).
     */
    static TextView kicker(Context c, Palette p, String s)
    {
        String shown = s == null ? "" : s;
        int slash = shown.indexOf("//");
        if (slash >= 0) shown = shown.substring(slash + 2).trim();
        boolean hasCjk = false;
        for (int i = 0; i < shown.length(); i++)
        {
            if (shown.charAt(i) >= 0x2E80) { hasCjk = true; break; }
        }
        TextView tv = text(c, shown, 12f, p.tertiary, true);
        tv.setLetterSpacing(0.04f);
        if (!hasCjk) tv.setVisibility(View.GONE);
        return tv;
    }

    /** Tactile surface: subtle vertical sheen (lit top rim -> settled base) + crisp hairline rim. */
    static GradientDrawable surface(Context c, Palette p, float radiusDp)
    {
        int top = p.ba
            ? (p.dark ? 0xFF1D2338 : 0xFFFFFFFF)
            : (p.gemini
                ? (p.dark ? 0xFF232448 : 0xFFFFFFFF)
                : (p.dark ? 0xFF22201C : 0xFFFDFCF9));
        int bottom = p.ba
            ? (p.dark ? 0xFF161B2B : 0xFFF3F9FE)
            : (p.gemini
                ? (p.dark ? 0xFF1A1B36 : 0xFFF7F5FE)
                : (p.dark ? 0xFF1A1916 : 0xFFF6F3EE));
        float effRadius = (p.ba && radiusDp > 12f && radiusDp < 50f) ? 12f : radiusDp;
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] { top, bottom });
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, effRadius));
        d.setStroke(p.ba ? Math.max(px1(c), dp(c, 0.9f)) : px1(c), p.cardBorder);
        return d;
    }

    /** Raised tactile card container (18dp radius, lit-rim surface, soft warm ambient shadow). */
    static LinearLayout groupCard(Context c, Palette p)
    {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(surface(c, p, 18f));
        box.setElevation(dp(c, p.dark ? 2f : 2.5f));
        if (android.os.Build.VERSION.SDK_INT >= 28)
        {
            int sh = p.ba
                ? (p.dark ? 0xFF040610 : 0xFF1D3E66)
                : (p.gemini
                    ? (p.dark ? 0xFF05040E : 0xFF42367A)
                    : (p.dark ? 0xFF000000 : 0xFF5A4A32));
            box.setOutlineAmbientShadowColor(sh);
            box.setOutlineSpotShadowColor(sh);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        box.setLayoutParams(lp);
        return box;
    }

    /** Padded frosted glass Bento card for editorial grids. */
    static LinearLayout glassCard(Context c, Palette p, float padH, float padV)
    {
        LinearLayout box = groupCard(c, p);
        box.setPadding(dp(c, padH), dp(c, padV), dp(c, padH), dp(c, padV));
        return box;
    }

    /** Refined Cobalt highlight badge with high contrast in both Light & Dark modes. */
    static TextView goldTag(Context c, Palette p, String s)
    {
        return tag(c, s, p.accentTint, p.accent);
    }

    private static android.graphics.drawable.Drawable geminiPrismButtonBg(Context c, boolean dark)
    {
        float r = dp(c, 99f);
        GradientDrawable norm = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            dark
                ? new int[] { 0xFF7B8CFF, 0xFF9C7BFF, 0xFFD882EC }
                : new int[] { 0xFF5B76F2, 0xFF7B5CEB, 0xFFC46BE0 });
        norm.setCornerRadius(r);
        GradientDrawable pressed = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            dark
                ? new int[] { 0xFF6677EB, 0xFF8665EB, 0xFFC46CD9 }
                : new int[] { 0xFF4964DE, 0xFF6648D6, 0xFFB056CC });
        pressed.setCornerRadius(r);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, pressed);
        states.addState(new int[0], norm);
        return states;
    }

    /** Prominent highlight pill CTA button (skewed yellow/sakura in BA mode, iridescent prism gradient in Gemini mode). */
    static TextView goldButton(Context c, Palette p, String label, View.OnClickListener onClick)
    {
        TextView b = text(c, label, 13.5f, p.goldInk, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(p.ba
            ? baSkewTapBg(c, p.gold, p.dark ? 0xFFD4A8C3 : 0xFFF0BE22, p.dark ? 0x66FF8FA3 : 0xFF2D4C72)
            : (p.gemini ? geminiPrismButtonBg(c, p.dark) : tapBg(c, p.gold, p.accentPressed, 0, 99f)));
        b.setPadding(dp(c, p.ba ? 20 : 18), dp(c, 9.5f), dp(c, p.ba ? 20 : 18), dp(c, 9.5f));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        attachPressMotion(b);
        return b;
    }

    /** Editorial Bento Metric Tile with mono kicker + oversized display numeral. */
    static LinearLayout bentoTile(Context c, Palette p, String kickerStr, String value, String sub, int valColor)
    {
        boolean phone = isPhone(c);
        boolean phoneLand = isPhoneLandscape(c);
        LinearLayout box = phoneLand ? glassCard(c, p, 12f, 9f)
            : (phone ? glassCard(c, p, 13f, 11f) : glassCard(c, p, 16f, 14f));
        box.addView(kicker(c, p, kickerStr));
        float valSp = phoneLand ? 20f : (phone ? 21f : 24f);
        TextView val = text(c, value, valSp, valColor != 0 ? valColor : p.label, true);
        val.setPadding(0, dp(c, phone ? 4 : 6), 0, dp(c, phone ? 2 : 4));
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(val);
        TextView subTv = text(c, sub, phone ? 11f : 11.5f, p.secondary, false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(subTv);
        return box;
    }

    /** Hairline divider inset 16dp from the left edge, matching iOS Settings lists. */
    static View insetDivider(Context c, Palette p)
    {
        View v = new View(c);
        v.setBackgroundColor(p.separator);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px1(c));
        lp.leftMargin = dp(c, 16);
        v.setLayoutParams(lp);
        return v;
    }

    static View fullDivider(Context c, Palette p)
    {
        View v = new View(c);
        v.setBackgroundColor(p.separator);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px1(c)));
        return v;
    }

    /** Standard iPadOS Settings row: Title + optional subtitle on left, accessory widget on right (stacks multi-button accessories on narrow phones). */
    static LinearLayout settingRow(Context c, Palette p, String title, String subtitle, View rightAccessory)
    {
        boolean phone = isPhone(c);
        boolean phonePort = isPhonePortrait(c);
        boolean narrow = phonePort || screenWidthDp(c) < 460f;
        boolean stackMulti = narrow
            && rightAccessory instanceof LinearLayout
            && ((LinearLayout) rightAccessory).getChildCount() >= 2;
        boolean stackLongBtn = narrow
            && rightAccessory instanceof TextView
            && rightAccessory.isClickable()
            && ((TextView) rightAccessory).getText() != null
            && ((TextView) rightAccessory).getText().length() >= 5;
        boolean stackActions = stackMulti || stackLongBtn;
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(stackActions ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!stackActions) r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(c, phone ? 46 : 50));
        int hPad = dp(c, narrow ? 14 : 16);
        int vPad = dp(c, phone ? 9.5f : 11f);
        r.setPadding(hPad, vPad, hPad, vPad);

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(text(c, title, phone ? 14f : 14.5f, p.label, false));
        if (subtitle != null && !subtitle.isEmpty())
        {
            TextView sub = text(c, subtitle, phone ? 11.5f : 12f, p.tertiary, false);
            sub.setPadding(0, dp(c, 3), 0, 0);
            left.addView(sub);
        }
        if (stackMulti)
        {
            r.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            HorizontalScrollView hsv = new HorizontalScrollView(c);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setFillViewport(true);
            hsv.addView(rightAccessory, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(c, 9);
            r.addView(hsv, hlp);
        }
        else if (stackLongBtn)
        {
            r.addView(left, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dp(c, 8);
            r.addView(rightAccessory, blp);
        }
        else
        {
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            llp.rightMargin = dp(c, 12);
            r.addView(left, llp);

            if (rightAccessory != null)
            {
                r.addView(rightAccessory);
            }
        }
        return r;
    }

    /** Custom-drawn Apple iOS capsule toggle switch (48x28dp, smooth spring-sliding white thumb). */
    static View appleSwitch(final Context c, final Palette p, final boolean checked, final Runnable onToggle)
    {
        final int w = dp(c, 48), h = dp(c, 28), pad = dp(c, 2), thumb = h - pad * 2;
        final int travel = w - thumb - pad * 2;
        final FrameLayout track = new FrameLayout(c);
        track.setBackground(roundRect(c, checked ? p.green : p.inputBg, 0, 14f));
        track.setLayoutParams(new ViewGroup.LayoutParams(w, h));
        track.setClickable(true);
        track.setFocusable(true);

        final View knob = new View(c);
        knob.setBackground(roundRect(c, 0xFFFFFFFF, 0, thumb / 2f));
        knob.setElevation(dp(c, 1.5f));
        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(thumb, thumb);
        klp.gravity = Gravity.CENTER_VERTICAL | (checked ? Gravity.END : Gravity.START);
        klp.setMargins(pad, pad, pad, pad);
        track.addView(knob, klp);

        track.setOnClickListener(new View.OnClickListener()
        {
            @Override public void onClick(View v)
            {
                boolean next = !checked;
                track.setBackground(roundRect(c, next ? p.green : p.inputBg, 0, 14f));
                knob.animate().cancel();
                onToggle.run();
            }
        });
        attachPressMotion(track);
        return track;
    }

    /**
     * RimWorld-style vector protection badge (crimson circle + bold black '!' + bright green checkmark
     * at upper-right, modeled on RimWorld's iconic red/green guard toggle icon).
     */
    static View rimworldGuardIcon(Context c, float sizeDp)
    {
        final int px = dp(c, sizeDp);
        View icon = new View(c)
        {
            private final Paint circleFill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint circleStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint exclPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint checkOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint checkFill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path checkPath = new Path();

            {
                circleFill.setStyle(Paint.Style.FILL);
                circleFill.setColor(0xFFE01E1E);

                circleStroke.setStyle(Paint.Style.STROKE);
                circleStroke.setColor(0xFF3A0909);

                exclPaint.setStyle(Paint.Style.FILL);
                exclPaint.setColor(0xFF0E1014);

                checkOutline.setStyle(Paint.Style.STROKE);
                checkOutline.setStrokeCap(Paint.Cap.ROUND);
                checkOutline.setStrokeJoin(Paint.Join.ROUND);
                checkOutline.setColor(0xFF0A2B0E);

                checkFill.setStyle(Paint.Style.STROKE);
                checkFill.setStrokeCap(Paint.Cap.ROUND);
                checkFill.setStrokeJoin(Paint.Join.ROUND);
                checkFill.setColor(0xFF28E028);
            }

            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                setMeasuredDimension(px, px);
            }

            @Override protected void onDraw(Canvas canvas)
            {
                float w = getWidth();
                float h = getHeight();
                if (w <= 0f || h <= 0f) return;

                // Red circle shifted slightly bottom-left so green check sits crisply at upper-right
                float cx = w * 0.44f;
                float cy = h * 0.54f;
                float r = Math.min(w, h) * 0.39f;

                canvas.drawCircle(cx, cy, r, circleFill);
                circleStroke.setStrokeWidth(Math.max(1f, w * 0.055f));
                canvas.drawCircle(cx, cy, r, circleStroke);

                // Bold black '!' centered inside the red circle
                float barW = r * 0.34f;
                float topY = cy - r * 0.56f;
                float botY = cy + r * 0.08f;
                canvas.drawRoundRect(cx - barW * 0.5f, topY, cx + barW * 0.5f, botY, barW * 0.45f, barW * 0.45f, exclPaint);
                canvas.drawCircle(cx, cy + r * 0.43f, r * 0.19f, exclPaint);

                // Bright green RimWorld checkmark at upper-right with crisp dark outline
                checkPath.reset();
                checkPath.moveTo(w * 0.47f, h * 0.31f);
                checkPath.lineTo(w * 0.62f, h * 0.47f);
                checkPath.lineTo(w * 0.91f, h * 0.13f);
                checkOutline.setStrokeWidth(Math.max(2.4f, w * 0.17f));
                canvas.drawPath(checkPath, checkOutline);
                checkFill.setStrokeWidth(Math.max(1.5f, w * 0.105f));
                canvas.drawPath(checkPath, checkFill);
            }
        };
        icon.setLayoutParams(new ViewGroup.LayoutParams(px, px));
        return icon;
    }

    interface SegmentListener { void onSelect(String value); }

    /** Authentic Apple Segmented Control (rounded track + crisp elevated active thumb + tactile bounce). */
    static LinearLayout segmentedControl(Context c, Palette p, String[] labels, final String[] values, final String current, final SegmentListener listener)
    {
        return segmentedControl(c, p, labels, values, current, false, null, listener);
    }

    /** Equal-width or natural-width Apple Segmented Control overload for full-width phone strips and compact sheets. */
    static LinearLayout segmentedControl(Context c, Palette p, String[] labels, final String[] values, final String current, boolean equalWidth, final SegmentListener listener)
    {
        return segmentedControl(c, p, labels, values, current, equalWidth, null, listener);
    }

    /** Segmented Control overload with per-segment blocked markers (renders RimWorld guard icon on forbidden options). */
    static LinearLayout segmentedControl(Context c, Palette p, String[] labels, final String[] values, final String current, boolean equalWidth, boolean[] blocked, final SegmentListener listener)
    {
        boolean phone = isPhone(c);
        LinearLayout track = new LinearLayout(c);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(roundRect(c, p.inputBg, p.ba ? p.cardBorder : 0, p.ba ? 10f : 14f));
        int pad = dp(c, 3f);
        track.setPadding(pad, pad, pad, pad);
        if (equalWidth)
        {
            track.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        float textSp;
        int hPad;
        if (equalWidth && phone)
        {
            if (labels.length >= 5) { textSp = 10.5f; hPad = dp(c, 3); }
            else if (labels.length == 4) { textSp = 11.2f; hPad = dp(c, 4); }
            else { textSp = 12f; hPad = dp(c, 6); }
        }
        else
        {
            textSp = 12.5f;
            hPad = equalWidth ? dp(c, 10) : dp(c, 12);
        }
        int vPad = equalWidth ? dp(c, phone ? 7 : 6) : dp(c, 6);
        boolean isNarrow5 = equalWidth && phone && labels.length >= 5;

        for (int i = 0; i < labels.length; i++)
        {
            final String val = values[i];
            boolean sel = val.equals(current);
            boolean isBlocked = blocked != null && i < blocked.length && blocked[i];
            View segView;
            if (!isBlocked)
            {
                final TextView seg = text(c, labels[i], textSp, sel ? p.label : p.secondary, sel);
                seg.setGravity(Gravity.CENTER);
                seg.setPadding(hPad, vPad, hPad, vPad);
                if (equalWidth)
                {
                    seg.setSingleLine(true);
                    seg.setEllipsize(TextUtils.TruncateAt.END);
                }
                if (sel)
                {
                    seg.setBackground(roundRect(c, p.segThumb, p.ba ? (p.dark ? p.cardBorder : 0xFFB8D4EA) : 0, p.ba ? 8f : 11f));
                    seg.setElevation(dp(c, 1.2f));
                }
                seg.setClickable(true);
                seg.setFocusable(true);
                attachPressMotion(seg);
                seg.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (val != null && !val.equals(current))
                        {
                            listener.onSelect(val);
                        }
                    }
                });
                segView = seg;
            }
            else
            {
                LinearLayout segBox = new LinearLayout(c);
                segBox.setOrientation(LinearLayout.HORIZONTAL);
                segBox.setGravity(Gravity.CENTER);
                int boxHPad = isNarrow5 ? dp(c, 2) : hPad;
                segBox.setPadding(boxHPad, vPad, boxHPad, vPad);
                float icDp = (labels.length >= 5 && phone) ? 11f : 13f;
                int icPx = dp(c, icDp);
                View ic = rimworldGuardIcon(c, icDp);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(icPx, icPx);
                ilp.rightMargin = dp(c, 3f);
                segBox.addView(ic, ilp);

                TextView lbl = text(c, labels[i], textSp, p.tertiary, false);
                lbl.setSingleLine(true);
                lbl.setEllipsize(TextUtils.TruncateAt.END);
                lbl.setAlpha(0.72f);
                segBox.addView(lbl);

                if (sel)
                {
                    segBox.setBackground(roundRect(c, p.segThumb, p.ba ? (p.dark ? p.cardBorder : 0xFFB8D4EA) : 0, p.ba ? 8f : 11f));
                    segBox.setElevation(dp(c, 1.2f));
                }
                segBox.setClickable(true);
                segBox.setFocusable(true);
                attachPressMotion(segBox);
                segBox.setOnClickListener(new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        if (val != null)
                        {
                            listener.onSelect(val);
                        }
                    }
                });
                segView = segBox;
            }
            if (equalWidth)
            {
                track.addView(segView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            else
            {
                track.addView(segView);
            }
        }
        return track;
    }

    static void attachPressMotion(final View v)
    {
        v.setOnTouchListener(new View.OnTouchListener()
        {
            @Override public boolean onTouch(View view, android.view.MotionEvent ev)
            {
                int act = ev.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_DOWN)
                {
                    view.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90L)
                        .setInterpolator(new android.view.animation.PathInterpolator(0.3f, 0f, 0.2f, 1f)).start();
                }
                else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL)
                {
                    // Tactile release: quick follow-through with a restrained settle
                    view.animate().scaleX(1f).scaleY(1f).setDuration(280L)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f)).start();
                }
                return false;
            }
        });
    }

    static void animateSheetEnter(View sheet)
    {
        sheet.setAlpha(0f);
        sheet.setScaleX(0.93f);
        sheet.setScaleY(0.93f);
        sheet.setTranslationY(dp(sheet.getContext(), 18f));
        sheet.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(240L)
            .setInterpolator(new android.view.animation.PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
    }

    /** Subtle breathing glow pulse for live status dots (running game / active background task). */
    static void attachBreathPulse(final View dot)
    {
        if (dot == null) return;
        Object old = dot.getTag(0x70170001);
        if (old instanceof android.animation.AnimatorSet && ((android.animation.AnimatorSet) old).isRunning()) return;
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofFloat(dot, "alpha", 1f, 0.34f);
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        android.animation.ObjectAnimator sx = android.animation.ObjectAnimator.ofFloat(dot, "scaleX", 1f, 1.28f);
        sx.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        sx.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        android.animation.ObjectAnimator sy = android.animation.ObjectAnimator.ofFloat(dot, "scaleY", 1f, 1.28f);
        sy.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        sy.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        android.animation.AnimatorSet set = new android.animation.AnimatorSet();
        set.playTogether(a, sx, sy);
        set.setDuration(920L);
        set.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        dot.setTag(0x70170001, set);
        set.start();
    }

    static void stopBreathPulse(final View dot)
    {
        if (dot == null) return;
        Object old = dot.getTag(0x70170001);
        if (old instanceof android.animation.AnimatorSet)
        {
            ((android.animation.AnimatorSet) old).cancel();
            dot.setTag(0x70170001, null);
        }
        dot.setAlpha(1f);
        dot.setScaleX(1f);
        dot.setScaleY(1f);
    }

    /** Smoothly interpolates ProgressBar values rather than jumping abruptly. */
    static void animateProgress(ProgressBar pb, int target)
    {
        if (pb == null) return;
        int clamped = Math.max(0, Math.min(pb.getMax(), target));
        int cur = pb.getProgress();
        if (cur == clamped) return;
        Object old = pb.getTag(0x70170002);
        if (old instanceof android.animation.ObjectAnimator)
        {
            ((android.animation.ObjectAnimator) old).cancel();
        }
        android.animation.ObjectAnimator anim = android.animation.ObjectAnimator.ofInt(pb, "progress", cur, clamped);
        anim.setDuration(220L);
        anim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        pb.setTag(0x70170002, anim);
        anim.start();
    }

    /** Crisp tactile spring pop for badges, counters, and completion feedback. */
    static void popBadge(View v)
    {
        if (v == null) return;
        v.animate().cancel();
        v.setScaleX(0.84f);
        v.setScaleY(0.84f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(280L)
            .setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
    }

    /** Directional slide + fade choreography for modal step transitions and sub-views. */
    static void animateViewSlideIn(View v, int dir)
    {
        if (v == null) return;
        v.animate().cancel();
        float shift = dp(v.getContext(), 32f) * (dir == 0 ? 1 : dir);
        v.setAlpha(0f);
        v.setTranslationX(shift);
        v.animate().alpha(1f).translationX(0f).setDuration(260L)
            .setInterpolator(new android.view.animation.PathInterpolator(0.16f, 1f, 0.3f, 1f)).start();
    }

    static void flashInputHighlight(final View v, final Context c, final Palette p)
    {
        v.setBackground(roundRect(c, p.accentTint, p.accent, 12f));
        v.setAlpha(0.75f);
        v.animate().alpha(1f).setDuration(240L).start();
        v.postDelayed(new Runnable()
        {
            @Override public void run()
            {
                v.setBackground(roundRect(c, p.inputBg, 0, 12f));
            }
        }, 620L);
    }

    static TextView primaryButton(Context c, Palette p, String label, View.OnClickListener onClick)
    {
        TextView b = text(c, label, 13.5f, p.primaryInk, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(p.ba
            ? baSkewTapBg(c, p.primaryBg, p.primaryPressed, p.dark ? 0x66FF8FA3 : 0xFF2D4C72)
            : tapBg(c, p.primaryBg, p.primaryPressed, 0, 99f));
        b.setPadding(dp(c, p.ba ? 20 : 18), dp(c, 9.5f), dp(c, p.ba ? 20 : 18), dp(c, 9.5f));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        attachPressMotion(b);
        return b;
    }

    static TextView tintedButton(Context c, Palette p, String label, View.OnClickListener onClick)
    {
        TextView b = text(c, label, 13f, p.accent, true);
        b.setGravity(Gravity.CENTER);
        int rimCol = p.dark ? ((p.accent & 0x00FFFFFF) | 0x44000000) : p.cardBorder;
        b.setBackground(p.ba
            ? tapBg(c, p.accentTint, p.inputBg, p.dark ? rimCol : 0xFF9ACDF2, 8f)
            : tapBg(c, p.accentTint, p.inputBg, rimCol, 99f));
        b.setPadding(dp(c, 15), dp(c, 8.5f), dp(c, 15), dp(c, 8.5f));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        attachPressMotion(b);
        return b;
    }

    static TextView neutralButton(Context c, Palette p, String label, View.OnClickListener onClick)
    {
        TextView b = text(c, label, 13f, p.label, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(p.ba
            ? tapBg(c, p.dark ? p.inputBg : 0xFFFFFFFF, p.rowPressed, p.cardBorder, 8f)
            : tapBg(c, p.inputBg, p.separator, 0, 99f));
        b.setPadding(dp(c, 14), dp(c, 8.5f), dp(c, 14), dp(c, 8.5f));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        attachPressMotion(b);
        return b;
    }

    static TextView destructiveButton(Context c, Palette p, String label, View.OnClickListener onClick)
    {
        TextView b = text(c, label, 13f, p.red, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(p.ba
            ? tapBg(c, p.redTint, p.inputBg, (p.red & 0x00FFFFFF) | 0x55000000, 8f)
            : tapBg(c, p.redTint, p.inputBg, 0, 99f));
        b.setPadding(dp(c, 14), dp(c, 8.5f), dp(c, 14), dp(c, 8.5f));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(onClick);
        attachPressMotion(b);
        return b;
    }

    static TextView tag(Context c, String s, int bg, int fg)
    {
        TextView tv = text(c, s, 11.5f, fg, true);
        tv.setBackground(roundRect(c, bg, 0, 12f));
        tv.setPadding(dp(c, 9), dp(c, 3.5f), dp(c, 9), dp(c, 3.5f));
        return tv;
    }

    static EditText input(Context c, Palette p, String hint, String value, boolean secret)
    {
        EditText et = new EditText(c);
        et.setHint(hint);
        et.setHintTextColor(p.tertiary);
        et.setText(value != null ? value : "");
        et.setTextColor(p.label);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        et.setTypeface(FONT_REGULAR);
        et.setSingleLine(true);
        if (secret)
        {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        et.setBackground(roundRect(c, p.inputBg, 0, 12f));
        et.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
        return et;
    }

    /** Multi-segment proportional storage bar (macOS/iPadOS style rounded capsule). */
    static LinearLayout storageBar(Context c, Palette p, long[] values, int[] colors)
    {
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(roundRect(c, p.inputBg, 0, 6f));
        int pad = dp(c, 2);
        bar.setPadding(pad, pad, pad, pad);
        bar.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 12)));

        long sum = 0L;
        for (long v : values) if (v > 0) sum += v;
        if (sum <= 0L) return bar;

        boolean first = true;
        for (int i = 0; i < values.length; i++)
        {
            if (values[i] <= 0L) continue;
            float w = Math.max(0.025f, (float) values[i] / (float) sum);
            View seg = new View(c);
            seg.setBackground(roundRect(c, colors[i], 0, 4f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w);
            if (!first) lp.leftMargin = dp(c, 2);
            first = false;
            bar.addView(seg, lp);
        }
        return bar;
    }

    /** Crisp fixed-width mono file extension / DIR badge for the built-in Directory Explorer. */
    static TextView extBadge(Context c, Palette p, String ext, boolean isDir)
    {
        int bg, fg;
        if (isDir)
        {
            bg = p.accentTint;
            fg = p.accent;
        }
        else if ("RWS".equalsIgnoreCase(ext))
        {
            bg = p.greenTint;
            fg = p.green;
        }
        else if ("XML".equalsIgnoreCase(ext) || "JSON".equalsIgnoreCase(ext) || "RML".equalsIgnoreCase(ext))
        {
            bg = p.orangeTint;
            fg = p.orange;
        }
        else if ("PNG".equalsIgnoreCase(ext) || "JPG".equalsIgnoreCase(ext) || "WEBP".equalsIgnoreCase(ext))
        {
            bg = p.dark ? 0x26A855F7 : 0x1A9333EA;
            fg = p.dark ? 0xFFC084FC : 0xFF7E22CE;
        }
        else
        {
            bg = p.inputBg;
            fg = p.secondary;
        }
        TextView tv = text(c, ext, 10f, fg, true);
        tv.setTypeface(FONT_MONO);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(roundRect(c, bg, 0, 7f));
        tv.setMinWidth(dp(c, 42));
        tv.setPadding(dp(c, 6), dp(c, 4), dp(c, 6), dp(c, 4));
        return tv;
    }

    static LinearLayout metricCard(Context c, Palette p, String label, String value, String sub, int valueColor)
    {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(c, p.card, p.dark ? p.separator : 0, 14f));
        if (!p.dark) box.setElevation(dp(c, 0.5f));
        box.setPadding(dp(c, 15), dp(c, 13), dp(c, 15), dp(c, 13));

        box.addView(text(c, label, 12f, p.secondary, true));
        TextView val = text(c, value, 19f, valueColor != 0 ? valueColor : p.label, true);
        val.setPadding(0, dp(c, 6), 0, dp(c, 4));
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(val);

        TextView subTv = text(c, sub, 11.5f, p.tertiary, false);
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(subTv);
        return box;
    }

    static LinearLayout row(Context c)
    {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    static View hGap(Context c, float dpVal)
    {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, dpVal), 1));
        return v;
    }

    static View vGap(Context c, float dpVal)
    {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dpVal)));
        return v;
    }

    static View flexSpacer(Context c)
    {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 0, 1f));
        return v;
    }

    static ProgressBar progressBar(Context c)
    {
        ProgressBar pb = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 5));
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 4);
        pb.setLayoutParams(lp);
        return pb;
    }

    static ScrollView logPanel(Context c, Palette p, TextView outTextView, int maxHeightDp)
    {
        ScrollView sv = new ScrollView(c);
        sv.setBackground(roundRect(c, p.dark ? 0xFF100F0D : 0xFFF3F0EA, p.separator, 10f));
        sv.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, maxHeightDp));
        lp.topMargin = dp(c, 10);
        sv.setLayoutParams(lp);
        outTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        outTextView.setTextColor(p.secondary);
        outTextView.setTypeface(FONT_REGULAR);
        outTextView.setLineSpacing(dp(c, 3), 1f);
        sv.addView(outTextView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    // ---- Unified Apple-Style Sheet Dialog (replaces ugly native AlertDialogs everywhere!) ----

    static Palette currentPalette(Context c)
    {
        android.content.SharedPreferences sp = c.getSharedPreferences("port17_launcher", Context.MODE_PRIVATE);
        boolean dark = ThemeMode.read(sp);
        String style = sp.getString("ui_style", "default");
        return new Palette(dark, style);
    }

    static boolean isGeminiTheme(Context c)
    {
        return "gemini".equals(c.getSharedPreferences("port17_launcher", Context.MODE_PRIVATE).getString("ui_style", "default"));
    }

    static boolean isBaTheme(Context c)
    {
        return "ba".equals(c.getSharedPreferences("port17_launcher", Context.MODE_PRIVATE).getString("ui_style", "default"));
    }

    static android.graphics.Bitmap loadThemeAssetBitmap(Context c, String assetName, int maxSidePx)
    {
        if (c == null || assetName == null || assetName.isEmpty()) return null;
        String path = "theme/" + assetName;
        java.io.InputStream is1 = null;
        java.io.InputStream is2 = null;
        try
        {
            is1 = c.getAssets().open(path);
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeStream(is1, null, o);
            try { is1.close(); } catch (Throwable ignored) {}
            is1 = null;

            int maxSide = Math.max(o.outWidth, o.outHeight);
            int sample = 1;
            int cap = Math.max(64, maxSidePx);
            while (maxSide / (sample * 2) >= cap) sample *= 2;

            is2 = c.getAssets().open(path);
            android.graphics.BitmapFactory.Options dec = new android.graphics.BitmapFactory.Options();
            dec.inSampleSize = sample;
            dec.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            return android.graphics.BitmapFactory.decodeStream(is2, null, dec);
        }
        catch (Throwable ignored)
        {
            return null;
        }
        finally
        {
            if (is1 != null) { try { is1.close(); } catch (Throwable ignored) {} }
            if (is2 != null) { try { is2.close(); } catch (Throwable ignored) {} }
        }
    }

    static Dialog showAppleDialog(
        final Context c,
        String title,
        String message,
        View customBody,
        String primaryLabel,
        boolean primaryDestructive,
        final Runnable onPrimary,
        String cancelLabel,
        final Runnable onDismiss)
    {
        final Palette p = currentPalette(c);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(c, p.card | 0xff000000, p.dark ? p.separator : 0, 18f));
        int hPad = dp(c, screenWidthDp(c) < 460f ? 16 : 22);
        sheet.setPadding(hPad, dp(c, 18), hPad, dp(c, 16));

        TextView titleTv = text(c, title, 17f, p.label, true);
        sheet.addView(titleTv);

        boolean hasMessage = message != null && !message.isEmpty();
        if (hasMessage || customBody != null)
        {
            final int maxBodyH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.54f);
            ScrollView sv = new ScrollView(c)
            {
                @Override protected void onMeasure(int wSpec, int hSpec)
                {
                    super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxBodyH, MeasureSpec.AT_MOST));
                }
            };
            sv.setVerticalScrollBarEnabled(false);
            LinearLayout contentCol = new LinearLayout(c);
            contentCol.setOrientation(LinearLayout.VERTICAL);
            if (hasMessage)
            {
                TextView msgTv = text(c, message, 13.5f, p.secondary, false);
                msgTv.setLineSpacing(dp(c, 3), 1f);
                msgTv.setPadding(0, dp(c, 10), 0, 0);
                contentCol.addView(msgTv);
            }
            if (customBody != null)
            {
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = dp(c, 12);
                contentCol.addView(customBody, blp);
            }
            sv.addView(contentCol, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sheet.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        LinearLayout btns = row(c);
        btns.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams btnBarLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnBarLp.topMargin = dp(c, 16);

        if (cancelLabel != null && !cancelLabel.isEmpty())
        {
            TextView cancelBtn = neutralButton(c, p, cancelLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { dlg.dismiss(); }
            });
            btns.addView(cancelBtn);
            if (primaryLabel != null && !primaryLabel.isEmpty())
            {
                btns.addView(hGap(c, 10));
            }
        }
        if (primaryLabel != null && !primaryLabel.isEmpty())
        {
            View.OnClickListener click = new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    dlg.dismiss();
                    if (onPrimary != null) onPrimary.run();
                }
            };
            TextView okBtn = primaryDestructive
                ? destructiveButton(c, p, primaryLabel, click)
                : primaryButton(c, p, primaryLabel, click);
            btns.addView(okBtn);
        }
        sheet.addView(wrapDialogButtons(c, btns), btnBarLp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = dialogWidthPx(c, 420);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.42f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        if (onDismiss != null)
        {
            dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener()
            {
                @Override public void onDismiss(android.content.DialogInterface d) { onDismiss.run(); }
            });
        }
        dlg.show();
        animateSheetEnter(sheet);
        return dlg;
    }

    /** Apple-style non-cancelable 3-action sheet (used by MainActivity game import / reimport). */
    static Dialog showAppleThreeChoiceDialog(
        final Context c,
        String title,
        CharSequence message,
        String primaryLabel, final Runnable onPrimary,
        String secondaryLabel, final Runnable onSecondary,
        String cancelLabel, final Runnable onCancel)
    {
        final Palette p = currentPalette(c);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(false);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(c, p.card | 0xff000000, p.dark ? p.separator : 0, 18f));
        sheet.setPadding(dp(c, 22), dp(c, 20), dp(c, 22), dp(c, 18));

        sheet.addView(text(c, title, 17f, p.label, true));

        if (message != null && message.length() > 0)
        {
            final int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.48f);
            ScrollView sv = new ScrollView(c)
            {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec)
                {
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
                }
            };
            TextView msgTv = text(c, "", 13.5f, p.secondary, false);
            msgTv.setText(message);
            msgTv.setLineSpacing(dp(c, 3), 1f);
            msgTv.setLinkTextColor(p.accent);
            msgTv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            sv.addView(msgTv);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(c, 10);
            sheet.addView(sv, slp);
        }

        LinearLayout btns = row(c);
        btns.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams btnBarLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnBarLp.topMargin = dp(c, 18);

        if (cancelLabel != null)
        {
            btns.addView(neutralButton(c, p, cancelLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { dlg.dismiss(); if (onCancel != null) onCancel.run(); }
            }));
            btns.addView(hGap(c, 8));
        }
        if (secondaryLabel != null)
        {
            btns.addView(tintedButton(c, p, secondaryLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { dlg.dismiss(); if (onSecondary != null) onSecondary.run(); }
            }));
            btns.addView(hGap(c, 8));
        }
        if (primaryLabel != null)
        {
            btns.addView(primaryButton(c, p, primaryLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { dlg.dismiss(); if (onPrimary != null) onPrimary.run(); }
            }));
        }
        sheet.addView(wrapDialogButtons(c, btns), btnBarLp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = dialogWidthPx(c, 480);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        animateSheetEnter(sheet);
        return dlg;
    }

    /** Apple-style non-cancelable busy / progress dialog whose message updates smoothly. */
    static final class BusySheet
    {
        final Dialog dialog;
        final TextView messageView;

        BusySheet(Context c, String title, String message)
        {
            Palette p = currentPalette(c);
            dialog = new Dialog(c);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(false);

            LinearLayout sheet = new LinearLayout(c);
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.setBackground(roundRect(c, p.card | 0xff000000, p.dark ? p.separator : 0, 18f));
            sheet.setPadding(dp(c, 22), dp(c, 20), dp(c, 22), dp(c, 20));

            LinearLayout top = row(c);
            ProgressBar spin = new ProgressBar(c);
            top.addView(spin, new LinearLayout.LayoutParams(dp(c, 24), dp(c, 24)));
            top.addView(hGap(c, 12));
            top.addView(text(c, title, 16f, p.label, true));
            sheet.addView(top);

            messageView = text(c, message, 13.5f, p.secondary, false);
            messageView.setLineSpacing(dp(c, 3), 1f);
            messageView.setPadding(0, dp(c, 12), 0, 0);
            sheet.addView(messageView);

            dialog.setContentView(sheet);
            Window w = dialog.getWindow();
            if (w != null)
            {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = w.getAttributes();
                int screenW = c.getResources().getDisplayMetrics().widthPixels;
                lp.width = Math.min(dp(c, 400), (int) (screenW * 0.84f));
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.dimAmount = 0.42f;
                w.setAttributes(lp);
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            }
            dialog.show();
            animateSheetEnter(sheet);
        }

        void setMessage(String text)
        {
            messageView.setText(text);
        }
    }

    /** Crisp Apple-style rounded horizontal progress bar (0..100). */
    static ProgressBar appleProgressBar(Context c, Palette p)
    {
        return styledProgressBar(c, p, p.accent, 4f, 7f, 10f, 6f);
    }

    /** Ultra-slim flush progress strip embedded in the top-right header task capsule. */
    static ProgressBar miniTaskProgressBar(Context c, Palette p, int fillColor)
    {
        return styledProgressBar(c, p, fillColor, 0f, 3f, 0f, 0f);
    }

    private static ProgressBar styledProgressBar(Context c, Palette p, int fillColor, float cornerDp, float heightDp, float topMarginDp, float bottomMarginDp)
    {
        ProgressBar pb = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        setProgressBarFillColor(c, p, pb, fillColor, cornerDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, heightDp));
        if (topMarginDp > 0f) lp.topMargin = dp(c, topMarginDp);
        if (bottomMarginDp > 0f) lp.bottomMargin = dp(c, bottomMarginDp);
        pb.setLayoutParams(lp);
        return pb;
    }

    static void setProgressBarFillColor(Context c, Palette p, ProgressBar pb, int fillColor, float cornerDp)
    {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(p.inputBg);
        bg.setCornerRadius(dp(c, cornerDp));
        GradientDrawable fg = new GradientDrawable();
        fg.setColor(fillColor);
        fg.setCornerRadius(dp(c, cornerDp));
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(fg, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] { bg, clip });
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        pb.setProgressDrawable(layers);
        if (android.os.Build.VERSION.SDK_INT >= 21)
        {
            pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(fillColor));
        }
    }

    /**
     * Unified Apple Live Progress Sheet (0-100% determinate bar + live status + optional details + Background / Cancel -> Done).
     * Used across Mod Precheck, Duplicate Scan, Offline ModPrep, Game Import, Save Import, Texture & AI tasks.
     */
    static final class ProgressSheet
    {
        final Context ctx;
        final Palette pal;
        final Dialog dialog;
        final TextView titleView;
        final TextView percentView;
        final ProgressBar bar;
        final TextView statusView;
        final ScrollView detailWrap;
        final TextView detailView;
        final LinearLayout footerBar;
        final StringBuilder detailBuf = new StringBuilder();
        private boolean finished = false;

        ProgressSheet(Context c, String title, String initialStatus, final Runnable onCancel)
        {
            this(c, title, initialStatus, onCancel, null);
        }

        ProgressSheet(Context c, String title, String initialStatus, final Runnable onCancel, final Runnable onBackground)
        {
            this.ctx = c;
            this.pal = currentPalette(c);
            dialog = new Dialog(c);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            dialog.setCancelable(onBackground != null);

            LinearLayout sheet = new LinearLayout(c);
            sheet.setOrientation(LinearLayout.VERTICAL);
            sheet.setBackground(roundRect(c, pal.card, pal.dark ? pal.separator : 0, 20f));
            sheet.setPadding(dp(c, 22), dp(c, 20), dp(c, 22), dp(c, 18));

            LinearLayout top = row(c);
            titleView = text(c, title, 17f, pal.label, true);
            top.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            percentView = text(c, "0%", 14f, pal.accent, true);
            top.addView(percentView);
            sheet.addView(top);

            bar = appleProgressBar(c, pal);
            sheet.addView(bar);

            statusView = text(c, initialStatus != null ? initialStatus : "", 13f, pal.secondary, false);
            statusView.setLineSpacing(dp(c, 2.5f), 1f);
            statusView.setPadding(0, dp(c, 2), 0, 0);
            sheet.addView(statusView);

            detailView = new TextView(c);
            detailWrap = logPanel(c, pal, detailView, 115);
            detailWrap.setVisibility(View.GONE);
            sheet.addView(detailWrap);

            footerBar = row(c);
            footerBar.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = dp(c, 16);
            if (onBackground != null)
            {
                footerBar.addView(neutralButton(c, pal, "后台运行", new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        dismiss();
                        onBackground.run();
                    }
                }));
            }
            if (onCancel != null)
            {
                if (onBackground != null) footerBar.addView(hGap(c, 8));
                footerBar.addView(destructiveButton(c, pal, "停止", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { onCancel.run(); }
                }));
            }
            sheet.addView(footerBar, flp);

            dialog.setContentView(sheet);
            Window w = dialog.getWindow();
            if (w != null)
            {
                w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                WindowManager.LayoutParams lp = w.getAttributes();
                int screenW = c.getResources().getDisplayMetrics().widthPixels;
                lp.width = Math.min(dp(c, 480), (int) (screenW * 0.88f));
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.dimAmount = 0.42f;
                w.setAttributes(lp);
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            }
            dialog.show();
            animateSheetEnter(sheet);
        }

        void update(int percent, String status)
        {
            if (finished) return;
            int clamped = Math.max(0, Math.min(100, percent));
            animateProgress(bar, clamped);
            percentView.setText(clamped + "%");
            if (status != null && !status.isEmpty()) statusView.setText(status);
        }

        void appendDetail(String line)
        {
            if (line == null || line.isEmpty()) return;
            if (detailBuf.length() > 6000) detailBuf.delete(0, detailBuf.length() - 3000);
            if (detailBuf.length() > 0) detailBuf.append('\n');
            detailBuf.append(line);
            detailWrap.setVisibility(View.VISIBLE);
            detailView.setText(detailBuf.toString());
            detailWrap.post(new Runnable()
            {
                @Override public void run() { detailWrap.fullScroll(View.FOCUS_DOWN); }
            });
        }

        void finish(String doneTitle, String summary, String extraActionLabel, final Runnable onExtraAction)
        {
            finished = true;
            if (doneTitle != null && !doneTitle.isEmpty()) titleView.setText(doneTitle);
            animateProgress(bar, 100);
            percentView.setText("100%");
            percentView.setTextColor(pal.green);
            popBadge(percentView);
            if (summary != null && !summary.isEmpty()) statusView.setText(summary);

            dialog.setCancelable(true);
            footerBar.removeAllViews();
            if (extraActionLabel != null && !extraActionLabel.isEmpty() && onExtraAction != null)
            {
                footerBar.addView(neutralButton(ctx, pal, "关闭", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { dismiss(); }
                }));
                footerBar.addView(hGap(ctx, 10));
                footerBar.addView(primaryButton(ctx, pal, extraActionLabel, new View.OnClickListener()
                {
                    @Override public void onClick(View v)
                    {
                        dismiss();
                        onExtraAction.run();
                    }
                }));
            }
            else
            {
                footerBar.addView(primaryButton(ctx, pal, "完成", new View.OnClickListener()
                {
                    @Override public void onClick(View v) { dismiss(); }
                }));
            }
        }

        void fail(String errorSummary)
        {
            finished = true;
            percentView.setText("失败");
            percentView.setTextColor(pal.red);
            if (errorSummary != null) statusView.setText(errorSummary);
            dialog.setCancelable(true);
            footerBar.removeAllViews();
            footerBar.addView(neutralButton(ctx, pal, "关闭", new View.OnClickListener()
            {
                @Override public void onClick(View v) { dismiss(); }
            }));
        }

        void dismiss()
        {
            try { if (dialog.isShowing()) dialog.dismiss(); } catch (Throwable ignored) {}
        }
    }

    /** Clean scrollable Apple modal sheet for long text (Open Source Notice, License texts, etc.). */
    static Dialog showAppleScrollDialog(
        final Context c,
        String title,
        String bodyText,
        String secondaryLabel, final Runnable onSecondary,
        String closeLabel)
    {
        final Palette p = currentPalette(c);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(c, p.card | 0xff000000, p.dark ? p.separator : 0, 20f));
        sheet.setPadding(dp(c, 22), dp(c, 20), dp(c, 22), dp(c, 18));

        sheet.addView(text(c, title, 17f, p.label, true));

        final int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.58f);
        ScrollView sv = new ScrollView(c)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        sv.setBackground(roundRect(c, p.dark ? 0xFF100F0D : 0xFFF3F0EA, p.separator, 12f));
        sv.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        TextView tv = text(c, bodyText, 12.5f, p.secondary, false);
        tv.setLineSpacing(dp(c, 3.5f), 1f);
        sv.addView(tv, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(c, 12);
        sheet.addView(sv, slp);

        LinearLayout btns = row(c);
        btns.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(c, 16);
        if (secondaryLabel != null && !secondaryLabel.isEmpty() && onSecondary != null)
        {
            btns.addView(tintedButton(c, p, secondaryLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { dlg.dismiss(); onSecondary.run(); }
            }));
            btns.addView(hGap(c, 10));
        }
        btns.addView(primaryButton(c, p, closeLabel != null ? closeLabel : "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        sheet.addView(wrapDialogButtons(c, btns), blp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = dialogWidthPx(c, 540);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.44f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        animateSheetEnter(sheet);
        return dlg;
    }

    interface ChoiceListener { void onPick(int index); }

    /** Clean Apple list-picker sheet (for binding a Modpack to a Game Version or browsing License files). */
    static Dialog showAppleChoiceListDialog(
        final Context c,
        String title,
        String subtitle,
        final List<String> items,
        int selectedIndex,
        final ChoiceListener listener)
    {
        final Palette p = currentPalette(c);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(c, p.card | 0xff000000, p.dark ? p.separator : 0, 20f));
        sheet.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 16));

        sheet.addView(text(c, title, 17f, p.label, true));
        if (subtitle != null && !subtitle.isEmpty())
        {
            TextView sub = text(c, subtitle, 12.5f, p.secondary, false);
            sub.setPadding(0, dp(c, 4), 0, 0);
            sheet.addView(sub);
        }

        final int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.52f);
        ScrollView sv = new ScrollView(c)
        {
            @Override protected void onMeasure(int wSpec, int hSpec)
            {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST));
            }
        };
        LinearLayout listBox = new LinearLayout(c);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setBackground(roundRect(c, p.dark ? 0xFF100F0D : 0xFFF3F0EA, p.separator, 12f));
        for (int i = 0; i < items.size(); i++)
        {
            final int idx = i;
            if (i > 0) listBox.addView(insetDivider(c, p));
            LinearLayout r = row(c);
            r.setBackground(tapBg(c, 0x00000000, p.inputBg, 0, 0f));
            r.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
            r.setClickable(true);
            r.setFocusable(true);
            r.setOnClickListener(new View.OnClickListener()
            {
                @Override public void onClick(View v)
                {
                    dlg.dismiss();
                    if (listener != null) listener.onPick(idx);
                }
            });
            boolean sel = (i == selectedIndex);
            r.addView(text(c, items.get(i), 14f, sel ? p.accent : p.label, sel),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (sel) r.addView(tag(c, "已选", p.accentTint, p.accent));
            else r.addView(text(c, "›", 16f, p.tertiary, false));
            listBox.addView(r);
        }
        sv.addView(listBox);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(c, 12);
        sheet.addView(sv, slp);

        LinearLayout btns = row(c);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(c, 14);
        btns.addView(neutralButton(c, p, "取消", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        sheet.addView(wrapDialogButtons(c, btns), blp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = dialogWidthPx(c, 440);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.42f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        animateSheetEnter(sheet);
        return dlg;
    }

    /** Native frosted dialog to preview mod textures / preview images (.png / .jpg / .webp). */
    static Dialog showImagePreviewDialog(Context c, String title, String subtitle, java.io.File imageFile,
                                         String secondaryLabel, final Runnable onSecondary)
    {
        Palette p = currentPalette(c);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(c, p.card, p.cardBorder, 20f));
        sheet.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 16));

        sheet.addView(text(c, title, 16.5f, p.label, true));
        if (subtitle != null && !subtitle.isEmpty())
        {
            TextView sub = text(c, subtitle, 12f, p.secondary, false);
            sub.setPadding(0, dp(c, 3), 0, 0);
            sheet.addView(sub);
        }

        android.graphics.Bitmap bmp = null;
        String dimInfo = "";
        try
        {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(imageFile.getAbsolutePath(), o);
            dimInfo = o.outWidth + " × " + o.outHeight + " px";
            int maxSide = Math.max(o.outWidth, o.outHeight);
            int sample = 1;
            while (maxSide / sample > 1024) sample *= 2;
            android.graphics.BitmapFactory.Options dec = new android.graphics.BitmapFactory.Options();
            dec.inSampleSize = sample;
            bmp = android.graphics.BitmapFactory.decodeFile(imageFile.getAbsolutePath(), dec);
        }
        catch (Throwable ignored) {}

        android.widget.FrameLayout imgBox = new android.widget.FrameLayout(c);
        imgBox.setBackground(roundRect(c, p.dark ? 0xFF14151A : 0xFFECEEF3, p.cardBorder, 14f));
        int boxPad = dp(c, 12);
        imgBox.setPadding(boxPad, boxPad, boxPad, boxPad);
        if (bmp != null)
        {
            final android.graphics.Bitmap finalBmp = bmp;
            android.widget.ImageView iv = new android.widget.ImageView(c);
            iv.setImageBitmap(finalBmp);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            int maxImgH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.48f);
            iv.setMaxHeight(maxImgH);
            imgBox.addView(iv, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener()
            {
                @Override public void onDismiss(android.content.DialogInterface d)
                {
                    if (!finalBmp.isRecycled()) finalBmp.recycle();
                }
            });
        }
        else
        {
            imgBox.addView(text(c, "无法解码该图片文件", 13f, p.tertiary, false));
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(c, 12);
        sheet.addView(imgBox, ilp);

        if (!dimInfo.isEmpty())
        {
            TextView dTv = text(c, "分辨率：" + dimInfo, 11.5f, p.tertiary, false);
            dTv.setPadding(0, dp(c, 8), 0, 0);
            sheet.addView(dTv);
        }

        LinearLayout btns = row(c);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(c, 14);
        if (secondaryLabel != null && onSecondary != null)
        {
            btns.addView(tintedButton(c, p, secondaryLabel, new View.OnClickListener()
            {
                @Override public void onClick(View v) { onSecondary.run(); }
            }));
            btns.addView(hGap(c, 8));
        }
        btns.addView(primaryButton(c, p, "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        sheet.addView(wrapDialogButtons(c, btns), blp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = dialogWidthPx(c, 520);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        animateSheetEnter(sheet);
        return dlg;
    }

    /** RimCrow-inspired rich Mod Inspector Sheet: banner preview, status chips, dependencies & metadata. */
    static Dialog showModInspectorSheet(
        final Context c,
        final LauncherBackend.ModInspectItem mod,
        final LauncherBackend.ModDetailInfo detail,
        final Runnable onWorkshop,
        final int missingCount,
        final Runnable onMissing,
        final Runnable onSource,
        final Runnable onSourceMissing,
        final String binding,
        final java.util.function.Consumer<Dialog> manageBinding,
        final Runnable onOpenDir,
        final Runnable onViewAbout,
        final Runnable onCopyId,
        final java.util.function.Consumer<Dialog> onHistory)
    {
        Palette p = currentPalette(c);
        final Dialog dlg = new Dialog(c);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(true);

        LinearLayout sheet = new LinearLayout(c);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(roundRect(c, p.card, p.cardBorder, 20f));
        int hPad = dp(c, screenWidthDp(c) < 460f ? 14 : 20);
        sheet.setPadding(hPad, dp(c, 16), hPad, dp(c, 14));

        // Keep the search and footer actions visible even with a tall preview in landscape.
        LinearLayout body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        ScrollView bodyScroll = new ScrollView(c);
        bodyScroll.addView(body);
        sheet.addView(bodyScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 1. Optional Preview.png Header Banner (adaptive height across phone landscape & portrait)
        int screenH = c.getResources().getDisplayMetrics().heightPixels;
        int bannerH = Math.min(dp(c, 138), Math.max(dp(c, 76), (int) (screenH * 0.24f)));
        if (detail != null && detail.previewFile != null && detail.previewFile.isFile())
        {
            android.graphics.Bitmap bmp = null;
            try
            {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(detail.previewFile.getAbsolutePath(), o);
                int maxSide = Math.max(o.outWidth, o.outHeight);
                int sample = 1;
                while (maxSide / sample > 720) sample *= 2;
                android.graphics.BitmapFactory.Options dec = new android.graphics.BitmapFactory.Options();
                dec.inSampleSize = sample;
                bmp = android.graphics.BitmapFactory.decodeFile(detail.previewFile.getAbsolutePath(), dec);
            }
            catch (Throwable ignored) {}
            if (bmp != null)
            {
                final android.graphics.Bitmap finalBmp = bmp;
                FrameLayout bannerWrap = new FrameLayout(c);
                bannerWrap.setBackground(roundRect(c, p.inputBg, p.cardBorder, 14f));
                bannerWrap.setClipToOutline(true);
                android.widget.ImageView iv = new android.widget.ImageView(c);
                iv.setImageBitmap(finalBmp);
                iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                bannerWrap.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bannerH));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bannerH);
                blp.bottomMargin = dp(c, 12);
                body.addView(bannerWrap, blp);
                dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener()
                {
                    @Override public void onDismiss(android.content.DialogInterface d)
                    {
                        if (!finalBmp.isRecycled()) finalBmp.recycle();
                    }
                });
            }
        }

        // 2. Title & Semantic Badges
        body.addView(text(c, mod.name, 18f, p.label, true));
        HorizontalScrollView badgeScroll = new HorizontalScrollView(c);
        badgeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout badges = row(c);
        badges.setPadding(0, dp(c, 8), 0, dp(c, 10));
        if (mod.active)
        {
            badges.addView(tag(c, "已启用 #" + mod.loadOrder, p.greenTint, p.green));
        }
        else
        {
            badges.addView(tag(c, "未启用", p.inputBg, p.secondary));
        }
        badges.addView(hGap(c, 6));
        boolean sup17 = LauncherBackend.modSupports17(mod);
        badges.addView(tag(c, sup17 ? "1.7 兼容" : "旧版声明",
            sup17 ? p.inputBg : p.orangeTint, sup17 ? p.secondary : p.orange));
        badges.addView(hGap(c, 6));
        if (mod.dllCount > 0)
        {
            badges.addView(tag(c, mod.preppedV16 ? ("C# · " + mod.dllCount + " DLL (v16)") : ("待预编译 · " + mod.dllCount + " DLL"),
                mod.preppedV16 ? p.accentTint : p.orangeTint, mod.preppedV16 ? p.accent : p.orange));
        }
        else
        {
            badges.addView(tag(c, "纯 XML / 资源", p.inputBg, p.secondary));
        }
        if (mod.aiFileCount > 0)
        {
            badges.addView(hGap(c, 6));
            badges.addView(tag(c, "AI 汉化 " + mod.aiFileCount, p.accentTint, p.accent));
        }
        else if (mod.hasCnFolder)
        {
            badges.addView(hGap(c, 6));
            badges.addView(tag(c, "内置中文", p.greenTint, p.green));
        }
        badgeScroll.addView(badges);
        body.addView(badgeScroll);
        if (manageBinding!=null) {
            TextView link=text(c,"更新来源    "+binding+"   ›",13,p.accent,true);
            link.setBackground(roundRect(c,p.accentTint,0,10));
            link.setPadding(dp(c,12),dp(c,10),dp(c,12),dp(c,10));
            link.setOnClickListener(v -> manageBinding.accept(dlg));
            body.addView(link,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
            body.addView(vGap(c,8));
        }

        // 3. Structured Metadata & Dependencies Scroll Area
        StringBuilder sb = new StringBuilder();
        sb.append("PackageId：").append(mod.packageId != null && !mod.packageId.isEmpty() ? mod.packageId : "未声明").append('\n');
        sb.append("目录名称：").append(mod.folderName).append('\n');
        if (mod.author != null && !mod.author.isEmpty()) sb.append("作者：").append(mod.author).append('\n');
        if (mod.supportedVersions != null && !mod.supportedVersions.isEmpty()) sb.append("支持版本：").append(mod.supportedVersions).append('\n');
        sb.append("存放路径：").append(LauncherBackend.displayCompactPath(c, new java.io.File(mod.absPath)));

        if (detail != null)
        {
            if (!detail.dependencies.isEmpty())
            {
                sb.append("\n\n【前置依赖】\n• ").append(TextUtils.join("\n• ", detail.dependencies));
            }
            if (!detail.loadAfter.isEmpty())
            {
                sb.append("\n\n【需后加载 loadAfter】\n").append(TextUtils.join("、", detail.loadAfter));
            }
            if (!detail.loadBefore.isEmpty())
            {
                sb.append("\n\n【需先加载 loadBefore】\n").append(TextUtils.join("、", detail.loadBefore));
            }
            if (!detail.incompatibleWith.isEmpty())
            {
                sb.append("\n\n【已知冲突 incompatibleWith】\n").append(TextUtils.join("、", detail.incompatibleWith));
            }
            if (detail.description != null && !detail.description.isEmpty())
            {
                sb.append("\n\n【模组简介】\n").append(detail.description);
            }
        }

        TextView metaTv = text(c, sb.toString(), 12.5f, p.secondary, false);
        metaTv.setLineSpacing(dp(c, 3.5f), 1f);
        metaTv.setBackground(roundRect(c, p.dark ? 0xFF100F0D : 0xFFF3F0EA, p.separator, 12f));
        metaTv.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        body.addView(metaTv);
        if (onWorkshop != null || missingCount > 0)
        {
            for (int i=0;i<2;i++) {
                boolean steam=i==0;
                Runnable find=steam ? onWorkshop : onSource;
                Runnable missing=steam ? onMissing : onSourceMissing;
                LinearLayout actions=row(c);
                actions.setPadding(0,dp(c,i==0 ? 9 : 5),0,0);
                if (find!=null) actions.addView(tintedButton(c,p,steam ? "工坊搜索" : "模组源搜索",
                    v->{ dlg.dismiss(); find.run(); }),new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
                if (missingCount>0) {
                    if (find!=null) actions.addView(hGap(c,6));
                    TextView search=primaryButton(c,p,(steam ? "工坊" : "模组源")+"搜前置 "+missingCount,
                        v->{ dlg.dismiss(); missing.run(); });
                    search.setTextSize(13);
                    actions.addView(search,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1.3f));
                }
                sheet.addView(actions);
            }
        }

        // 4. Footer Actions
        LinearLayout btns = row(c);
        btns.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(c, 14);
        if (onHistory != null)
        {
            btns.addView(tintedButton(c,p,"历史版本",v -> onHistory.accept(dlg)));
            btns.addView(hGap(c,8));
        }
        if (onCopyId != null)
        {
            btns.addView(neutralButton(c, p, "复制 ID", new View.OnClickListener()
            {
                @Override public void onClick(View v) { onCopyId.run(); }
            }));
            btns.addView(hGap(c, 8));
        }
        if (onViewAbout != null)
        {
            btns.addView(tintedButton(c, p, "About.xml", new View.OnClickListener()
            {
                @Override public void onClick(View v) { onViewAbout.run(); }
            }));
            btns.addView(hGap(c, 8));
        }
        if (onOpenDir != null)
        {
            btns.addView(tintedButton(c, p, "进入目录", new View.OnClickListener()
            {
                @Override public void onClick(View v) { dlg.dismiss(); onOpenDir.run(); }
            }));
            btns.addView(hGap(c, 8));
        }
        btns.addView(primaryButton(c, p, "关闭", new View.OnClickListener()
        {
            @Override public void onClick(View v) { dlg.dismiss(); }
        }));
        if (screenWidthDp(c) < 510f)
        {
            int space = dp(c, screenWidthDp(c) < 380f ? 5 : 8);
            for (int i = 0; i < btns.getChildCount(); i++)
            {
                View child = btns.getChildAt(i);
                if (child instanceof TextView)
                {
                    TextView button = (TextView) child;
                    button.setTextSize(12f);
                    button.setSingleLine(true);
                    button.setPadding(space, dp(c, 9), space, dp(c, 9));
                }
            }
        }
        sheet.addView(wrapDialogButtons(c, btns), blp);

        dlg.setContentView(sheet);
        Window w = dlg.getWindow();
        if (w != null)
        {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = dialogWidthPx(c, 580);
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.48f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
        animateSheetEnter(sheet);
        return dlg;
    }

    /** Crisp vector four-point AI sparkle ("✦") drawable scaled cleanly for any DPI. */
    static final class SparkleDrawable extends android.graphics.drawable.Drawable
    {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path mainPath = new android.graphics.Path();
        private final android.graphics.Path miniPath = new android.graphics.Path();
        private final boolean prism;
        private final boolean heterochromia;
        private final int solidColor;

        SparkleDrawable(boolean prism, boolean heterochromia, int solidColor)
        {
            this.prism = prism;
            this.heterochromia = heterochromia;
            this.solidColor = solidColor;
            paint.setStyle(android.graphics.Paint.Style.FILL);
        }

        private static void buildFourStar(android.graphics.Path dst, float cx, float cy, float R)
        {
            float r = R * 0.25f;
            dst.reset();
            dst.moveTo(cx, cy - R);
            dst.quadTo(cx + r * 0.45f, cy - r * 0.45f, cx + R, cy);
            dst.quadTo(cx + r * 0.45f, cy + r * 0.45f, cx, cy + R);
            dst.quadTo(cx - r * 0.45f, cy + r * 0.45f, cx - R, cy);
            dst.quadTo(cx - r * 0.45f, cy - r * 0.45f, cx, cy - R);
            dst.close();
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect b)
        {
            super.onBoundsChange(b);
            float w = b.width();
            float h = b.height();
            float min = Math.min(w, h);
            if (min <= 1f) return;
            float ox = b.left;
            float oy = b.top;
            buildFourStar(mainPath, ox + w * 0.43f, oy + h * 0.55f, min * 0.40f);
            buildFourStar(miniPath, ox + w * 0.80f, oy + h * 0.21f, min * 0.17f);
            if (heterochromia)
            {
                paint.setShader(new android.graphics.LinearGradient(ox, oy, ox + w, oy + h,
                    new int[] { 0xFFFF3366, 0xFFB07CFF, 0xFFFFD166 }, new float[] { 0f, 0.52f, 1f },
                    android.graphics.Shader.TileMode.CLAMP));
            }
            else if (prism)
            {
                paint.setShader(new android.graphics.LinearGradient(ox, oy, ox + w, oy + h,
                    new int[] { 0xFF6CD6E8, 0xFF9D7BFF, 0xFFE88CE6 }, new float[] { 0f, 0.5f, 1f },
                    android.graphics.Shader.TileMode.CLAMP));
            }
            else
            {
                paint.setShader(null);
                paint.setColor(solidColor);
            }
        }

        @Override
        public void draw(android.graphics.Canvas canvas)
        {
            canvas.drawPath(mainPath, paint);
            canvas.drawPath(miniPath, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { paint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    static android.graphics.drawable.Drawable sparkleDrawable(Context c, float sizeDp, boolean prism, boolean heterochromia, int solidColor)
    {
        SparkleDrawable d = new SparkleDrawable(prism, heterochromia, solidColor);
        int px = dp(c, sizeDp);
        d.setBounds(0, 0, px, px);
        return d;
    }

    static void attachLeadingSparkle(Context c, TextView tv, float sizeDp, boolean prism, boolean heterochromia, int solidColor)
    {
        if (tv == null || c == null) return;
        android.graphics.drawable.Drawable d = sparkleDrawable(c, sizeDp, prism, heterochromia, solidColor);
        tv.setCompoundDrawablesRelative(d, null, null, null);
        tv.setCompoundDrawablePadding(dp(c, 4.5f));
    }

    // ---- Blue Archive (S.C.H.A.L.E / Arona Light & Plana Dark) Vector Drawables ----

    private static final float BA_SKEW_TAN = 0.12278456f; // subtle 7 deg skew reserved for hero CTA buttons only

    /** Skewed (-10deg) rounded parallelogram background with upright label text inside. */
    private static final class BaSkewBgDrawable extends android.graphics.drawable.Drawable
    {
        private final android.graphics.Paint fillPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint strokePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final float strokeW;

        BaSkewBgDrawable(int fill, int stroke, float cornerPx, float strokeW)
        {
            this.strokeW = stroke != 0 ? strokeW : 0f;
            fillPaint.setStyle(android.graphics.Paint.Style.FILL);
            fillPaint.setColor(fill);
            strokePaint.setStyle(android.graphics.Paint.Style.STROKE);
            strokePaint.setStrokeWidth(this.strokeW);
            strokePaint.setColor(stroke);
            android.graphics.CornerPathEffect cpe = new android.graphics.CornerPathEffect(cornerPx);
            fillPaint.setPathEffect(cpe);
            strokePaint.setPathEffect(cpe);
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect b)
        {
            super.onBoundsChange(b);
            float w = b.width();
            float h = b.height();
            float m = Math.max(0.5f, strokeW * 0.6f);
            float dx = Math.min(w * 0.14f, Math.max(0f, (h - 2f * m) * BA_SKEW_TAN));
            path.reset();
            path.moveTo(b.left + dx + m, b.top + m);
            path.lineTo(b.right - m, b.top + m);
            path.lineTo(b.right - dx - m, b.bottom - m);
            path.lineTo(b.left + m, b.bottom - m);
            path.close();
        }

        @Override
        public void draw(android.graphics.Canvas canvas)
        {
            canvas.drawPath(path, fillPaint);
            if (strokeW > 0f && strokePaint.getColor() != 0) canvas.drawPath(path, strokePaint);
        }

        @Override public void setAlpha(int alpha) { fillPaint.setAlpha(alpha); strokePaint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { fillPaint.setColorFilter(cf); strokePaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    static android.graphics.drawable.StateListDrawable baSkewTapBg(Context c, int normal, int pressed, int stroke)
    {
        float corner = dp(c, 5.5f);
        float sw = dp(c, 1f);
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[] { android.R.attr.state_pressed }, new BaSkewBgDrawable(pressed, stroke, corner, sw));
        s.addState(new int[0], new BaSkewBgDrawable(normal, stroke, corner, sw));
        return s;
    }

    /** BA-style slanted (-22deg) left vertical accent bar + thin yellow/crimson underline beneath section label. */
    private static final class BaSectionTitleDrawable extends android.graphics.drawable.Drawable
    {
        private final android.graphics.Paint barPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint rulePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path barPath = new android.graphics.Path();
        private final float d;

        BaSectionTitleDrawable(Context c, Palette p)
        {
            this.d = c.getResources().getDisplayMetrics().density;
            barPaint.setStyle(android.graphics.Paint.Style.FILL);
            barPaint.setColor(p.dark ? 0xFFE83654 : 0xFF72DAFF);
            rulePaint.setStyle(android.graphics.Paint.Style.FILL);
            rulePaint.setColor(p.dark ? 0x55E9C2DA : 0xCCFFD340);
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect b)
        {
            super.onBoundsChange(b);
            float top = b.top + 13f * d;
            float bot = b.bottom - 5.5f * d;
            if (bot <= top) bot = top + 12f * d;
            float bx = b.left + 11f * d;
            float bw = 3.8f * d;
            barPath.reset();
            barPath.addRoundRect(new android.graphics.RectF(bx, top, bx + bw, bot), 2f * d, 2f * d, android.graphics.Path.Direction.CW);
        }

        @Override
        public void draw(android.graphics.Canvas canvas)
        {
            android.graphics.Rect b = getBounds();
            canvas.drawPath(barPath, barPaint);
            float ry = b.bottom - 2.5f * d;
            canvas.drawRect(b.left + 21f * d, ry, Math.min(b.right - 14f * d, b.left + 132f * d), ry + 2f * d, rulePaint);
        }

        @Override public void setAlpha(int alpha) { barPaint.setAlpha(alpha); rulePaint.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { barPaint.setColorFilter(cf); rulePaint.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Crisp Arona/Plana Halo vector badge (slanted cyan halo in Light, Plana crimson halo + clip motif in Dark). */
    static final class BaHaloDrawable extends android.graphics.drawable.Drawable
    {
        private final android.graphics.Paint p1 = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint p2 = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final boolean dark;
        private final android.graphics.RectF oval = new android.graphics.RectF();

        BaHaloDrawable(boolean dark)
        {
            this.dark = dark;
            p1.setStyle(android.graphics.Paint.Style.STROKE);
            p1.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p2.setStyle(android.graphics.Paint.Style.STROKE);
            p2.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p1.setColor(dark ? 0xFFE83654 : 0xFF128AFA);
            p2.setColor(dark ? 0xFFE9C2DA : 0xFF72DAFF);
        }

        @Override
        public void draw(android.graphics.Canvas canvas)
        {
            android.graphics.Rect b = getBounds();
            float w = b.width();
            float h = b.height();
            float min = Math.min(w, h);
            if (min <= 1f) return;
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            p1.setStrokeWidth(Math.max(1.6f, min * 0.13f));
            p2.setStrokeWidth(Math.max(1.1f, min * 0.08f));
            canvas.save();
            canvas.rotate(-16f, cx, cy);
            oval.set(cx - min * 0.40f, cy - min * 0.21f, cx + min * 0.40f, cy + min * 0.21f);
            canvas.drawOval(oval, p1);
            oval.set(cx - min * 0.23f, cy - min * 0.11f, cx + min * 0.23f, cy + min * 0.11f);
            canvas.drawOval(oval, p2);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { p1.setAlpha(alpha); p2.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p1.setColorFilter(cf); p2.setColorFilter(cf); }
        @Override @SuppressWarnings("deprecation") public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    static void attachLeadingBaHalo(Context c, TextView tv, float sizeDp, boolean dark)
    {
        if (tv == null || c == null) return;
        BaHaloDrawable d = new BaHaloDrawable(dark);
        int px = dp(c, sizeDp);
        d.setBounds(0, 0, px, px);
        tv.setCompoundDrawablesRelative(d, null, null, null);
        tv.setCompoundDrawablePadding(dp(c, 5f));
    }

    static void attachLeadingBitmap(Context c, TextView tv, float sizeDp, android.graphics.Bitmap bmp, boolean baDarkFallback)
    {
        if (tv == null || c == null) return;
        if (bmp != null && !bmp.isRecycled())
        {
            android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(c.getResources(), bmp);
            int px = dp(c, sizeDp);
            bd.setBounds(0, 0, px, px);
            tv.setCompoundDrawablesRelative(bd, null, null, null);
            tv.setCompoundDrawablePadding(dp(c, 5f));
        }
        else
        {
            attachLeadingBaHalo(c, tv, sizeDp * 0.8f, baDarkFallback);
        }
    }

    /** Clean BA tactical panel background with subtle split dual-tone top rule (zero parallelogram clutter). */
    static android.graphics.drawable.Drawable baPanelHeaderBg(Context c, Palette p)
    {
        final float d = c.getResources().getDisplayMetrics().density;
        final float r = dp(c, 12f);
        final int topCol = p.dark ? 0xFF1E243B : 0xFFFFFFFF;
        final int botCol = p.dark ? 0xFF161C2E : 0xFFF2F9FE;
        final int borderCol = p.cardBorder;
        final int stripeCol = p.dark ? 0xFFE83654 : 0xFF72DAFF;
        final int accentCol = p.dark ? 0xFFE9C2DA : 0xFFFFD340;
        return new android.graphics.drawable.Drawable()
        {
            private final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint stroke = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint stripe = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path clip = new android.graphics.Path();
            private final android.graphics.RectF rf = new android.graphics.RectF();
            {
                stroke.setStyle(android.graphics.Paint.Style.STROKE);
                stroke.setStrokeWidth(Math.max(1f, d));
                stroke.setColor(borderCol);
                stripe.setStyle(android.graphics.Paint.Style.FILL);
            }
            @Override protected void onBoundsChange(android.graphics.Rect b)
            {
                super.onBoundsChange(b);
                fill.setShader(new android.graphics.LinearGradient(0, b.top, 0, b.bottom, topCol, botCol, android.graphics.Shader.TileMode.CLAMP));
                rf.set(b.left + 0.5f, b.top + 0.5f, b.right - 0.5f, b.bottom - 0.5f);
                clip.reset();
                clip.addRoundRect(rf, r, r, android.graphics.Path.Direction.CW);
            }
            @Override public void draw(android.graphics.Canvas canvas)
            {
                android.graphics.Rect b = getBounds();
                canvas.save();
                canvas.clipPath(clip);
                canvas.drawRect(b, fill);
                float h = 2.6f * d;
                float split = b.left + b.width() * 0.68f;
                stripe.setColor(stripeCol);
                canvas.drawRect(b.left, b.top, split, b.top + h, stripe);
                stripe.setColor(accentCol);
                canvas.drawRect(split, b.top, b.right, b.top + h, stripe);
                canvas.restore();
                canvas.drawRoundRect(rf, r, r, stroke);
            }
            @Override public void setAlpha(int a) { fill.setAlpha(a); stroke.setAlpha(a); stripe.setAlpha(a); }
            @Override public void setColorFilter(android.graphics.ColorFilter cf) { fill.setColorFilter(cf); stroke.setColorFilter(cf); stripe.setColorFilter(cf); }
            @Override @SuppressWarnings("deprecation") public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }
}
