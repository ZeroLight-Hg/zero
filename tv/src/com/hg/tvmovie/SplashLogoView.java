package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

import java.io.InputStream;

/** Zero TV logo everywhere in-app (splash, rail, headers):
 *  boss's original arc+dot artwork, 7 colorways in
 *  assets/zero_logo_1..7.png (white corners filled with
 *  the logo's own background color, subject unmodified).
 *  In-app logo follows the launcher icon choice. */
public class SplashLogoView extends View {
    private static Bitmap cached;
    private static int cachedIdx = -1;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG
            | Paint.FILTER_BITMAP_FLAG);

    public SplashLogoView(Context c) {
        super(c);
        reload(c);
    }

    /** (Re)load the logo for the chosen colorway. */
    public static synchronized void reload(Context c) {
        int idx = new Store(c).iconIdx();
        if (cached != null && idx == cachedIdx) return;
        try (InputStream in = c.getAssets().open(
                "zero_logo_" + (idx + 1) + ".png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b != null) { cached = b; cachedIdx = idx; }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Bitmap b = cached;
        if (b == null || b.isRecycled()) return;
        float w = getWidth(), h = getHeight();
        float s = Math.min(w, h);
        float x = (w - s) / 2f, y = (h - s) / 2f;
        RectF dst = new RectF(x, y, x + s, y + s);
        // rounded corners like the launcher icon, no white edge
        Path clip = new Path();
        clip.addRoundRect(dst, s * 0.22f, s * 0.22f, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawBitmap(b, new Rect(0, 0, b.getWidth(),
                b.getHeight()), dst, paint);
        canvas.restore();
    }
}
