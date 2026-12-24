package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/** Shared splash background image: soft cinematic artwork, deliberately
 *  faint (low alpha + vignette) so logo/title stay dominant.
 *  Slow Ken-Burns drift; identical style in 极简影视 / 极简直播. */
public class SplashBackdropView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final long start = SystemClock.uptimeMillis();

    public SplashBackdropView(Context c) { super(c); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float t = Math.min(1f, (SystemClock.uptimeMillis() - start) / 2400f);
        float ease = 1f - (1f - t) * (1f - t);
        // base gradient
        paint.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xFF16283F, 0xFF0B1220, 0xFF08101E},
                null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        canvas.save();
        float scale = 1.04f + 0.03f * ease;
        canvas.scale(scale, scale, w / 2f, h / 2f);
        canvas.translate(-w * 0.012f * ease, 0);
        // faint poster silhouettes (background image feel, alpha <= 26)
        float pw = w * 0.13f, ph = pw * 1.45f, gap = w * 0.018f;
        int[] hues = {0xFF2E8FC7, 0xFF4FC3F7, 0xFF7E57C2, 0xFF2E9E7B, 0xFFE05260};
        for (int row = 0; row < 2; row++) {
            for (int i = -1; i < 8; i++) {
                float x = i * (pw + gap) + (row == 0 ? w * 0.04f : -w * 0.03f);
                float y = row == 0 ? -ph * 0.42f : h - ph * 0.58f;
                paint.setColor(hues[Math.abs(i + row * 2) % hues.length]);
                paint.setAlpha(row == 0 ? 22 : 18);
                canvas.drawRoundRect(new RectF(x, y, x + pw, y + ph),
                        pw * 0.08f, pw * 0.08f, paint);
                paint.setAlpha(14);
                paint.setColor(Color.WHITE);
                canvas.drawRoundRect(new RectF(x + pw * 0.12f, y + ph * 0.12f,
                        x + pw * 0.88f, y + ph * 0.62f),
                        pw * 0.05f, pw * 0.05f, paint);
            }
        }
        // soft glows
        glow(canvas, w * 0.78f, h * 0.22f, w * 0.34f, 0xFF2E8FC7, 52);
        glow(canvas, w * 0.16f, h * 0.82f, w * 0.30f, 0xFF4FC3F7, 38);
        canvas.restore();
        // vignette keeps center calm / text readable
        paint.setShader(new RadialGradient(w / 2f, h / 2f, Math.max(w, h) * 0.72f,
                new int[]{0x00000000, 0x66040A14}, null, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        if (t < 1f) postInvalidateOnAnimation();
    }

    private void glow(Canvas canvas, float x, float y, float r, int color, int alpha) {
        int c = (alpha << 24) | (color & 0x00FFFFFF);
        paint.setShader(new RadialGradient(x, y, r,
                new int[]{c, 0x00000000}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, r, paint);
        paint.setShader(null);
    }
}
