package com.hg.tvmovie;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Refined line icons for the left nav rail, consistent stroke weight and
 * round caps throughout (v1.5 redraw):
 * flame 推荐 / film 电影 / tv 电视剧 / mask 综艺 / cat 动漫 /
 * telescope 纪录片 / search 搜索 / clock-back 历史 / heart 收藏 /
 * gear 设置 / grid 其他分类.
 */
public class RailIconView extends View {

    public static final int FLAME = 0, FILM = 1, TV = 2, MASK = 3, CAT = 4,
            TELESCOPE = 5, SEARCH = 6, HISTORY = 7, HEART = 8, GEAR = 9,
            GRID = 10;
    // legacy aliases
    public static final int STAR = FLAME, MIC = MASK, SPARKLE = CAT,
            GLOBE = TELESCOPE, CLOCK = HISTORY;

    private int kind = GRID;
    private int color = Glass.themed(0xFFB9CBE4);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public RailIconView(Context c) {
        super(c);
    }

    public void setIcon(int kind, int color) {
        this.kind = kind;
        this.color = color;
        invalidate();
    }

    /** Map rail type/label to an icon kind. */
    public static int kindFor(String type, String label) {
        if (type == null) type = "";
        switch (type) {
            case "": return FLAME;
            case "@search": return SEARCH;
            case "@history": return HISTORY;
            case "@fav": return HEART;
            case "@settings": return GEAR;
            case "@bucket:电影": return FILM;
            case "@bucket:电视剧": return TV;
            case "@bucket:综艺": return MASK;
            case "@bucket:动漫": return CAT;
            case "@bucket:纪录片": return TELESCOPE;
            default:
                String l = label == null ? "" : label;
                if (l.contains("电影") || l.contains("影片")) return FILM;
                if (l.contains("剧")) return TV;
                if (l.contains("综艺")) return MASK;
                if (l.contains("动漫") || l.contains("动画")) return CAT;
                if (l.contains("纪录")) return TELESCOPE;
                if (l.contains("推荐") || l.contains("热门")) return FLAME;
                return GRID;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) * 0.40f;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        // one consistent stroke for every icon
        paint.setStrokeWidth(Math.max(1.8f, r * 0.15f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        switch (kind) {
            case FLAME: drawFlame(canvas, cx, cy, r); break;
            case FILM: drawFilm(canvas, cx, cy, r); break;
            case TV: drawTv(canvas, cx, cy, r); break;
            case MASK: drawMask(canvas, cx, cy, r); break;
            case CAT: drawCat(canvas, cx, cy, r); break;
            case TELESCOPE: drawTelescope(canvas, cx, cy, r); break;
            case SEARCH: drawSearch(canvas, cx, cy, r); break;
            case HISTORY: drawHistory(canvas, cx, cy, r); break;
            case HEART: drawHeart(canvas, cx, cy, r); break;
            case GEAR: drawGear(canvas, cx, cy, r); break;
            default: drawGrid(canvas, cx, cy, r); break;
        }
    }

    /** 推荐： flame outline with a small inner flame. */
    private void drawFlame(Canvas c, float cx, float cy, float r) {
        Path p = new Path();
        p.moveTo(cx, cy - r);
        p.cubicTo(cx + r * 0.15f, cy - r * 0.55f, cx + r * 0.75f, cy - r * 0.35f,
                cx + r * 0.75f, cy + r * 0.25f);
        p.cubicTo(cx + r * 0.75f, cy + r * 0.8f, cx + r * 0.4f, cy + r,
                cx, cy + r);
        p.cubicTo(cx - r * 0.4f, cy + r, cx - r * 0.75f, cy + r * 0.8f,
                cx - r * 0.75f, cy + r * 0.25f);
        p.cubicTo(cx - r * 0.75f, cy - r * 0.2f, cx - r * 0.35f, cy - r * 0.45f,
                cx - r * 0.28f, cy - r * 0.75f);
        p.cubicTo(cx - r * 0.12f, cy - r * 0.5f, cx - r * 0.02f, cy - r * 0.42f,
                cx + r * 0.08f, cy - r * 0.55f);
        p.cubicTo(cx + r * 0.02f, cy - r * 0.8f, cx - r * 0.02f, cy - r * 0.9f,
                cx, cy - r);
        p.close();
        c.drawPath(p, paint);
        Path inner = new Path();
        inner.moveTo(cx, cy + r * 0.15f);
        inner.cubicTo(cx + r * 0.3f, cy + r * 0.4f, cx + r * 0.3f, cy + r * 0.72f,
                cx, cy + r * 0.78f);
        inner.cubicTo(cx - r * 0.3f, cy + r * 0.72f, cx - r * 0.3f, cy + r * 0.4f,
                cx, cy + r * 0.15f);
        inner.close();
        c.drawPath(inner, paint);
    }

    /** 电影： film strip with sprocket holes and play mark. */
    private void drawFilm(Canvas c, float cx, float cy, float r) {
        RectF box = new RectF(cx - r * 0.82f, cy - r, cx + r * 0.82f, cy + r);
        c.drawRoundRect(box, r * 0.24f, r * 0.24f, paint);
        c.drawLine(cx - r * 0.36f, cy - r, cx - r * 0.36f, cy + r, paint);
        c.drawLine(cx + r * 0.36f, cy - r, cx + r * 0.36f, cy + r, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = -1; i <= 1; i++) {
            c.drawCircle(cx - r * 0.59f, cy + i * r * 0.56f, r * 0.085f, paint);
            c.drawCircle(cx + r * 0.59f, cy + i * r * 0.56f, r * 0.085f, paint);
        }
        Path p = new Path();
        p.moveTo(cx - r * 0.15f, cy - r * 0.3f);
        p.lineTo(cx + r * 0.25f, cy);
        p.lineTo(cx - r * 0.15f, cy + r * 0.3f);
        p.close();
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.STROKE);
    }

    /** 电视剧： TV with antennae and play mark. */
    private void drawTv(Canvas c, float cx, float cy, float r) {
        c.drawLine(cx - r * 0.52f, cy - r * 1.02f, cx, cy - r * 0.52f, paint);
        c.drawLine(cx + r * 0.52f, cy - r * 1.02f, cx, cy - r * 0.52f, paint);
        RectF box = new RectF(cx - r, cy - r * 0.52f, cx + r, cy + r * 0.82f);
        c.drawRoundRect(box, r * 0.22f, r * 0.22f, paint);
        paint.setStyle(Paint.Style.FILL);
        Path p = new Path();
        p.moveTo(cx - r * 0.2f, cy - r * 0.14f);
        p.lineTo(cx + r * 0.32f, cy + r * 0.15f);
        p.lineTo(cx - r * 0.2f, cy + r * 0.44f);
        p.close();
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.STROKE);
        c.drawLine(cx - r * 0.45f, cy + r * 1.02f, cx + r * 0.45f, cy + r * 1.02f, paint);
    }

