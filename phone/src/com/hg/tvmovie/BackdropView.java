package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Hero / idle / detail backdrop (v8.6 boss rule):
 *  - landscape art (aspect >= 1.45): true full-bleed banner;
 *  - anything else (portrait poster, square, 4:3 slide): NEVER
 *    center-cropped full screen (that gave a giant torso). The
 *    same art, heavily downscaled = real blur, darkened, fills
 *    the screen; the SHARP poster is shown COMPLETE (fit, no
 *    crop, no stretch) — right side feathered on home/detail,
 *    centered on the idle showcase.
 */
public final class BackdropView extends View {
    public static final float FOCAL_Y = 0.28f;
    private Bitmap bitmap;
    private Bitmap prevBitmap;
    private float animT = 1f;
    private int animDir = 0;
    private android.animation.ValueAnimator anim;
    private boolean centerPortrait = false;
    private Bitmap blurBmp;
    private Bitmap blurSrc;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint darkPaint = new Paint();
    private final Paint maskPaint = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    public BackdropView(Context c) { super(c); }

    /** Idle showcase: portrait poster centered complete. */
    public void setCenterPortrait(boolean center) {
        centerPortrait = center;
        invalidate();
    }

    public void setBitmap(Bitmap b) {
        if (anim != null) anim.cancel();
        prevBitmap = null;
        animT = 1f;
        bitmap = b;
        invalidate();
    }

