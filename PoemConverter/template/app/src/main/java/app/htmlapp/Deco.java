package app.htmlapp;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.Layout;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Draws under the text: the white card (web "main"), search outlines, the current-line band and the
 * current-word box. The band and the box glide from the previous line/word to the new one.
 * Also gives each line its spacing (card padding, web wave margins with CSS margin collapsing).
 */
final class Deco extends RecyclerView.ItemDecoration {
    private final MainActivity a;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF(), from = new RectF(), to = new RectF(), tmp = new RectF();
    private final Path path = new Path();
    private DashPathEffect dash;

    int wCur = -1, wPrev = -1, lCur = -1, lPrev = -1, pick = -1;
    private long wT0, lT0, pT0;

    Deco(MainActivity a) { this.a = a; }

    void setWord(int w, boolean anim) {
        if (w == wCur) return;
        wPrev = anim ? wCur : -1;
        wCur = w;
        wT0 = SystemClock.uptimeMillis();
    }

    void setLine(int l, boolean anim) {
        if (l == lCur) return;
        lPrev = anim ? lCur : -1;
        lCur = l;
        lT0 = SystemClock.uptimeMillis();
    }

    void setPick(int l) {
        pick = l;
        pT0 = SystemClock.uptimeMillis();
        a.rv.invalidate();
    }

    private static float ease(float f) { float g = 1f - f; return 1f - g * g * g; }

    // ------------------------------------------------------------------ spacing

    private int marginTopPx(int i) { return (int) Math.round(a.Z.topEm(i) * a.fontPx()); }
    private int marginBottomPx(int i) { return (int) Math.round(a.Z.bottomEm(i) * a.fontPx()); }

    private static int collapse(int x, int y) {
        if (x >= 0 && y >= 0) return Math.max(x, y);
        if (x < 0 && y < 0) return Math.min(x, y);
        return x + y;
    }

    @Override
    public void getItemOffsets(@NonNull Rect out, @NonNull View v, @NonNull RecyclerView rv, @NonNull RecyclerView.State st) {
        int pos = rv.getChildAdapterPosition(v);
        if (pos == RecyclerView.NO_POSITION) pos = rv.getChildLayoutPosition(v);
        if (pos < 2) return;
        int i = pos - 2;
        PoemData p = a.p;
        out.left = a.dp(8);
        out.right = a.dp(8);
        if (i == 0) out.top = a.dp(24);
        if (i == p.n - 1) out.bottom = a.dp(14);
        if (a.pip != null && a.pip.in) {               // floating window: tight, even spacing - the wave gap / up / down are for the full screen
            if (p.words[i] != null) out.bottom += a.pip.gapPx();
            return;
        }
        if (p.words[i] == null || !a.Z.on) return;
        int top = marginTopPx(i), bot = marginBottomPx(i);
        if (i > 0 && p.words[i - 1] != null) {
            int pb = marginBottomPx(i - 1);
            top = collapse(pb, top) - pb;
        }
        out.top += top;
        out.bottom += bot;
    }

    // ------------------------------------------------------------------ geometry

    boolean lineRect(int i, RectF o) {
        if (i < 0) return false;
        View ch = a.lm.findViewByPosition(i + 2);
        if (!(ch instanceof LineView.Frame)) return false;
        LineView tv = ((LineView.Frame) ch).tv;
        float x = ch.getLeft() + ch.getTranslationX() + tv.getLeft() + tv.getTranslationX();
        float y = ch.getTop() + ch.getTranslationY() + tv.getTop() + tv.getTranslationY();
        o.set(x, y, x + tv.getWidth(), y + tv.getHeight());
        return tv.getWidth() > 0;
    }

    boolean wordRect(int w, RectF o) {
        PoemData p = a.p;
        if (w < 0 || w >= p.wLine.length) return false;
        int i = p.wLine[w], k = p.wIdx[w];
        View ch = a.lm.findViewByPosition(i + 2);
        if (!(ch instanceof LineView.Frame)) return false;
        LineView tv = ((LineView.Frame) ch).tv;
        Layout lay = tv.getLayout();
        if (lay == null || tv.line != i || k >= tv.ws.length) return false;
        path.reset();
        lay.getSelectionPath(tv.ws[k], tv.we[k], path);
        path.computeBounds(tmp, true);
        if (tmp.width() <= 0) return false;
        int li = lay.getLineForOffset(tv.ws[k]);
        float base = lay.getLineBaseline(li);
        Paint.FontMetrics fm = tv.getPaint().getFontMetrics();
        float ox = ch.getLeft() + ch.getTranslationX() + tv.getLeft() + tv.getTranslationX() + tv.getTotalPaddingLeft();
        float oy = ch.getTop() + ch.getTranslationY() + tv.getTop() + tv.getTranslationY() + tv.getTotalPaddingTop();
        o.set(ox + tmp.left, oy + base + fm.ascent, ox + tmp.right, oy + base + fm.descent);
        return true;
    }

    private static void lerp(RectF a0, RectF b0, float f, RectF o) {
        o.set(a0.left + (b0.left - a0.left) * f, a0.top + (b0.top - a0.top) * f,
                a0.right + (b0.right - a0.right) * f, a0.bottom + (b0.bottom - a0.bottom) * f);
    }

    // ------------------------------------------------------------------ floating window: nothing but the pair