    /** 综艺： theatre mask (smile). */
    private void drawMask(Canvas c, float cx, float cy, float r) {
        Path p = new Path();
        p.moveTo(cx - r * 0.9f, cy - r * 0.72f);
        p.quadTo(cx, cy - r * 1.05f, cx + r * 0.9f, cy - r * 0.72f);
        p.cubicTo(cx + r * 0.92f, cy + r * 0.25f, cx + r * 0.5f, cy + r * 0.85f,
                cx, cy + r * 0.95f);
        p.cubicTo(cx - r * 0.5f, cy + r * 0.85f, cx - r * 0.92f, cy + r * 0.25f,
                cx - r * 0.9f, cy - r * 0.72f);
        p.close();
        c.drawPath(p, paint);
        // eyes
        c.drawArc(new RectF(cx - r * 0.62f, cy - r * 0.42f,
                cx - r * 0.18f, cy - r * 0.05f), 200, 140, false, paint);
        c.drawArc(new RectF(cx + r * 0.18f, cy - r * 0.42f,
                cx + r * 0.62f, cy - r * 0.05f), 200, 140, false, paint);
        // smile
        c.drawArc(new RectF(cx - r * 0.42f, cy + r * 0.05f,
                cx + r * 0.42f, cy + r * 0.68f), 25, 130, false, paint);
    }

