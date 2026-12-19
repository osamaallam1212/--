package app.htmlapp;

import android.view.View;
import android.widget.LinearLayout;

/** A card that opens under the tools row (web .h2a-pn): fuzzy %, repeat, sleep timer. Only one open at a time. */
final class Panel {
    interface Build { void build(LinearLayout box); }

    final MainActivity a;
    final View btn;
    final Build b;
    final LinearLayout box;
    boolean open;

    Panel(MainActivity a, View btn, Build b) {
        this.a = a;
        this.btn = btn;
        this.b = b;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10));
        box.setElevation(a.dp(4));
        box.setClickable(true);
        box.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = Kit.mw();
        lp.topMargin = a.dp(6);
        a.topBox.addView(box, a.topBox.indexOfChild(a.resCard), lp);
        a.panels.add(this);
    }

    private void fill() {
        box.setBackground(Kit.round(a.th.card, a.dp(20)));
        box.removeAllViews();
        b.build(box);
    }

    void show() {
        if (open) return;
        for (Panel x : a.panels) if (x != this) x.hide();
        open = true;
        fill();
        Kit.expand(box, a.topBox.getWidth() - a.topBox.getPaddingLeft() - a.topBox.getPaddingRight());
        Kit.stagger(box);
    }

    void hide() {
        if (!open) return;
        open = false;
        Kit.collapse(box);
    }

    void toggle() { if (open) hide(); else show(); }

    /** Content changed: rebuild it and let the card grow/shrink smoothly to the new size. */
    void rebuild() {
        if (!open) return;
        fill();
        Kit.expand(box, a.topBox.getWidth() - a.topBox.getPaddingLeft() - a.topBox.getPaddingRight());
    }

    boolean contains(float rawX, float rawY) {
        return hit(box, rawX, rawY) || hit(btn, rawX, rawY);
    }

    static boolean hit(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] l = new int[2];
        v.getLocationOnScreen(l);
        return x >= l[0] && x <= l[0] + v.getWidth() && y >= l[1] && y <= l[1] + v.getHeight();
    }
}