    /** Safety net on top of the per-line alpha: while the window shows a pair, paint the card colour over everything else. */
    @Override
    public void onDrawOver(@NonNull Canvas c, @NonNull RecyclerView rv, @NonNull RecyclerView.State st) {
        if (a.pip == null || !a.pip.pair()) return;
        float top = Float.MAX_VALUE, bottom = -Float.MAX_VALUE, cardBottom = rv.getHeight();
        for (int i = 0; i < rv.getChildCount(); i++) {
            View ch = rv.getChildAt(i);
            int pos = rv.getChildAdapterPosition(ch);
            if (pos == a.p.n + 1) cardBottom = Math.min(cardBottom, a.lm.getDecoratedBottom(ch) + ch.getTranslationY());
            if (!(ch instanceof LineView.Frame)) continue;
            if (ch.getAlpha() <= .02f) continue;
            top = Math.min(top, a.lm.getDecoratedTop(ch) + ch.getTranslationY());
            bottom = Math.max(bottom, a.lm.getDecoratedBottom(ch) + ch.getTranslationY());
        }
        if (bottom < 0) return;
        fill.setColor(a.th.card);
        float l = rv.getPaddingLeft(), r = rv.getWidth() - rv.getPaddingRight();
        if (bottom < cardBottom) c.drawRect(l, bottom, r, cardBottom, fill);
        if (top > 0) c.drawRect(l, 0, r, top, fill);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    public void onDraw(@NonNull Canvas c, @NonNull RecyclerView rv, @NonNull RecyclerView.State st) {
        Themes.T th = a.th;
        PoemData p = a.p;
        long now = SystemClock.uptimeMillis();
        boolean more = false;

        // the card behind the poem
        float top = Float.NaN, bottom = Float.NaN;
        int minPos = Integer.MAX_VALUE, maxPos = -1;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View ch = rv.getChildAt(i);
            int pos = rv.getChildAdapterPosition(ch);
            if (pos == RecyclerView.NO_POSITION) continue;
            if (pos >= 2) { minPos = Math.min(minPos, pos); maxPos = Math.max(maxPos, pos); }
            if (pos == 2) top = a.lm.getDecoratedTop(ch) + ch.getTranslationY() + a.dp(10);
            if (pos == p.n + 1) bottom = a.lm.getDecoratedBottom(ch) + ch.getTranslationY();
        }
        if (maxPos >= 2) {
            if (Float.isNaN(top)) top = -a.dp(400);
            if (Float.isNaN(bottom)) bottom = rv.getHeight() + a.dp(400);
            fill.setColor(th.card);
            r.set(rv.getPaddingLeft(), top, rv.getWidth() - rv.getPaddingRight(), bottom);
            c.drawRoundRect(r, a.dp(20), a.dp(20), fill);
        }

        // picked line (line panel open)
        if (pick >= 0 && lineRect(pick, r)) {
            float f = Math.min(1f, (now - pT0) / 260f);
            if (f < 1f) more = true;
            fill.setColor(Kit.alpha(th.ac, .16f * ease(f)));
            c.drawRoundRect(r, a.dp(12), a.dp(12), fill);
        }

        // current line band
        if (a.trBand && lCur >= 0 && lineRect(lCur, to)) {
            float f = Math.min(1f, (now - lT0) / (300f / a.spTrack));
            boolean hasFrom = f < 1f && lPrev >= 0 && lineRect(lPrev, from);
            float e = ease(f);
            if (hasFrom) lerp(from, to, e, r); else r.set(to);
            if (th.bp > 0) r.inset(-a.dp(th.bp), -a.dp(th.bp) / 2f);
            fill.setColor(Kit.alpha(th.bd, th.ba * (hasFrom || f >= 1f ? 1f : e)));
            c.drawRoundRect(r, a.dp(12), a.dp(12), fill);
            if (f < 1f) more = true;
        }

        // search outlines
        if (a.hits.length > 0) {
            for (int i = 0; i < rv.getChildCount(); i++) {
                View ch = rv.getChildAt(i);
                if (!(ch instanceof LineView.Frame)) continue;
                int li = ((LineView.Frame) ch).tv.line;
                if (li < 0 || !a.isHit(li)) continue;
                if (!lineRect(li, r)) continue;
                boolean act = a.isAct(li);
                float sw = act ? a.dp(2) : Math.max(1, a.dp(1));
                line.setStyle(Paint.Style.STROKE);
                line.setStrokeWidth(sw);
                if (act) line.setPathEffect(null);
                else {
                    if (dash == null) dash = new DashPathEffect(new float[]{a.dp(4), a.dp(3)}, 0);
                    line.setPathEffect(dash);
                }
                line.setColor(act ? th.ac : Kit.alpha(th.ac, .6f));
                r.inset(-sw / 2f, -sw / 2f);
                c.drawRoundRect(r, a.dp(12) + sw / 2f, a.dp(12) + sw / 2f, line);
            }
        }

        // current word box
        if (a.trBox && wCur >= 0 && wordRect(wCur, to)) {
            float f = Math.min(1f, (now - wT0) / (220f / a.spTrack));
            boolean hasFrom = f < 1f && wPrev >= 0 && wordRect(wPrev, from);
            float e = ease(f);
            if (hasFrom) lerp(from, to, e, r); else r.set(to);
            fill.setColor(hasFrom || f >= 1f ? th.hl : Kit.alpha(th.hl, e));
            c.drawRoundRect(r, a.dp(6), a.dp(6), fill);
            if (f < 1f) more = true;
        }

        if (more) rv.postInvalidateOnAnimation();
    }
}
