package app.htmlapp;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.core.graphics.PathParser;

import java.util.HashMap;

/** Draws the same line icons as the web tool (24x24 grid, stroke 2, round caps). */
final class IconDrawable extends Drawable {
    private static final HashMap<String, Path[]> CACHE = new HashMap<>();
    private final Path[] paths;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final int size;

    IconDrawable(String name, int color) { this(name, color, -1); }

    IconDrawable(String name, int color, int sizePx) {
        size = sizePx;
        paths = load(name);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
    }

    private static synchronized Path[] load(String name) {
        Path[] p = CACHE.get(name);
        if (p != null) return p;
        String[] ds = Icons.get(name);
        java.util.ArrayList<Path> list = new java.util.ArrayList<>();
        for (String d : ds) {
            try {
                Path x = PathParser.createPathFromPathData(d);
                if (x != null) list.add(x);
            } catch (RuntimeException ignored) { }
        }
        p = list.toArray(new Path[0]);
        CACHE.put(name, p);
        return p;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float s = Math.min(b.width(), b.height()) / 24f;
        c.save();
        c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
        c.scale(s, s);
        paint.setStrokeWidth(2f);
        for (Path p : paths) c.drawPath(p, paint);
        c.restore();
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    void setColor(int c) { paint.setColor(c); invalidateSelf(); }
    @Override public void setAlpha(int a) { paint.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
