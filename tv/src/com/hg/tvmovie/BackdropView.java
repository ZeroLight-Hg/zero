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
    private boolean landscapeOnly = false; // v8.20.05 home
    private Bitmap blurBmp;
    private Bitmap blurSrc;
    // v8.21.05 cached fade shaders (was: new LinearGradient every
    // frame of the 260ms backdrop animation = GC churn on TV)
    private LinearGradient leftFadeShader, bottomFadeShader;
    private int fadeW = -1, fadeH = -1;
    private LinearGradient leftFade(int w) {
        if (leftFadeShader == null || fadeW != w) {
            fadeW = w;
            leftFadeShader = new LinearGradient(0, 0, w * 0.62f, 0,
                    Glass.themed(0xB305080F), Glass.themed(0x0005080F), Shader.TileMode.CLAMP);
        }
        return leftFadeShader;
    }
    private LinearGradient bottomFade(int w, int h) {
        if (bottomFadeShader == null || fadeH != h) {
            fadeH = h;
            bottomFadeShader = new LinearGradient(0, h * 0.55f, 0, h,
                    Glass.themed(0x0005080F), Glass.themed(0xCC05080F), Shader.TileMode.CLAMP);
        }
        return bottomFadeShader;
    }
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint darkPaint = new Paint();
    private final Paint maskPaint = new Paint();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    public BackdropView(Context c) { super(c); }

    /** v8.20.05 boss: home backdrop = landscape hi-res ONLY.
     *  Portrait/square/low-res art is never drawn (no blurry
     *  upscale); the theme gradient + art title show instead. */
    public void setLandscapeOnly(boolean v) {
        landscapeOnly = v;
        invalidate();
    }

    public static boolean isHiResLandscape(int w, int h) {
        return isLandscape(w, h) && w >= 960;
    }

    /** v8.21.05 Douban hi-res portrait fallback: tall art with
     *  enough pixels to sit sharp on the right (l_ratio_poster
     *  decodes ~720x1080). Low-res portraits never qualify. */
    public static boolean isHiResPortrait(int w, int h) {
        return w >= 640 && h > w * 1.15f; // v8.21.30 boss: low-res portrait never used (blurry upscale)
    }

    /** Idle showcase: portrait poster centered complete. */
    public void setCenterPortrait(boolean center) {
        centerPortrait = center;
        invalidate();
    }

    // v8.21.28 boss: backdrop NEVER downgrades for same title.
    // rank: hi-res landscape 3 > hi-res portrait 2 > any cover 1.
    private String shownKey = null;
    private int shownRank = 0;
    public static int rankOf(Bitmap b) {
        if (b == null || b.isRecycled()) return 0;
        if (isHiResLandscape(b.getWidth(), b.getHeight())) return 4;
        // v8.21.29 evidence: interface slide 800x450 landscape
        // ranked 1 (<960) BELOW hi-res portrait 2, so a late
        // portrait replaced the big-screen banner (boss
        // video1 海报降级). Any real landscape outranks portrait.
        if (isLandscape(b.getWidth(), b.getHeight())
                && b.getWidth() >= 640) return 3;
        if (isHiResPortrait(b.getWidth(), b.getHeight())) return 2;
        return b.getWidth() >= 200 ? 1 : 0;
    }
    // Guard key = title only: year arriving late changed
    // title|year and reset the guard (downgrade bypass).
    private static String guardKey(String key) {
        if (key == null) return null;
        int i = key.indexOf('|');
        return i > 0 ? key.substring(0, i) : key;
    }
    /** Keyed apply: same title lower rank refused; new title ok.
     *  Returns true if applied. Null clears only for new title
     *  or when nothing hi-res is shown for this title. */
    public boolean setBitmapFor(String key, Bitmap b) {
        key = guardKey(key);
        int r = rankOf(b);
        if (key != null && key.equals(shownKey) && r < shownRank)
            return false;
        shownKey = key; shownRank = r;
        setBitmap(b);
        return true;
    }
    public boolean setBitmapAnimatedFor(String key, Bitmap b, int dir) {
        key = guardKey(key);
        int r = rankOf(b);
        if (key != null && key.equals(shownKey) && r < shownRank)
            return false;
        shownKey = key; shownRank = r;
        setBitmapAnimated(b, dir);
        return true;
    }
    public int shownRank() { return shownRank; }
    public String shownKey() { return shownKey; }
    public void resetShown() { shownKey = null; shownRank = 0; }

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
        anim.setDuration(260); // v8.20.05 instant switch feel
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
            // v8.22.06 old art fades OUT as new fades in (was
            // full-alpha under the new = lingering ghost face)
            drawArt(canvas, prev, w, h,
                    Math.round(255 * (1f - animT)), 0f);
        Bitmap b = bitmap;
        if (b == null || b.isRecycled()) return;
        float slide = (1f - animT) * animDir * w * 0.045f;
        int alpha = Math.round(255 * Math.min(1f, animT * 1.15f));
        drawArt(canvas, b, w, h, alpha, slide);
    }

    private void drawArt(Canvas canvas, Bitmap b, int w, int h,
                         int alpha, float offsetX) {
        // v8.21.24 boss: interface cover fallback was accepted
        // upstream (>=200px) then silently dropped here
        // (portrait needed >=480) = permanent blank hero.
        // Any real cover >=200px draws: hi-res landscape
        // full-bleed, everything else sharp fit on the right.
        if (landscapeOnly && b.getWidth() < 200)
            return;
        int save = canvas.save();
        if (offsetX != 0f) canvas.translate(offsetX, 0);
        if (alpha < 255) {
            Paint lp = new Paint();
            lp.setAlpha(alpha);
            canvas.saveLayer(0, 0, w, h, lp);
        }

        if (isLandscape(b.getWidth(), b.getHeight())
                && b.getWidth() >= 640) {
            int[] lr = cropRect(b.getWidth(), b.getHeight(), w, h, 0.4f);
            src.set(lr[0], lr[1], lr[2], lr[3]);
            dst.set(0, 0, w, h);
            paint.setAlpha(255);
            canvas.drawBitmap(b, src, dst, paint);
            darkPaint.setColor(Glass.themed(0x3305080F));
            canvas.drawRect(0, 0, w, h, darkPaint);
            maskPaint.setShader(leftFade(w));
            canvas.drawRect(0, 0, w * 0.62f, h, maskPaint);
            maskPaint.setShader(bottomFade(w, h));
            canvas.drawRect(0, h * 0.55f, w, h, maskPaint);
            maskPaint.setShader(null);
            canvas.restoreToCount(save);
            return;
        }

        // v8.21.28 boss: portrait NEVER blurred fill / stretched.
        // Sharp complete poster right (center on idle) over the
        // theme gradient behind; no dead-blurry竖屏海报.
        // v8.21.05 home: theme gradient behind, sharp Douban
        // portrait right side feathered into it (below), no
        // blur fill, no stretch, complete poster.

        // Sharp poster COMPLETE (fit preserves aspect, no crop/stretch)
        float maxW = centerPortrait ? w * 0.60f : w * 0.46f;
        float maxH = centerPortrait ? h * 0.84f : h * 1.0f;
        // v8.21.30 boss: 不要拉大铺满. Portrait never upscaled
        // beyond native pixels; low-res (<640w) not drawn at all
        // (theme gradient + art title instead of blurry poster).
        if (!centerPortrait && !isHiResPortrait(b.getWidth(), b.getHeight())) {
            canvas.restoreToCount(save);
            return;
        }
        float fit = Math.min(maxW / b.getWidth(), maxH / b.getHeight());
        // v8.21.31 boss: idle portrait adapt screen, stretch ok
        // but not full-screen (60%x84% box); home/detail keep no-upscale.
        float scale = centerPortrait ? fit : Math.min(1f, fit);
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
                        Glass.themed(0x66000000), Glass.themed(0xFF000000), Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
                maskPaint.setShader(new LinearGradient(left + sw, 0,
                        left + sw * 0.90f, 0,
                        Glass.themed(0x66000000), Glass.themed(0xFF000000), Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
            } else {
                maskPaint.setShader(new LinearGradient(left, 0,
                        left + sw * 0.12f, 0, // v8.21.30 narrow feather
                        Glass.themed(0x00000000), Glass.themed(0xFF000000), Shader.TileMode.CLAMP));
                canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
            }
            maskPaint.setShader(new LinearGradient(0, top + sh * 0.82f,
                    0, top + sh,
                    Glass.themed(0xFF000000), Glass.themed(0x66000000), Shader.TileMode.CLAMP));
            canvas.drawRect(left, top, left + sw, top + sh, maskPaint);
            maskPaint.setShader(null);
            maskPaint.setXfermode(null);
            canvas.restoreToCount(layer);
        }

        if (!centerPortrait) {
            maskPaint.setShader(leftFade(w));
            canvas.drawRect(0, 0, w * 0.62f, h, maskPaint);
            maskPaint.setShader(null);
        }
        canvas.restoreToCount(save);
    }
}
