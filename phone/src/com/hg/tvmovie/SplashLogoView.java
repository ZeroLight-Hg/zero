package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * v1.12 splash logo drawn as vectors on Canvas (crisp at 1080p).
 * The old splash upscaled the low-res launcher mipmap to 132dp and
 * looked blurry on the TV. Deep-blue rounded tile + white play mark
 * + red live dot, matching the launcher icon family.
 */
public class SplashLogoView extends View {
    private final Paint tile = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint play = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SplashLogoView(Context c) {
        super(c);
        border.setStyle(Paint.Style.STROKE);
        border.setColor(0x59FFFFFF);
        play.setColor(0xFFF0F6FF);
        play.setStyle(Paint.Style.FILL);
        dot.setColor(0xFFFF5252);
        dot.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float s = Math.min(w, h);
        float x = (w - s) / 2f, y = (h - s) / 2f;
        float r = s * 0.24f;
        tile.setShader(new LinearGradient(x, y, x + s, y + s,
                0xFF1D3A66, 0xFF0C1A30, Shader.TileMode.CLAMP));
        RectF rect = new RectF(x, y, x + s, y + s);
        canvas.drawRoundRect(rect, r, r, tile);
        border.setStrokeWidth(Math.max(1f, s * 0.012f));
        canvas.drawRoundRect(rect, r, r, border);
        // play triangle (slightly right of center, optically centered)
        float cx = x + s * 0.52f, cy = y + s * 0.5f, t = s * 0.21f;
        Path p = new Path();
        p.moveTo(cx - t * 0.72f, cy - t);
        p.lineTo(cx - t * 0.72f, cy + t);
        p.lineTo(cx + t * 1.05f, cy);
        p.close();
        canvas.drawPath(p, play);
        // red live dot, top-right
        canvas.drawCircle(x + s * 0.78f, y + s * 0.22f, s * 0.055f, dot);
    }
}