    /** 动漫： cat-ear face. */
    private void drawCat(Canvas c, float cx, float cy, float r) {
        Path p = new Path();
        p.moveTo(cx - r * 0.78f, cy - r * 0.28f);
        p.lineTo(cx - r * 0.88f, cy - r * 0.95f);
        p.lineTo(cx - r * 0.3f, cy - r * 0.68f);
        p.quadTo(cx, cy - r * 0.8f, cx + r * 0.3f, cy - r * 0.68f);
        p.lineTo(cx + r * 0.88f, cy - r * 0.95f);
        p.lineTo(cx + r * 0.78f, cy - r * 0.28f);
        p.cubicTo(cx + r * 0.95f, cy + r * 0.45f, cx + r * 0.55f, cy + r * 0.92f,
                cx, cy + r * 0.92f);
        p.cubicTo(cx - r * 0.55f, cy + r * 0.92f, cx - r * 0.95f, cy + r * 0.45f,
                cx - r * 0.78f, cy - r * 0.28f);
        p.close();
        c.drawPath(p, paint);
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(cx - r * 0.34f, cy + r * 0.05f, r * 0.1f, paint);
        c.drawCircle(cx + r * 0.34f, cy + r * 0.05f, r * 0.1f, paint);
        paint.setStyle(Paint.Style.STROKE);
        // ω mouth
        c.drawArc(new RectF(cx - r * 0.3f, cy + r * 0.28f,
                cx, cy + r * 0.58f), 20, 140, false, paint);
        c.drawArc(new RectF(cx, cy + r * 0.28f,
                cx + r * 0.3f, cy + r * 0.58f), 20, 140, false, paint);
    }

    /** 纪录片： telescope on tripod with a star. */
    private void drawTelescope(Canvas c, float cx, float cy, float r) {
        // tube, tilted up-right
        Path tube = new Path();
        tube.moveTo(cx - r * 0.72f, cy + r * 0.28f);
        tube.lineTo(cx + r * 0.42f, cy - r * 0.72f);
        tube.lineTo(cx + r * 0.78f, cy - r * 0.38f);
        tube.lineTo(cx - r * 0.36f, cy + r * 0.62f);
        tube.close();
        c.drawPath(tube, paint);
        c.drawLine(cx + r * 0.28f, cy - r * 0.58f, cx + r * 0.62f, cy - r * 0.24f, paint);
        // mount + tripod
        c.drawLine(cx - r * 0.28f, cy + r * 0.42f, cx - r * 0.28f, cy + r * 0.62f, paint);
        c.drawLine(cx - r * 0.28f, cy + r * 0.62f, cx - r * 0.72f, cy + r * 1.02f, paint);
        c.drawLine(cx - r * 0.28f, cy + r * 0.62f, cx + r * 0.16f, cy + r * 1.02f, paint);
        // star
        paint.setStyle(Paint.Style.FILL);
        float sx = cx + r * 0.78f, sy = cy - r * 0.88f, sr = r * 0.16f;
        Path star = new Path();
        star.moveTo(sx, sy - sr);
        star.quadTo(sx + sr * 0.25f, sy - sr * 0.25f, sx + sr, sy);
        star.quadTo(sx + sr * 0.25f, sy + sr * 0.25f, sx, sy + sr);
        star.quadTo(sx - sr * 0.25f, sy + sr * 0.25f, sx - sr, sy);
        star.quadTo(sx - sr * 0.25f, sy - sr * 0.25f, sx, sy - sr);
        star.close();
        c.drawPath(star, paint);
        paint.setStyle(Paint.Style.STROKE);
    }