    public void setBitmapAnimated(Bitmap b, int dir) {
        if (b == bitmap) { invalidate(); return; }
        if (bitmap == null || bitmap.isRecycled() || b == null) {
            setBitmap(b);
            return;
        }
        if (anim != null) anim.cancel();
        prevBitmap = bitmap;
        bitmap = b;
        animDir = dir;
        animT = 0f;
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(480);
        anim.setInterpolator(
                new android.view.animation.DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            animT = (Float) a.getAnimatedValue();
            if (animT >= 1f) prevBitmap = null;
            invalidate();
        });
        anim.start();
        invalidate();
    }

    public Bitmap bitmap() { return bitmap; }

    /** Pure: is this art landscape enough for full-bleed? */
    public static boolean isLandscape(int bmpW, int bmpH) {
        return bmpW > 0 && bmpH > 0 && bmpW >= bmpH * 1.45f;
    }

    /** Source crop rect that fills dst exactly (kept, unit-tested). */
    public static int[] cropRect(int srcW, int srcH, int dstW, int dstH,
                                 float focalY) {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0)
            return new int[]{0, 0, Math.max(0, srcW), Math.max(0, srcH)};
        float srcAspect = (float) srcW / srcH;
        float dstAspect = (float) dstW / dstH;
        int cw, ch;
        if (srcAspect > dstAspect) {
            ch = srcH;
            cw = Math.max(1, Math.round(srcH * dstAspect));
        } else {
            cw = srcW;
            ch = Math.max(1, Math.round(srcW / dstAspect));
        }
        int left = (srcW - cw) / 2;
        float f = Math.max(0f, Math.min(1f, focalY));
        int top = Math.round((srcH - ch) * f);
        top = Math.max(0, Math.min(srcH - ch, top));
        return new int[]{left, top, left + cw, top + ch};
    }

    /** Sharp poster width on screen: full height, capped at 46% width. */
    public static int sharpWidthPx(int bmpW, int bmpH, int viewW, int viewH) {
        if (bmpW <= 0 || bmpH <= 0 || viewW <= 0 || viewH <= 0) return 0;
        int byHeight = Math.round(viewH * (float) bmpW / bmpH);
        return Math.min(byHeight, Math.round(viewW * 0.46f));
    }

    /** Tiny downscale = genuine blur when upscaled with filtering. */
    private Bitmap blurOf(Bitmap b) {
        if (blurSrc == b && blurBmp != null && !blurBmp.isRecycled())
            return blurBmp;
        try {
            int tw = 28;
            int th = Math.max(16, Math.round(28f * b.getHeight()
                    / Math.max(1, b.getWidth())));
            Bitmap tiny = Bitmap.createScaledBitmap(b, tw, th, true);
            if (blurBmp != null && blurBmp != tiny
                    && !blurBmp.isRecycled()) blurBmp.recycle();
            blurBmp = tiny;
            blurSrc = b;
            return tiny;
        } catch (Throwable t) {
            return b;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        Bitmap prev = prevBitmap;
        if (prev != null && !prev.isRecycled() && animT < 1f)
            drawArt(canvas, prev, w, h, 255, 0f);
        Bitmap b = bitmap;
        if (b == null || b.isRecycled()) return;
        float slide = (1f - animT) * animDir * w * 0.045f;
        int alpha = Math.round(255 * Math.min(1f, animT * 1.15f));
        drawArt(canvas, b, w, h, alpha, slide);
    }

    private void drawArt(Canvas canvas, Bitmap b, int w, int h,
                         int alpha, float offsetX) {
        int save = canvas.save();
        if (offsetX != 0f) canvas.translate(offsetX, 0);
        if (alpha < 255) {
            Paint lp = new Paint();
            lp.setAlpha(alpha);
            canvas.saveLayer(0, 0, w, h, lp);
        }

        if (isLandscape(b.getWidth(), b.getHeight())) {
            int[] lr = cropRect(b.getWidth(), b.getHeight(), w, h, 0.4f);
            src.set(lr[0], lr[1], lr[2], lr[3]);
            dst.set(0, 0, w, h);
            paint.setAlpha(255);
            canvas.drawBitmap(b, src, dst, paint);
            darkPaint.setColor(0x3305080F);
            canvas.drawRect(0, 0, w, h, darkPaint);
            maskPaint.setShader(new LinearGradient(0, 0, w * 0.62f, 0,
                    0xB305080F, 0x0005080F, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w * 0.62f, h, maskPaint);
            maskPaint.setShader(new LinearGradient(0, h * 0.55f, 0, h,
                    0x0005080F, 0xCC05080F, Shader.TileMode.CLAMP));
            canvas.drawRect(0, h * 0.55f, w, h, maskPaint);
            maskPaint.setShader(null);
            canvas.restoreToCount(save);
            return;
        }

        // Portrait / square: blurred darkened fill (never sharp crop)
        Bitmap blur = blurOf(b);
        src.set(0, 0, blur.getWidth(), blur.getHeight());
        dst.set(0, 0, w, h);
        paint.setAlpha(255);
        canvas.drawBitmap(blur, src, dst, paint);
        darkPaint.setColor(0xA605080F);
        canvas.drawRect(0, 0, w, h, darkPaint);

        // Sharp poster COMPLETE (fit preserves aspect, no crop/stretch)
        float maxW = centerPortrait ? w * 0.60f : w * 0.46f;
        float maxH = centerPortrait ? h * 0.84f : h * 1.0f;
        float scale = Math.min(maxW / b.getWidth(), maxH / b.getHeight());
        float sw = b.getWidth() * scale;
        float sh = b.getHeight() * scale;
        float left = centerPortrait ? (w - sw) / 2f : w - sw;
        float top = centerPortrait ? (h - sh) / 2f - h * 0.04f
                : (h - sh) / 2f;
        if (sw > 0 && sh > 0) {
            int layer = canvas.saveLayer(left, top, left + sw, top + sh,
                    null);
            src.set(0, 0, b.getWidth(), b.getHeight());
            dst.set(left, top, left + sw, top + sh);
            canvas.drawBitmap(b, src, dst, paint);
            maskPaint.setXfermode(
                    new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            if (centerPortrait) {
                // gentle edge fade all around, poster stays complete
                maskPaint.setShader(new LinearGradient(left, 0,
                        left + sw * 0.10f, 0,
                        0x66000000, 0xFF000000, Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
                maskPaint.setShader(new LinearGradient(left + sw, 0,
                        left + sw * 0.90f, 0,
                        0x66000000, 0xFF000000, Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
            } else {
                maskPaint.setShader(new LinearGradient(left, 0,
                        left + sw * 0.38f, 0,
                        0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
            }
            maskPaint.setShader(new LinearGradient(0, top + sh * 0.82f,
                    0, top + sh,
                    0xFF000000, 0x66000000, Shader.TileMode.CLAMP));
            canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
            maskPaint.setShader(null);
            maskPaint.setXfermode(null);
            canvas.restoreToCount(layer);
        }

        if (!centerPortrait) {
            maskPaint.setShader(new LinearGradient(0, 0, w * 0.62f, 0,
                    0xB305080F, 0x0005080F, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w * 0.62f, h, maskPaint);
            maskPaint.setShader(null);
        }
        canvas.restoreToCount(save);
    }
}
