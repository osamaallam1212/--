package app.htmlapp;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The web modal (.h2a-o / .h2a-p): dimmed + blurred background, card rises in, sections stagger in. */
final class Sheet {
    interface Builder { void build(Sheet s, LinearLayout body); }

    final MainActivity a;
    String title, icon;
    /** Optional sub-page (null = the sheet's main page). Used by the settings sheet to show one group at a time. */
    String page;
    /** Shown as a back arrow in the header while a sub-page is open. */
    Runnable onBack;
    final Builder builder;
    FrameLayout ov;
    View scrim;
    LinearLayout card, body, head;
    ScrollView sc;
    boolean closing;
    Runnable onClosed;

    Sheet(MainActivity a, String title, String icon, Builder b) {
        this.a = a;
        this.title = title;
        this.icon = icon;
        this.builder = b;
    }

    private static final class Card extends LinearLayout {
        int maxH;
        Card(Context c) { super(c); }
        @Override
        protected void onMeasure(int w, int h) {
            int s = MeasureSpec.getSize(h);
            if (maxH > 0) h = MeasureSpec.makeMeasureSpec(Math.min(s > 0 ? s : maxH, maxH), MeasureSpec.AT_MOST);
            super.onMeasure(w, h);
        }
    }

    Sheet show() {
        ov = new FrameLayout(a);
        ov.setElevation(a.dp(40));
        scrim = new View(a);
        scrim.setBackgroundColor(0x77000000);
        scrim.setAlpha(0f);
        scrim.setOnClickListener(v -> close());
        ov.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Card c = new Card(a);
        c.maxH = Math.round(a.root.getHeight() * .82f);
        card = c;
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setClipToOutline(true);
        card.setElevation(a.dp(18));
        card.setLayoutDirection(a.root.getLayoutDirection());
        int w = Math.min(a.dp(520), a.root.getWidth() - a.dp(28));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        ov.addView(card, clp);

        head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(a.dp(16), a.dp(8), a.dp(10), a.dp(8));
        card.addView(head, Kit.mw());
        View div = new View(a);
        div.setTag("div");
        card.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, a.dp(1))));
        sc = new ScrollView(a);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sc.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(14));
        sc.addView(body, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout.LayoutParams sl = (LinearLayout.LayoutParams) sc.getLayoutParams();
        sl.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        sl.weight = 0;

        chrome();
        builder.build(this, body);
        a.root.addView(ov, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        a.sheets.add(this);
        a.updateBlur();

        scrim.animate().alpha(1f).setDuration(220).start();
        card.setAlpha(0f);
        card.setTranslationY(a.dp(18));
        card.setScaleX(.97f);
        card.setScaleY(.97f);
        card.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(340).setInterpolator(Kit.EASE).start();
        Kit.stagger(body);
        return this;
    }

    private void chrome() {
        Themes.T th = a.th;
        card.setBackground(Kit.stroke(th.card, th.ln, Math.max(1, a.dp(1)), a.dp(26)));
        head.removeAllViews();
        if (page != null) {
            head.addView(Kit.iconBtn(a, a.root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? "arrow-right" : "arrow-left", th.ac, v -> { if (onBack != null) onBack.run(); }));
        }
        ImageView ic = new ImageView(a);
        ic.setImageDrawable(new IconDrawable(icon, th.tx));
        head.addView(ic, new LinearLayout.LayoutParams(a.dp(20), a.dp(20)));
        TextView t = Kit.text(a, title, 16.8f, th.tx);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(a.dp(8), 0, a.dp(8), 0);
        t.setSingleLine(true);
        head.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(Kit.iconBtn(a, "x", th.ac, v -> close()));
        card.findViewWithTag("div").setBackgroundColor(th.ln);
    }

    /** Open a sub-page (or the main page when page == null): new title, fresh content from the top, with the sheet's stagger animation. */
    void nav(String page, String title, String icon) {
        if (closing) return;
        this.page = page;
        this.title = title;
        this.icon = icon;
        chrome();
        body.removeAllViews();
        builder.build(this, body);
        sc.scrollTo(0, 0);
        Kit.stagger(body);
    }

    /** Re-draw the content with the current colours (theme change), keeping the scroll position. */
    void rebuild() {
        if (closing) return;
        final int y = sc.getScrollY();
        chrome();
        body.removeAllViews();
        builder.build(this, body);
        sc.post(() -> sc.scrollTo(0, y));
    }

    void close() {
        if (closing) return;
        closing = true;
        try {
            InputMethodManager im = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(ov.getWindowToken(), 0);
        } catch (Exception ignored) { }
        a.sheets.remove(this);
        a.updateBlur();
        scrim.animate().alpha(0f).setDuration(200).start();
        card.animate().alpha(0f).translationY(a.dp(12)).scaleX(.985f).scaleY(.985f).setDuration(200)
                .setInterpolator(Kit.EASE_IO).withEndAction(() -> {
                    a.root.removeView(ov);
                    if (onClosed != null) onClosed.run();
                }).start();
    }
}
