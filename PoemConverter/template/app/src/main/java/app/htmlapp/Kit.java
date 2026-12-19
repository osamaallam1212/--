package app.htmlapp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.WeakHashMap;
import java.util.function.IntConsumer;

/** Small UI kit: the web tool's controls (switches, segments, steppers, sliders...) drawn natively, with animation. */
final class Kit {
    private Kit() {}

    static final PathInterpolator EASE = new PathInterpolator(.2f, .8f, .2f, 1f);
    static final PathInterpolator EASE_IO = new PathInterpolator(.4f, 0f, .2f, 1f);
    static final PathInterpolator SCROLL = new PathInterpolator(.25f, .1f, .25f, 1f);
    private static final ArgbEvaluator ARGB = new ArgbEvaluator();

    static int alpha(int color, float a) {
        return (color & 0x00ffffff) | (Math.max(0, Math.min(255, Math.round(a * 255))) << 24);
    }

    static int mix(int a, int b, float t) { return (Integer) ARGB.evaluate(t, a, b); }

    static GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        return g;
    }

    static GradientDrawable stroke(int fill, int strokeColor, int w, float r) {
        GradientDrawable g = round(fill, r);
        g.setStroke(w, strokeColor);
        return g;
    }

    /** Pressed feel: shrink a little on touch, spring back on release. */
    static void press(View v) {
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                x.animate().scaleX(.93f).scaleY(.93f).setDuration(110).setInterpolator(EASE).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                x.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(2.2f)).start();
            }
            return false;
        });
    }

    static void haptic(View v) {
        try { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ expand / collapse

    private static final WeakHashMap<View, ValueAnimator> RUN = new WeakHashMap<>();

    static void expand(final View v, int width) {
        ValueAnimator old = RUN.remove(v);
        if (old != null) old.cancel();
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        boolean wasGone = v.getVisibility() != View.VISIBLE;
        int from = wasGone ? 0 : v.getHeight();
        v.setVisibility(View.VISIBLE);
        v.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, width), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int to = v.getMeasuredHeight();
        if (wasGone) v.setAlpha(0f);
        final float a0 = v.getAlpha();
        lp.height = from;
        v.setLayoutParams(lp);
        ValueAnimator an = ValueAnimator.ofInt(from, to);
        an.setDuration(320);
        an.setInterpolator(EASE);
        an.addUpdateListener(x -> {
            lp.height = (int) x.getAnimatedValue();
            v.setAlpha(a0 + (1f - a0) * Math.min(1f, x.getAnimatedFraction() * 1.4f));
            v.setLayoutParams(lp);
        });
        an.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setAlpha(1f);
                v.setLayoutParams(lp);
                RUN.remove(v);
            }
        });
        RUN.put(v, an);
        an.start();
    }

    static void collapse(final View v) {
        ValueAnimator old = RUN.remove(v);
        if (old != null) old.cancel();
        if (v.getVisibility() != View.VISIBLE) return;
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        int from = v.getHeight();
        final float a0 = v.getAlpha();
        ValueAnimator an = ValueAnimator.ofInt(from, 0);
        an.setDuration(260);
        an.setInterpolator(EASE);
        an.addUpdateListener(x -> {
            lp.height = (int) x.getAnimatedValue();
            v.setAlpha(a0 * (1f - Math.min(1f, x.getAnimatedFraction() * 1.6f)));
            v.setLayoutParams(lp);
        });
        an.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                v.setVisibility(View.GONE);
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setLayoutParams(lp);
                RUN.remove(v);
            }
        });
        RUN.put(v, an);
        an.start();
    }

    /** Children rise in one after another (like the web settings sections). */
    static void stagger(ViewGroup g) {
        int n = g.getChildCount();
        float d = g.getResources().getDisplayMetrics().density;
        for (int i = 0; i < n; i++) {
            View c = g.getChildAt(i);
            c.setAlpha(0f);
            c.setTranslationY(10 * d);
            c.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(i, 8) * 35L)
                    .setDuration(380).setInterpolator(EASE).start();
        }
    }

    // ------------------------------------------------------------------ custom views

    /** The web switch: 46x28 pill, a white knob that slides, colour fades from line colour to accent. */
    static final class Toggle extends View {
        boolean on;
        float f;
        int cOff = Color.LTGRAY, cOn = Color.BLUE;
        private ValueAnimator an;
        private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float d;

        Toggle(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void set(boolean v, boolean anim) {
            on = v;
            float to = v ? 1f : 0f;
            if (an != null) an.cancel();
            if (!anim) { f = to; invalidate(); return; }
            an = ValueAnimator.ofFloat(f, to);
            an.setDuration(280);
            an.setInterpolator(EASE);
            an.addUpdateListener(x -> { f = (float) x.getAnimatedValue(); invalidate(); });
            an.start();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(Math.round(46 * d), Math.round(28 * d));
        }

        @Override
        protected void onDraw(Canvas c) {
            float W = getWidth(), H = getHeight();
            pt.clearShadowLayer();
            pt.setColor(mix(cOff, cOn, f));
            r.set(0, 0, W, H);
            c.drawRoundRect(r, H / 2, H / 2, pt);
            float rad = 11 * d, s = 3 * d + rad, e = W - 3 * d - rad;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            float x = rtl ? e - (e - s) * f : s + (e - s) * f;
            pt.setColor(Color.WHITE);
            pt.setShadowLayer(2.5f * d, 0, d, 0x55000000);
            c.drawCircle(x, H / 2, rad, pt);
        }
    }

    /** Segmented buttons with a sliding accent pill. action = buttons that just flash (no selection). */
    static final class Seg extends LinearLayout {
        final ArrayList<TextView> items = new ArrayList<>();
        int sel;
        final boolean action;
        IntConsumer cb;
        int ac, on, tx;
        private float il, ir, ia;
        private boolean placed;
        private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private ValueAnimator an;

        Seg(Context c, String[] labels, int sel, boolean action, int ac, int on, int tx, int ln, IntConsumer cb) {
            super(c);
            this.sel = sel;
            this.action = action;
            this.cb = cb;
            this.ac = ac; this.on = on; this.tx = tx;
            float d = c.getResources().getDisplayMetrics().density;
            setOrientation(HORIZONTAL);
            setWillNotDraw(false);
            setBackground(stroke(Color.TRANSPARENT, ln, Math.max(1, Math.round(d)), 14 * d));
            setClipToOutline(true);
            for (int i = 0; i < labels.length; i++) {
                final int k = i;
                TextView t = new TextView(c);
                t.setText(labels[i]);
                t.setGravity(Gravity.CENTER);
                t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.4f);
                t.setPadding(Math.round(6 * d), Math.round(8 * d), Math.round(6 * d), Math.round(8 * d));
                t.setOnClickListener(v -> pick(k, true));
                items.add(t);
                addView(t, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            colors();
        }

        void colors() {
            for (int i = 0; i < items.size(); i++) items.get(i).setTextColor(!action && i == sel ? on : tx);
        }

        void pick(int k, boolean user) {
            if (action) {
                flash(k);
                if (user && cb != null) cb.accept(k);
                return;
            }
            int from = sel;
            sel = k;
            colors();
            slide(from, k);
            if (user && cb != null) cb.accept(k);
        }

        private void slide(int from, int to) {
            if (an != null) an.cancel();
            if (to < 0 || to >= items.size()) { invalidate(); return; }
            final View t = items.get(to);
            final float l0 = il, r0 = ir, tl = t.getLeft(), tr = t.getRight();
            if (from < 0 || !placed) { il = tl; ir = tr; ia = 1f; invalidate(); return; }
            an = ValueAnimator.ofFloat(0f, 1f);
            an.setDuration(300);
            an.setInterpolator(EASE);
            an.addUpdateListener(x -> {
                float f = x.getAnimatedFraction();
                il = l0 + (tl - l0) * f;
                ir = r0 + (tr - r0) * f;
                invalidate();
            });
            an.start();
        }

        private void flash(int k) {
            if (an != null) an.cancel();
            View t = items.get(k);
            il = t.getLeft(); ir = t.getRight(); ia = 1f;
            items.get(k).setTextColor(on);
            final TextView tv = items.get(k);
            an = ValueAnimator.ofFloat(1f, 0f);
            an.setDuration(520);
            an.setInterpolator(EASE_IO);
            an.addUpdateListener(x -> {
                ia = (float) x.getAnimatedValue();
                tv.setTextColor(mix(tx, on, ia));
                invalidate();
            });
            an.start();
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r2, int b) {
            super.onLayout(changed, l, t, r2, b);
            if (!action && sel >= 0 && sel < items.size() && (!placed || changed)) {
                View v = items.get(sel);
                il = v.getLeft(); ir = v.getRight();
            }
            placed = true;
        }

        @Override
        protected void onDraw(Canvas c) {
            boolean show = action ? ia > 0.01f && ir > il : sel >= 0;
            if (show) {
                pt.setColor(action ? alpha(ac, ia) : ac);
                r.set(il, 0, ir, getHeight());
                float rad = getResources().getDisplayMetrics().density * 13;
                c.drawRoundRect(r, rad, rad, pt);
            }
            super.onDraw(c);
        }

    }

    /** Wrapping row, centred, like the web player bar (flex-wrap + justify-content:center). MATCH_PARENT children take a full row. */
    static final class Flow extends ViewGroup {
        private final int gap;
        private int[] rowOf, xOf;
        private int[] rowY, rowH, rowW;

        Flow(Context c, int gap) {
            super(c);
            this.gap = gap;
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws) - getPaddingLeft() - getPaddingRight();
            int n = getChildCount();
            rowOf = new int[n]; xOf = new int[n];
            rowY = new int[n + 1]; rowH = new int[n + 1]; rowW = new int[n + 1];
            int row = 0, x = 0;
            for (int i = 0; i < n; i++) {
                View c = getChildAt(i);
                if (c.getVisibility() == GONE) { rowOf[i] = -1; continue; }
                LayoutParams lp = c.getLayoutParams();
                boolean full = lp.width == LayoutParams.MATCH_PARENT;
                // مقاس محدد (زي زر التشغيل) لازم يتحترم، وإلا الأيقونة اللي مالهاش مقاس داخلي بتتقاس صفر وتختفي
                int wsC = full ? MeasureSpec.makeMeasureSpec(W, MeasureSpec.EXACTLY)
                        : lp.width > 0 ? MeasureSpec.makeMeasureSpec(Math.min(lp.width, W), MeasureSpec.EXACTLY)
                        : MeasureSpec.makeMeasureSpec(W, MeasureSpec.AT_MOST);
                int hsC = lp.height > 0 ? MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY) : MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                c.measure(wsC, hsC);
                int cw = c.getMeasuredWidth();
                if (x > 0 && (full || x + gap + cw > W)) { row++; x = 0; }
                if (x > 0) x += gap;
                rowOf[i] = row; xOf[i] = x;
                x += cw;
                rowW[row] = x;
                rowH[row] = Math.max(rowH[row], c.getMeasuredHeight());
                if (full) { row++; x = 0; }
            }
            int rows = x == 0 ? row : row + 1;
            int y = getPaddingTop();
            for (int r = 0; r < rows; r++) { rowY[r] = y; y += rowH[r] + (r < rows - 1 ? gap : 0); }
            y += getPaddingBottom();
            setMeasuredDimension(MeasureSpec.getSize(ws), resolveSize(y, hs));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int W = r - l - getPaddingLeft() - getPaddingRight();
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < getChildCount(); i++) {
                if (rowOf == null || i >= rowOf.length || rowOf[i] < 0) continue;
                View c = getChildAt(i);
                int row = rowOf[i];
                int off = (W - rowW[row]) / 2;
                int cw = c.getMeasuredWidth(), ch = c.getMeasuredHeight();
                int x = rtl ? getPaddingLeft() + W - off - xOf[i] - cw : getPaddingLeft() + off + xOf[i];
                int y = rowY[row] + (rowH[row] - ch) / 2;
                c.layout(x, y, x + cw, y + ch);
            }
        }
    }

    /** FrameLayout with a maximum height (the web max-height). */
    static final class MaxFrame extends FrameLayout {
        int maxH;

        MaxFrame(Context c, int maxH) { super(c); this.maxH = maxH; }

        @Override
        protected void onMeasure(int w, int h) {
            int mode = MeasureSpec.getMode(h), size = MeasureSpec.getSize(h);
            if (mode == MeasureSpec.UNSPECIFIED || size > maxH) h = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
            super.onMeasure(w, h);
        }
    }

    // ------------------------------------------------------------------ builders used by sheets / panels

    static TextView text(MainActivity a, String s, float sizeDp, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp);
        t.setTextColor(color);
        return t;
    }

    static LinearLayout.LayoutParams mw() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams lp, MainActivity a, float t, float s, float b) {
        lp.setMargins(a.dp(s), a.dp(t), a.dp(s), a.dp(b));
        return lp;
    }

    /** .h2a-k : muted label row with an optional value on the other side. */
    static LinearLayout label(MainActivity a, String left, String right) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        TextView l = text(a, left, 13.6f, a.th.mu);
        r.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (right != null) {
            TextView v = text(a, right, 13.6f, a.th.mu);
            v.setTag("v");
            r.addView(v);
        }
        r.setLayoutParams(margins(mw(), a, 14, 4, 8));
        return r;
    }

    static TextView labelValue(LinearLayout labelRow) { return (TextView) labelRow.findViewWithTag("v"); }

    interface Bool { void set(boolean v); }

    /** .h2a-sw : label + animated switch, the whole row toggles. Returns the row; row.getTag() is the Toggle. */
    static LinearLayout switchRow(MainActivity a, String label, String icon, boolean value, Bool cb) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        if (icon != null) {
            ImageView iv = new ImageView(a);
            iv.setImageDrawable(new IconDrawable(icon, a.th.tx));
            r.addView(iv, new LinearLayout.LayoutParams(a.dp(18), a.dp(18)));
            View sp = new View(a);
            r.addView(sp, new LinearLayout.LayoutParams(a.dp(8), 1));
        }
        TextView t = text(a, label, 16f, a.th.tx);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Toggle tg = new Toggle(a);
        tg.cOff = a.th.ln;
        tg.cOn = a.th.ac;
        tg.set(value, false);
        r.addView(tg);
        r.setTag(tg);
        r.setPadding(0, a.dp(4), 0, a.dp(4));
        r.setOnClickListener(v -> {
            tg.set(!tg.on, true);
            cb.set(tg.on);
        });
        r.setLayoutParams(margins(mw(), a, 12, 6, 4));
        return r;
    }

    /** .h2a-add : outlined accent button, full width. */
    static TextView addBtn(MainActivity a, String s, String icon) {
        TextView t = text(a, s, 14.4f, a.th.ac);
        t.setGravity(Gravity.CENTER);
        t.setPadding(a.dp(14), a.dp(9), a.dp(14), a.dp(9));
        t.setBackground(stroke(Color.TRANSPARENT, a.th.ln, a.dp(1), a.dp(14)));
        if (icon != null) {
            IconDrawable d = new IconDrawable(icon, a.th.ac, a.dp(17));
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
            t.setCompoundDrawablePadding(a.dp(6));
        }
        press(t);
        t.setLayoutParams(margins(mw(), a, 4, 0, 2));
        return t;
    }

    /** .h2a-add2 : small outlined button. */
    static TextView smallBtn(MainActivity a, String s) {
        TextView t = text(a, s, 14.4f, a.th.ac);
        t.setGravity(Gravity.CENTER);
        t.setPadding(a.dp(14), a.dp(7), a.dp(14), a.dp(7));
        t.setBackground(stroke(Color.TRANSPARENT, a.th.ln, a.dp(1), a.dp(14)));
        press(t);
        return t;
    }

    static ImageView iconBtn(MainActivity a, String icon, int color, View.OnClickListener l) {
        ImageView v = new ImageView(a);
        v.setImageDrawable(new IconDrawable(icon, color));
        v.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8));
        v.setOnClickListener(l);
        press(v);
        v.setLayoutParams(new LinearLayout.LayoutParams(a.dp(38), a.dp(38)));
        return v;
    }

    static EditText field(MainActivity a, String hint, boolean number) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setTextColor(a.th.tx);
        e.setHintTextColor(a.th.mu);
        e.setTextSize(TypedValue.COMPLEX_UNIT_DIP, number ? 16f : 15.2f);
        e.setSingleLine(true);
        e.setBackground(stroke(a.th.bg, a.th.ln, a.dp(1), a.dp(number ? 12 : 14)));
        e.setPadding(a.dp(number ? 8 : 12), a.dp(6), a.dp(number ? 8 : 12), a.dp(6));
        if (number) {
            e.setInputType(InputType.TYPE_CLASS_NUMBER);
            e.setGravity(Gravity.CENTER);
        }
        e.setOnFocusChangeListener((v, f) -> v.setBackground(stroke(a.th.bg, f ? a.th.ac : a.th.ln, a.dp(1), a.dp(number ? 12 : 14))));
        return e;
    }

    interface Num { void set(double v); }

    /** Slider: min..max with step; returns the SeekBar (tag of row). */
    static SeekBar slider(MainActivity a, double min, double max, double step, double val, Num cb) {
        final SeekBar s = new SeekBar(a);
        final int steps = (int) Math.round((max - min) / step);
        s.setMax(steps);
        s.setProgress((int) Math.round((val - min) / step));
        s.setProgressTintList(android.content.res.ColorStateList.valueOf(a.th.ac));
        s.setThumbTintList(android.content.res.ColorStateList.valueOf(a.th.ac));
        s.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(a.th.ln));
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                if (user) cb.set(Math.round((min + p * step) * 1000) / 1000.0);
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        return s;
    }

    static void setSlider(SeekBar s, double min, double step, double val) {
        s.setProgress((int) Math.round((val - min) / step));
    }

    interface Get { int get(); }
    interface Fmt { String fmt(int v); }

    /** .h2a-st : label + [-] value [+]. */
    static LinearLayout stepper(MainActivity a, String label, int min, int max, Get get, Fmt fmt, IntConsumer set) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(a.dp(6), a.dp(8), a.dp(6), a.dp(8));
        r.addView(text(a, label, 16f, a.th.tx), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView v = text(a, fmt.fmt(get.get()), 16.8f, a.th.tx);
        v.setGravity(Gravity.CENTER);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        final IntConsumer by = d -> {
            int x = Math.max(min, Math.min(max, get.get() + d));
            if (x == get.get()) return;
            set.accept(x);
            v.setText(fmt.fmt(get.get()));
        };
        View mn = round36(a, "minus", by, -1, max - min);
        View pl = round36(a, "plus", by, 1, max - min);
        // tap the number to type it
        v.setBackground(stroke(Color.TRANSPARENT, Color.TRANSPARENT, 0, a.dp(10)));
        v.setOnClickListener(x -> {
            final EditText e = field(a, min + " – " + max, true);
            e.setText(String.valueOf(get.get()));
            e.setSelectAllOnFocus(true);
            new android.app.AlertDialog.Builder(a).setTitle(label).setView(wrapPad(a, e))
                    .setPositiveButton("تمام", (d, w) -> {
                        try { int n = Integer.parseInt(e.getText().toString().trim()); set.accept(Math.max(min, Math.min(max, n))); v.setText(fmt.fmt(get.get())); bump(v); }
                        catch (Exception ignored) { }
                    })
                    .setNegativeButton("إلغاء", null).show();
            e.requestFocus();
        });
        r.addView(mn);
        r.addView(v, new LinearLayout.LayoutParams(a.dp(76), ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(pl);
        return r;
    }

    private static View wrapPad(MainActivity a, View v) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(a);
        f.setPadding(a.dp(20), a.dp(8), a.dp(20), 0);
        f.addView(v);
        return f;
    }

    static void bump(View v) {
        v.setScaleX(1.18f);
        v.setScaleY(1.18f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(2f)).start();
    }

    /** +/− button: tap = one step; hold = repeats, getting faster and taking bigger steps the longer it is held. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private static View round36(MainActivity a, String icon, IntConsumer by, int dir, int range) {
        ImageView b = new ImageView(a);
        b.setImageDrawable(new IconDrawable(icon, a.th.ac));
        b.setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8));
        b.setBackground(stroke(Color.TRANSPARENT, a.th.ln, a.dp(1), a.dp(18)));
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final long[] t0 = {0}, last = {0};
        final boolean[] held = {false}, down = {false};
        final double[] acc = {0};
        final Runnable[] rep = new Runnable[1];
        // hold: 10 steps a second in the first second, and the speed DOUBLES every second after that (20, 40, 80 …)
        rep[0] = () -> {
            if (!down[0] || !b.isAttachedToWindow()) { down[0] = false; return; } // finger lifted or view gone ⇒ stop
            long now = android.os.SystemClock.uptimeMillis();
            double el = (now - t0[0]) / 1000.0, dt = (now - last[0]) / 1000.0;
            last[0] = now;
            if (el > 120) { down[0] = false; return; } // safety
            double rate = Math.min(5000, 10 * Math.pow(2, Math.floor(el)));
            acc[0] += rate * dt;
            int step = (int) Math.floor(acc[0]);
            if (step > 0) { acc[0] -= step; held[0] = true; by.accept(dir * step); }
            h.postDelayed(rep[0], 50);
        };
        b.setOnTouchListener((x, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    held[0] = false;
                    down[0] = true;
                    acc[0] = 0;
                    t0[0] = android.os.SystemClock.uptimeMillis() + 400; // the repeat starts after 0.4 s
                    last[0] = t0[0];
                    x.setPressed(true);
                    h.removeCallbacks(rep[0]);
                    h.postDelayed(rep[0], 400);
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    down[0] = false;
                    h.removeCallbacks(rep[0]);
                    x.setPressed(false);
                    if (!held[0]) by.accept(dir);
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    down[0] = false;
                    h.removeCallbacks(rep[0]);
                    x.setPressed(false);
                    return true;
            }
            return true;
        });
        b.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { down[0] = false; h.removeCallbacks(rep[0]); }
        });
        b.setLayoutParams(new LinearLayout.LayoutParams(a.dp(36), a.dp(36)));
        return b;
    }

    static Seg seg(MainActivity a, String[] labels, int sel, boolean action, IntConsumer cb) {
        Seg s = new Seg(a, labels, sel, action, a.th.ac, a.th.on, a.th.tx, a.th.ln, cb);
        s.setLayoutParams(margins(mw(), a, 6, 0, 6));
        return s;
    }

    /** Chip (.h2a-chip) with a small note and an x button. */
    static LinearLayout chip(MainActivity a, String t, String note, Runnable onX) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(stroke(a.th.bg, a.th.ln, a.dp(1), a.dp(14)));
        c.setPadding(a.dp(10), a.dp(2), a.dp(4), a.dp(2));
        c.addView(text(a, t, 15.2f, a.th.tx));
        if (note != null) {
            TextView n = text(a, note, 11.5f, a.th.mu);
            n.setPadding(a.dp(4), 0, a.dp(4), 0);
            c.addView(n);
        }
        ImageView x = new ImageView(a);
        x.setImageDrawable(new IconDrawable("x", a.th.ac));
        x.setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6));
        x.setOnClickListener(v -> {
            c.animate().alpha(0f).scaleX(.7f).scaleY(.7f).setDuration(200).withEndAction(onX).start();
        });
        c.addView(x, new LinearLayout.LayoutParams(a.dp(28), a.dp(28)));
        c.setScaleX(.8f);
        c.setScaleY(.8f);
        c.setAlpha(0f);
        c.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(EASE).start();
        return c;
    }

    /** Muted hint text. */
    static TextView hint(MainActivity a, String s) {
        TextView t = text(a, s, 12.5f, a.th.mu);
        t.setLayoutParams(margins(mw(), a, 4, 6, 4));
        return t;
    }

    /** Wrapping container for chips. */
    static Flow chips(MainActivity a) {
        Flow f = new Flow(a, a.dp(6));
        f.setLayoutParams(margins(mw(), a, 8, 0, 0));
        return f;
    }

    /** A "from - to" verse range editor with "here" pins (the web wave segment row). */
    interface Range { void set(int a, int b); }

    static LinearLayout rangeRow(MainActivity a, int from, int to, String toHint, Range cb) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        final int nv = a.p.verses.length;
        final EditText ea = field(a, "", true), eb = field(a, toHint, true);
        ea.setText(from > 0 ? String.valueOf(from) : "");
        eb.setText(to > 0 ? String.valueOf(to) : "");
        final Runnable commit = () -> {
            int x = parse(ea.getText().toString()), y = parse(eb.getText().toString());
            if (x > nv) x = nv;
            if (y > nv) y = nv;
            cb.set(x, y);
        };
        ea.setOnEditorActionListener((v, id, e) -> { commit.run(); return false; });
        eb.setOnEditorActionListener((v, id, e) -> { commit.run(); return false; });
        ea.setOnFocusChangeListener((v, f) -> { v.setBackground(stroke(a.th.bg, f ? a.th.ac : a.th.ln, a.dp(1), a.dp(12))); if (!f) commit.run(); });
        eb.setOnFocusChangeListener((v, f) -> { v.setBackground(stroke(a.th.bg, f ? a.th.ac : a.th.ln, a.dp(1), a.dp(12))); if (!f) commit.run(); });
        r.addView(text(a, "من", 14.4f, a.th.tx));
        r.addView(ea, new LinearLayout.LayoutParams(a.dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(iconBtn(a, "map-pin", a.th.ac, v -> { ea.setText(String.valueOf(a.visOrd())); bump(ea); commit.run(); }));
        r.addView(text(a, "إلى", 14.4f, a.th.tx));
        r.addView(eb, new LinearLayout.LayoutParams(a.dp(64), ViewGroup.LayoutParams.WRAP_CONTENT));
        r.addView(iconBtn(a, "map-pin", a.th.ac, v -> { eb.setText(String.valueOf(a.visOrd())); bump(eb); commit.run(); }));
        for (int i = 0; i < r.getChildCount(); i++) {
            View c = r.getChildAt(i);
            if (c instanceof TextView && !(c instanceof EditText)) c.setPadding(a.dp(4), 0, a.dp(4), 0);
        }
        r.setLayoutParams(margins(mw(), a, 6, 0, 4));
        return r;
    }

    static int parse(String s) {
        try { return Math.max(0, Integer.parseInt(s.trim())); } catch (Exception e) { return 0; }
    }
}
