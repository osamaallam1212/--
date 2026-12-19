package app.htmlapp;

import android.content.Context;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** One poem line: the text, and where each word starts/ends inside it. */
final class LineView extends TextView {
    int line = -1;
    int[] ws = new int[0], we = new int[0];
    Boolean selectable;

    LineView(Context c) {
        super(c);
        setIncludeFontPadding(false);
    }

    /** True when (x,y) - in this view's coordinates - lands on the words (12dp tolerance, like the web onText()). */
    boolean onText(float x, float y, float tol) {
        Layout lay = getLayout();
        if (lay == null) return false;
        float yy = y - getTotalPaddingTop() + getScrollY();
        float xx = x - getTotalPaddingLeft() + getScrollX();
        if (yy < -tol || yy > lay.getHeight() + tol) return false;
        int l = lay.getLineForVertical((int) Math.max(0, Math.min(lay.getHeight() - 1, yy)));
        return xx >= lay.getLineLeft(l) - tol && xx <= lay.getLineRight(l) + tol;
    }

    void setSelectableOnce(boolean v) {
        if (selectable != null && selectable == v) return;
        selectable = v;
        setTextIsSelectable(v);
        if (!v) {
            setFocusable(false);
            setFocusableInTouchMode(false);
            setLongClickable(false);
            setClickable(false);
        }
    }

    /**
     * Holder of a line: lays the line out in normal mode, or as the web "wave" (fit-content width,
     * pushed to the right or left, with the margin taken from the free space * (1 - offset)).
     * When the side or offset changes the text glides to its new place.
     */
    static final class Frame extends FrameLayout {
        final LineView tv;
        char side;          // 0, 'r', 'l'
        float off = .8f;    // 0..1
        int gravityNormal = Gravity.START;
        private int lastLine = -1, lastLeft = Integer.MIN_VALUE;
        static long animateUntil = 0;

        Frame(Context c) {
            super(c);
            tv = new LineView(c);
            addView(tv, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }

        @Override
        protected void onMeasure(int ws, int hs) {
            int W = MeasureSpec.getSize(ws) - getPaddingLeft() - getPaddingRight();
            LayoutParams lp = (LayoutParams) tv.getLayoutParams();
            if (side == 0) {
                lp.width = LayoutParams.MATCH_PARENT;
                lp.leftMargin = 0;
                lp.rightMargin = 0;
                lp.gravity = Gravity.TOP | Gravity.START;
                tv.setGravity(gravityNormal);
            } else {
                lp.width = LayoutParams.WRAP_CONTENT;
                lp.leftMargin = 0;
                lp.rightMargin = 0;
                tv.setGravity(side == 'r' ? Gravity.RIGHT : Gravity.LEFT);
                tv.measure(MeasureSpec.makeMeasureSpec(Math.max(0, W), MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int cw = tv.getMeasuredWidth();
                int m = Math.round(Math.max(0, W - cw) / 2f * (1f - off));
                if (side == 'r') { lp.gravity = Gravity.TOP | Gravity.RIGHT; lp.rightMargin = m; }
                else { lp.gravity = Gravity.TOP | Gravity.LEFT; lp.leftMargin = m; }
            }
            super.onMeasure(ws, hs);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            int nl = tv.getLeft();
            if (tv.line == lastLine && lastLeft != Integer.MIN_VALUE && nl != lastLeft
                    && android.os.SystemClock.uptimeMillis() < animateUntil) {
                tv.animate().cancel();
                tv.setTranslationX(tv.getTranslationX() + (lastLeft - nl));
                tv.animate().translationX(0f).setDuration(420).setInterpolator(Kit.EASE).start();
            } else if (tv.line != lastLine) {
                tv.animate().cancel();
                tv.setTranslationX(0f);
            }
            lastLine = tv.line;
            lastLeft = nl;
        }

        @Override
        public boolean hasOverlappingRendering() { return false; }
    }

    static View gap(Context c) { return new View(c); }
}
