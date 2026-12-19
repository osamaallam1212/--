package app.htmlapp;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** Position 0 = title header, 1 = space under the sticky bars, 2.. = poem lines (gap lines included). */
final class ReaderAdapter extends RecyclerView.Adapter<ReaderAdapter.VH> {
    static final int HEAD = 0, SPACE = 1, GAP = 2, LINE = 3;
    static final Object STYLE = new Object();

    private final MainActivity a;

    ReaderAdapter(MainActivity a) {
        this.a = a;
        setHasStableIds(true);
    }

    static final class VH extends RecyclerView.ViewHolder {
        LineView.Frame fr;
        TextView title, sub;

        VH(View v) { super(v); }
    }

    @Override public int getItemCount() { return a.p.n + 2; }

    @Override public long getItemId(int pos) { return pos; }

    @Override
    public int getItemViewType(int pos) {
        if (pos == 0) return HEAD;
        if (pos == 1) return SPACE;
        return a.p.words[pos - 2] == null ? GAP : LINE;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (type == HEAD) {
            LinearLayout box = new LinearLayout(a);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setLayoutParams(lp);
            VH h = new VH(box);
            h.title = new TextView(a);
            h.title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 32);
            h.title.setTypeface(Typeface.DEFAULT_BOLD);
            h.sub = new TextView(a);
            h.sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.4f);
            box.addView(h.title);
            LinearLayout.LayoutParams sl = Kit.mw();
            sl.topMargin = a.dp(6);
            box.addView(h.sub, sl);
            return h;
        }
        if (type == SPACE || type == GAP) {
            View v = new View(a);
            v.setLayoutParams(lp);
            return new VH(v);
        }
        LineView.Frame fr = new LineView.Frame(a);
        fr.setLayoutParams(lp);
        VH h = new VH(fr);
        h.fr = fr;
        return h;
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos, @NonNull List<Object> payloads) {
        onBindViewHolder(h, pos);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos) {
        Themes.T th = a.th;
        int type = getItemViewType(pos);
        if (type == HEAD) {
            h.itemView.setPadding(a.dp(10), a.dp(48) + a.camPx(), a.dp(10), a.dp(12));
            h.title.setText(a.p.title);
            h.title.setTextColor(th.tx);
            h.sub.setText(a.subText());
            h.sub.setTextColor(th.mu);
            int dir = a.p.rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR;
            h.title.setTextDirection(dir);
            h.sub.setTextDirection(dir);
            return;
        }
        if (type == SPACE) {
            setH(h.itemView, a.spaceH());
            return;
        }
        int line = pos - 2;
        if (type == GAP) {
            setH(h.itemView, Math.round(a.fontPx() * (a.poemMode ? 2.4f : 1.4f)));
            return;
        }
        bindLine(h.fr, line, th);
    }

    private static void setH(View v, int px) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp.height != px) {
            lp.height = px;
            v.setLayoutParams(lp);
        }
    }

    void bindLine(LineView.Frame fr, int line, Themes.T th) {
        LineView tv = fr.tv;
        PoemData p = a.p;
        String[] w = p.words[line];
        tv.line = line;
        float fpx = a.fontPx() * (a.pip != null ? a.pip.lineScale(line) : 1f);   // floating window: a line wider than the window is shrunk on its own
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, fpx);
        tv.setTextColor(th.tx);
        tv.setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(2));
        tv.setTextDirection(p.rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
        if (th.dark && a.glow) tv.setShadowLayer(fpx * .55f * .85f, 0f, 0f, Kit.alpha(th.tx, .3f));
        else tv.setShadowLayer(0f, 0f, 0f, 0);

        StringBuilder b = new StringBuilder();
        if (tv.ws.length != w.length) { tv.ws = new int[w.length]; tv.we = new int[w.length]; }
        for (int k = 0; k < w.length; k++) {
            if (k > 0) b.append(' ');
            tv.ws[k] = b.length();
            b.append(w[k]);
            tv.we[k] = b.length();
        }
        SpannableString s = new SpannableString(b.toString());
        s.setSpan(new Spans.LH(Math.round(fpx * 2.1f)), 0, s.length(), Spannable.SPAN_INCLUSIVE_INCLUSIVE);
        int[] hw = a.hitWordsOf(line);
        if (hw != null) for (int k : hw) {
            if (k < 0 || k >= w.length) continue;
            s.setSpan(new ForegroundColorSpan(th.mk), tv.ws[k], tv.we[k], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.setSpan(new StyleSpan(Typeface.BOLD), tv.ws[k], tv.we[k], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int hide = a.memoHide(line);
        if (hide != 0) {
            int col = Kit.alpha(th.mu, th.dark ? .32f : .26f);
            for (int k = 0; k < w.length; k++) {
                if (hide == 1 || Features.memoWordHidden(line, k, w[k])) {
                    s.setSpan(new Spans.Hidden(col, a.dp(7)), tv.ws[k], tv.we[k], Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        tv.setText(s, TextView.BufferType.SPANNABLE);
        tv.setSelectableOnce(!a.nosel);
        fr.gravityNormal = a.poemMode ? Gravity.CENTER_HORIZONTAL : Gravity.START;
        Wave z = a.Z;
        fr.side = (z.on && z.side != null && line < z.side.length) ? z.side[line] : 0;
        fr.off = z.off / 100f;
        fr.requestLayout();
        fr.setAlpha(a.pip != null && a.pip.pair() ? 0f : 1f);   // floating window: Pip.applyAlpha() sets the real value before the frame is drawn
    }

    @Override
    public void onViewAttachedToWindow(@NonNull VH h) {
        // selectable TextViews inside a RecyclerView lose selection ability after recycling; this re-arms it
        if (h.fr != null && !a.nosel) {
            h.fr.tv.setEnabled(false);
            h.fr.tv.setEnabled(true);
        }
    }
}
