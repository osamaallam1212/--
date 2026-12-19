package app.htmlapp;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.style.LineHeightSpan;
import android.text.style.ReplacementSpan;

/** Text spans that reproduce the web CSS exactly. */
final class Spans {
    private Spans() {}

    /** CSS line-height: every line box gets exactly h pixels, the extra split above and below (half-leading). */
    static final class LH implements LineHeightSpan {
        final int h;

        LH(int h) { this.h = h; }

        @Override
        public void chooseHeight(CharSequence text, int start, int end, int spanstartv, int lineHeight, Paint.FontMetricsInt fm) {
            int orig = fm.descent - fm.ascent;
            if (orig <= 0) return;
            int diff = h - orig;
            int up = diff / 2;
            fm.ascent -= up;
            fm.descent += diff - up;
            fm.top = fm.ascent;
            fm.bottom = fm.descent;
        }
    }

    /** A hidden word (memorisation test): a soft rounded block the size of the word. */
    static final class Hidden extends ReplacementSpan {
        final int color;
        final float rad;
        private final RectF r = new RectF();

        Hidden(int color, float rad) { this.color = color; this.rad = rad; }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                Paint.FontMetricsInt f = paint.getFontMetricsInt();
                fm.ascent = f.ascent; fm.descent = f.descent; fm.top = f.top; fm.bottom = f.bottom;
            }
            return Math.round(paint.measureText(text, start, end));
        }

        @Override
        public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            float w = paint.measureText(text, start, end);
            Paint.FontMetrics f = paint.getFontMetrics();
            int old = paint.getColor();
            Paint.Style st = paint.getStyle();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            r.set(x, y + f.ascent * .72f, x + w, y + f.descent * .55f);
            c.drawRoundRect(r, rad, rad, paint);
            paint.setColor(old);
            paint.setStyle(st);
        }
    }

    /** Web <mark>: tinted rounded background, bold coloured text, 3px side padding. */
    static final class Mark extends ReplacementSpan {
        final int fg, bg;
        final float rad, pad;
        private final RectF r = new RectF();

        Mark(int fg, int bg, float rad, float pad) { this.fg = fg; this.bg = bg; this.rad = rad; this.pad = pad; }

        private Paint bold(Paint p) {
            Paint b = new Paint(p);
            b.setTypeface(Typeface.create(p.getTypeface(), Typeface.BOLD));
            return b;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            Paint b = bold(paint);
            if (fm != null) {
                Paint.FontMetricsInt f = b.getFontMetricsInt();
                fm.ascent = f.ascent; fm.descent = f.descent; fm.top = f.top; fm.bottom = f.bottom;
            }
            return Math.round(b.measureText(text, start, end) + 2 * pad);
        }

        @Override
        public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
            Paint b = bold(paint);
            float w = b.measureText(text, start, end);
            Paint.FontMetrics f = b.getFontMetrics();
            b.setColor(bg);
            b.setStyle(Paint.Style.FILL);
            b.clearShadowLayer();
            r.set(x, y + f.ascent, x + w + 2 * pad, y + f.descent);
            c.drawRoundRect(r, rad, rad, b);
            b.setColor(fg);
            c.drawText(text, start, end, x + pad, y, b);
        }
    }
}