    /** 搜索： magnifier. */
    private void drawSearch(Canvas c, float cx, float cy, float r) {
        c.drawCircle(cx - r * 0.2f, cy - r * 0.2f, r * 0.66f, paint);
        c.drawLine(cx + r * 0.3f, cy + r * 0.3f, cx + r * 0.88f, cy + r * 0.88f, paint);
    }

    /** 历史： clock with counter-clockwise arrow. */
    private void drawHistory(Canvas c, float cx, float cy, float r) {
        RectF arc = new RectF(cx - r * 0.92f, cy - r * 0.92f,
                cx + r * 0.92f, cy + r * 0.92f);
        c.drawArc(arc, -55, 300, false, paint);
        // arrowhead at arc start (top-right, pointing back)
        double ang = Math.toRadians(-55);
        float ax = cx + (float) (Math.cos(ang) * r * 0.92f);
        float ay = cy + (float) (Math.sin(ang) * r * 0.92f);
        Path head = new Path();
        head.moveTo(ax - r * 0.34f, ay - r * 0.02f);
        head.lineTo(ax + r * 0.04f, ay - r * 0.3f);
        head.lineTo(ax + r * 0.1f, ay + r * 0.16f);
        c.drawPath(head, paint);
        // hands
        c.drawLine(cx, cy, cx, cy - r * 0.52f, paint);
        c.drawLine(cx, cy, cx + r * 0.4f, cy + r * 0.22f, paint);
    }

    /** 收藏： heart outline. */
    private void drawHeart(Canvas c, float cx, float cy, float r) {
        Path p = new Path();
        p.moveTo(cx, cy + r * 0.88f);
        p.cubicTo(cx - r * 1.12f, cy + r * 0.08f, cx - r * 0.82f, cy - r * 0.95f,
                cx, cy - r * 0.3f);
        p.cubicTo(cx + r * 0.82f, cy - r * 0.95f, cx + r * 1.12f, cy + r * 0.08f,
                cx, cy + r * 0.88f);
        p.close();
        c.drawPath(p, paint);
    }

    /** 设置： gear outline. */
    private void drawGear(Canvas c, float cx, float cy, float r) {
        Path p = new Path();
        int teeth = 8;
        for (int i = 0; i < teeth; i++) {
            double a0 = i * Math.PI * 2 / teeth;
            double step = Math.PI * 2 / teeth;
            // tooth: out, across, in, valley
            float[][] pts = {
                    {0.72f, 0.00f}, {1.0f, 0.18f}, {1.0f, 0.42f}, {0.72f, 0.60f}};
            for (float[] pt : pts) {
                double ang = a0 + step * pt[1];
                float x = cx + (float) (Math.cos(ang) * r * pt[0]);
                float y = cy + (float) (Math.sin(ang) * r * pt[0]);
                if (i == 0 && pt[1] == 0f) p.moveTo(x, y); else p.lineTo(x, y);
            }
        }
        p.close();
        c.drawPath(p, paint);
        c.drawCircle(cx, cy, r * 0.34f, paint);
    }

    /** 其他分类： four rounded tiles. */
    private void drawGrid(Canvas c, float cx, float cy, float r) {
        float s = r * 0.76f, g = r * 0.2f;
        float[][] pos = {{-s - g / 2, -s - g / 2}, {g / 2, -s - g / 2},
                {-s - g / 2, g / 2}, {g / 2, g / 2}};
        for (float[] xy : pos) {
            RectF box = new RectF(cx + xy[0], cy + xy[1],
                    cx + xy[0] + s, cy + xy[1] + s);
            c.drawRoundRect(box, r * 0.16f, r * 0.16f, paint);
        }
    }
}
