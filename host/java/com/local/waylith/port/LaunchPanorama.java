package com.local.waylith.port;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Static, right-anchored illustration. Keep the campfire in frame even on narrow cards. */
final class LaunchPanorama extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF frame = new RectF(), art = new RectF();
    private final float radius, stroke;
    private final int surface, border;
    private Bitmap image;
    private LinearGradient fade;

    LaunchPanorama(LauncherUi.Palette theme, float density, Bitmap image) {
        surface = theme.card | 0xff000000;
        border = theme.cardBorder;
        radius = (theme.ba ? 12 : 18) * density;
        stroke = Math.max(1f, density);
        this.image = image;
    }

    void setImage(Bitmap bitmap) {
        image = bitmap;
        onBoundsChange(getBounds());
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect b) {
        frame.set(b);
        if (b.isEmpty() || image == null) return;
        float w = frame.width(), h = frame.height();
        float ratio = image.getWidth() / (float) image.getHeight();
        float width = Math.max(h * ratio, Math.min(w, h * ratio * 1.32f));
        float height = width / ratio;
        // For extra-wide layouts extend the solid surface to the left instead of cropping the settlement.
        float left = frame.right - width + Math.max(0, width - w) * .11f;
        float top = frame.top - (height - h) * .62f;
        art.set(left, top, left + width, top + height);
        float start = Math.max(frame.left + .40f*w, left + .06f*width);
        float end = Math.max(frame.left + .71f*w, left + .55f*width);
        fade = new LinearGradient(start, 0, end, 0,
            new int[] { surface, (surface & 0xffffff) | 0xe6000000, surface & 0xffffff },
            new float[] { 0, .32f, 1 }, Shader.TileMode.CLAMP);
    }

    @Override public void draw(Canvas c) {
        paint.setColor(surface);
        c.drawRect(frame, paint);
        if (image != null && fade != null) {
            paint.setColor(Color.WHITE);
            c.drawBitmap(image, null, art, paint);
            paint.setShader(fade);
            c.drawRect(frame, paint);
            paint.setShader(null);
        }
        paint.setColor(border);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        c.drawRoundRect(frame, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public void getOutline(Outline outline) { outline.setRoundRect(getBounds(), radius); }
    @Override public void setAlpha(int a) {}
    @Override public void setColorFilter(ColorFilter f) {}
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
