package app.htmlapp;

import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.text.TextPaint;
import android.util.Rational;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.media3.common.Player;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;

/**
 * Floating mini window (Picture-in-Picture), like Zoom's. It does NOT draw anything of its own: while the window is
 * small, the real reader (RecyclerView + Deco + LineView, so the same font, theme, tracking band, word box, wave and
 * side) is kept scrolled to what is being read, with the bars hidden.
 *
 * - Current verse has a side (Wave.side): ONLY the pair shows - the right-hand verse on top, the left-hand one under it
 *   (a lone verse shows alone). Everything else fades out: the poem glides with the app's own scroll (same distance, same
 *   speed, same easing as the full app), the old pair slides up and fades while the next one slides in and fades in.
 * - Current verse has no side: normal reading, as many lines as fit, the current one centred.
 * - Font: ONE natural size for the whole poem, taken from the window (width of the usual line, height of the lines shown).
 *   A line that is longer than the usual one is shrunk on its own so it still fits the width (lineScale). The vertical
 *   spacing the user set for the full app (wave gap / up / down) is NOT used here: the lines sit close and even.
 * Buttons (RemoteActions): previous line, play / pause, next line.
 * Entering: onUserLeaveHint (MainActivity) and, on Android 12+, setAutoEnterEnabled - only while audio is playing.
 */
final class Pip {
    final MainActivity a;
    /** True while the system shows the activity as the floating window. */
    boolean in;
    /** The user's real font size, kept aside while the window is open (never written to the settings). */
    float savedFs;

    private BroadcastReceiver rx;
    private boolean wasFull;
    private int shKey = Integer.MIN_VALUE;
    private View.OnLayoutChangeListener lcl;
    private RecyclerView.OnChildAttachStateChangeListener acl;
    private ViewTreeObserver.OnPreDrawListener pdl;
    /** Pair mode: only the lines inside the band [bandT, bandB] (window coordinates) are drawn; the rest fade out. */
    private boolean pairMode;
    private float bandT, bandB;
    /** Per-line shrink (<= 1) for lines wider than the window at the window's font; null / 1 = no change. */
    private float[] ls;

    Pip(MainActivity a) { this.a = a; }

    static boolean supported(Context c) {
        return Build.VERSION.SDK_INT >= 26 && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    private String act(String k) { return a.getPackageName() + ".PIP_" + k; }

    /** Nothing to build: the floating window shows the reader screen itself. */
    void build() { }

    /** Audio is playing (or about to): decides whether leaving the app opens the window. */
    boolean playing() {
        Player c = a.ctl;
        return c != null && c.getPlayWhenReady() && c.getPlaybackState() != Player.STATE_ENDED && c.getPlaybackState() != Player.STATE_IDLE;
    }

    // ------------------------------------------------------------------ which verses to show

    private char side(int line) {
        if (a.Z == null || !a.Z.on || a.Z.side == null || line < 0 || line >= a.Z.side.length) return 0;
        return a.Z.side[line];
    }

    /** {first, second} line indexes for a verse that has a side; second is -1 when it shows alone. */
    int[] group(int cur) {
        PoemData p = a.p;
        int nv = p.verses.length;
        int o = Math.max(1, a.ordOf[cur]);
        int nxt = o < nv ? p.verses[o] : -1;
        int prv = o > 1 ? p.verses[o - 2] : -1;
        char s = side(cur);
        if (s == 'r') return (nxt >= 0 && nxt == cur + 1 && side(nxt) == 'l') ? new int[]{cur, nxt} : new int[]{cur, -1};
        if (s == 'l') return (prv >= 0 && prv == cur - 1 && side(prv) == 'r') ? new int[]{prv, cur} : new int[]{cur, -1};
        return new int[]{cur, -1};
    }

    // ------------------------------------------------------------------ the window's own look

    /** How much of the window the text may take (30..100 %), from the options sheet. */
    private float fill() { return Math.max(.3f, Math.min(1f, a.pipFill / 100f)); }

    /** Even, tight gap under a line (the user's wave spacing is not used in the small window). */
    int gapPx() { return Math.max(1, Math.round(a.fontPx() * .12f)); }

    /** Size of one line relative to the window's font: 1 for the usual lines, less for a line that is too wide. */
    float lineScale(int line) {
        if (!in || ls == null || line < 0 || line >= ls.length) return 1f;
        return ls[line];
    }

    /** True while the window shows a pair (only its lines are drawn). */
    boolean pair() { return in && pairMode && !a.pipAll; }

    private float availW() { return a.rv.getWidth() - a.dp(44); }   // rv padding + card margins + line padding, a little to spare

    private TextPaint paint() {
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(savedFs * 16f * a.density);
        return tp;
    }

    /** Lines drawn in pair mode: the pair, then (if "number of lines" is above 2) the verses that follow it. */
    private int[] shownLines(int[] g) {
        ArrayList<Integer> l = new ArrayList<>();
        l.add(g[0]);
        if (g[1] >= 0) l.add(g[1]);
        int last = l.get(l.size() - 1);
        if (!a.pipAll) {
            int nv = a.p.verses.length;
            for (int k = Math.max(1, a.ordOf[last]); l.size() < a.pipLines && k < nv; k++) l.add(a.p.verses[k]);
        }
        int[] r = new int[l.size()];
        for (int i = 0; i < r.length; i++) r[i] = l.get(i);
        return r;
    }

    private int fitKey = Integer.MIN_VALUE;   // what the window's font was last worked out for

    /**
     * ONE natural font for the whole poem, from the window itself:
     *  - width: the size at which the usual line (85 % of the lines are narrower) just fits; the few longer lines are
     *    shrunk on their own (lineScale) so nothing wraps or gets cut;
     *  - height: the lines the window shows (2 for a pair) with the tight, even gap.
     * The font never changes from one pair to the next, so going down to the next verses is only a scroll.
     * Returns true if the layout had to be redone.
     */
    private boolean fitAll() {
        int key = a.rv.getWidth() * 31 + a.rv.getHeight();
        key = key * 31 + a.pipLines;
        key = key * 31 + a.pipFill;
        key = key * 31 + (a.pipAll ? 1 : 0);
        key = key * 31 + Math.round(savedFs * 100f);
        if (key == fitKey) return false;
        float av = availW();
        if (av <= 0 || a.rv.getHeight() <= 0) return false;

        TextPaint tp = paint();
        PoemData p = a.p;
        int n = p.n;
        float[] need = new float[n];                 // scale at which each line alone just fits the width
        ArrayList<Float> all = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            need[i] = Float.MAX_VALUE;
            if (p.words[i] == null) continue;
            float w = tp.measureText(p.lineText(i)) * 1.12f;   // 1.12: bold search hits / glow are a bit wider
            if (w <= 0) continue;
            need[i] = av / w;
            all.add(need[i]);
        }
        if (all.isEmpty()) return false;
        java.util.Collections.sort(all);
        // the usual line: 85 % of the lines fit at this size or bigger
        float usual = all.get(Math.min(all.size() - 1, (int) Math.floor(all.size() * .15f)));

        int lines = a.pipAll ? 2 : Math.max(2, a.pipLines);
        double em = lines * 2.1 + (lines - 1) * .12;
        float fpxUnit = savedFs * 16f * a.density;
        float byH = (float) ((a.rv.getHeight() - a.dp(4) * lines - a.dp(10)) / em) / fpxUnit;

        float s = Math.max(.1f, Math.min(8f, Math.min(usual, byH))) * fill();
        s = Math.max(.1f, s);

        float[] nl = new float[n];
        for (int i = 0; i < n; i++) nl[i] = need[i] == Float.MAX_VALUE ? 1f : Math.min(1f, need[i] * fill() / s);
        // lines that fit get exactly 1 (no tiny float differences between lines)
        for (int i = 0; i < n; i++) if (nl[i] > .995f) nl[i] = 1f;

        fitKey = key;
        boolean same = ls != null && ls.length == nl.length;
        if (same) for (int i = 0; i < nl.length; i++) if (Math.abs(ls[i] - nl[i]) > .002f) { same = false; break; }
        ls = nl;
        float nf = savedFs * s;
        boolean fsChanged = Math.abs(nf - a.fs) >= .005f;
        if (fsChanged) a.tempFs(nf);                       // rebinds every line (and the decorations)
        else if (!same) {
            a.quietLayout();
            a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
            a.rv.invalidateItemDecorations();
        }
        return fsChanged || !same;
    }

    /** What to show for the verse being read. */
    void update(boolean force) {
        if (!in || a.p == null || a.p.verses.length == 0 || a.rv == null) return;
        int cur = a.curLine >= 0 ? a.curLine : a.centerLine();
        if (cur < 0 || cur >= a.p.n || a.p.words[cur] == null || a.ordOf[cur] == 0) cur = a.p.verses[0];
        boolean paired = side(cur) != 0 && !a.pipAll;
        int[] g = side(cur) != 0 ? group(cur) : null;
        int key = paired ? g[0] : -(cur + 10);
        if (!force && key == shKey) return;           // same pair / same line: the band / word box move by themselves
        shKey = key;
        boolean resized = fitAll();
        // a font change re-lays everything out: bring the pair at once; otherwise glide exactly like the app does
        boolean smooth = !force && !resized;
        pairMode = paired;
        if (paired) {
            int[] shown = shownLines(g);
            scrollTop(shown, smooth);
        } else {
            scrollCenter(cur, smooth);
        }
        applyAlpha();
    }

    // ------------------------------------------------------------------ fading: only what is inside the band shows

    /** Draw the lines inside the band, fade the ones leaving or entering it (so the glide looks like the app's). */
    private float alphaOf(View c) {
        float t = c.getTop() + c.getTranslationY(), b = c.getBottom() + c.getTranslationY();
        float h = b - t;
        if (h <= 0f) return 0f;
        float tol = a.dp(1);
        float ov = Math.min(b, bandB + tol) - Math.max(t, bandT - tol);
        if (ov <= 0f) return 0f;
        return Math.min(1f, ov / h * 1.25f);
    }

    /** Called before every frame while the window is open: sets each line's alpha from where it is right now. */
    void applyAlpha() {
        if (a.rv == null) return;
        boolean on = pair();
        for (int i = 0; i < a.rv.getChildCount(); i++) {
            View c = a.rv.getChildAt(i);
            if (!(c instanceof LineView.Frame)) continue;
            float al = on ? alphaOf(c) : 1f;
            if (c.getAlpha() != al) c.setAlpha(al);
        }
    }

    private void setBand(float h) {
        bandT = centeredTop(Math.round(h));
        bandB = bandT + h;
    }

    // ------------------------------------------------------------------ scrolling (same glide as the app)

    private int glide(int dy) {
        // same glide as the app's own "return to reading" scroll
        int dur = Math.max(80, Math.round(Math.min(950f, 300f + Math.abs(dy) * .32f) / a.spReturn));
        a.rv.smoothScrollBy(0, dy, Kit.SCROLL, dur);
        return dur;
    }

    /** Estimated height of n lines in a row, for when they are not laid out yet. */
    private float estHeight(int n) {
        float one = Math.round(a.fontPx() * 2.1f) + a.dp(4);
        return n * one + (n - 1) * gapPx();
    }

    /** Pair mode: the shown lines sit in the middle of the window. */
    private void scrollTop(int[] sh, boolean smooth) {
        final int first = sh[0], last = sh[sh.length - 1];
        View v0 = a.lm.findViewByPosition(first + 2), vl = a.lm.findViewByPosition(last + 2);
        if (v0 != null && vl != null) setBand(vl.getBottom() - v0.getTop()); else setBand(estHeight(sh.length));
        if (smooth && v0 != null && vl != null) {
            int dy = v0.getTop() - centeredTop(vl.getBottom() - v0.getTop());
            if (Math.abs(dy) > 1) glide(dy);
            return;
        }
        a.lm.scrollToPositionWithOffset(first + 2, a.dp(4));
        centerAfterLayout(first, last);
    }

    /** Top edge that puts a block of height h in the vertical middle of the window. */
    private int centeredTop(int h) { return Math.max(a.dp(2), (a.rv.getHeight() - h) / 2); }

    /** After the jump has been laid out, measure the real block and move it to the middle. */
    private void centerAfterLayout(final int first, final int last) {
        a.rv.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            int tries;
            @Override public boolean onPreDraw() {
                View v0 = a.lm.findViewByPosition(first + 2), vl = a.lm.findViewByPosition(last + 2);
                if (v0 == null || vl == null) {
                    if (tries++ < 3) return true;
                    a.rv.getViewTreeObserver().removeOnPreDrawListener(this);
                    return true;
                }
                a.rv.getViewTreeObserver().removeOnPreDrawListener(this);
                if (!in) return true;
                setBand(vl.getBottom() - v0.getTop());
                int dy = v0.getTop() - centeredTop(vl.getBottom() - v0.getTop());
                if (Math.abs(dy) > 1) a.rv.scrollBy(0, dy);
                applyAlpha();
                return true;
            }
        });
    }

    /** Free mode: the current line in the middle of the window, like the app. */
    private void scrollCenter(int line, boolean smooth) {
        final int pos = line + 2;
        float mid = a.rv.getHeight() / 2f;
        View v = a.lm.findViewByPosition(pos);
        if (smooth && v != null) {
            int dy = Math.round(v.getTop() + v.getHeight() / 2f - mid);
            if (Math.abs(dy) > 1) glide(dy);
        } else {
            a.lm.scrollToPositionWithOffset(pos, Math.round(mid - a.fontPx() * 1.2f));
        }
    }

    /** Let the list scroll far enough for the last pair to reach the middle of a small window. */
    private void padFix() {
        if (!in) return;
        int want = Math.max(a.rv.getHeight(), a.dp(60));
        if (a.rv.getPaddingBottom() != want) a.rv.setPadding(a.rv.getPaddingLeft(), 0, a.rv.getPaddingRight(), want);
    }

    // ------------------------------------------------------------------ system side: params, actions, receiver

    private Icon icon(String name) {
        int sz = 96;
        Bitmap bm = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        IconDrawable d = new IconDrawable(name, 0xffffffff, sz);
        d.setBounds(0, 0, sz, sz);
        d.draw(new Canvas(bm));
        return Icon.createWithBitmap(bm);
    }

    private RemoteAction action(String key, String icon, String title) {
        PendingIntent pi = PendingIntent.getBroadcast(a, key.hashCode() & 0xffff,
                new Intent(act(key)).setPackage(a.getPackageName()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new RemoteAction(icon(icon), title, title, pi);
    }

    private PictureInPictureParams params() {
        boolean playing = playing();
        boolean rtl = a.p != null && a.p.rtl;        // same mirrored arrows as the player bar
        ArrayList<RemoteAction> acts = new ArrayList<>();
        acts.add(action("PREV", rtl ? "skip-forward" : "skip-back", "السطر اللي قبله"));
        acts.add(action("PLAY", playing ? "pause" : "play", playing ? "إيقاف" : "تشغيل"));
        acts.add(action("NEXT", rtl ? "skip-back" : "skip-forward", "السطر اللي بعده"));
        PictureInPictureParams.Builder b = new PictureInPictureParams.Builder()
                .setAspectRatio(new Rational(16, 9))
                .setActions(acts);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(a.pipOn && playing);
            b.setSeamlessResizeEnabled(false);       // the text is re-laid out for the new size, not scaled from a snapshot
        }
        return b.build();
    }

    /** Keep the buttons (play / pause icon) and auto-enter in step with the player and the setting. */
    void refresh() {
        if (Build.VERSION.SDK_INT < 26 || !supported(a)) return;
        try { a.setPictureInPictureParams(params()); } catch (Throwable ignored) { }
    }

    void enter() {
        if (Build.VERSION.SDK_INT < 26 || !supported(a) || in || a.isFinishing()) return;
        try { a.enterPictureInPictureMode(params()); } catch (Throwable ignored) { }
    }

    /** Called by MainActivity.onPictureInPictureModeChanged. */
    void onMode(boolean inPip) {
        if (inPip == in) return;
        in = inPip;
        if (inPip) {
            savedFs = a.fs;
            wasFull = a.full;
            shKey = Integer.MIN_VALUE;
            fitKey = Integer.MIN_VALUE;
            pairMode = false;
            ls = null;
            a.setFullNow(true);                       // bars and buttons out of the way at once
            register();
            lcl = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (r - l != or - ol || b - t != ob - ot) a.ui.post(() -> { padFix(); update(true); });
            };
            a.rv.addOnLayoutChangeListener(lcl);
            acl = new RecyclerView.OnChildAttachStateChangeListener() {
                @Override public void onChildViewAttachedToWindow(View c) {
                    if (c instanceof LineView.Frame) c.setAlpha(pair() ? alphaOf(c) : 1f);
                }
                @Override public void onChildViewDetachedFromWindow(View c) { }
            };
            a.rv.addOnChildAttachStateChangeListener(acl);
            // every frame: each line's alpha follows where it is, so the old pair fades out while it slides away
            pdl = () -> { applyAlpha(); return true; };
            a.rv.getViewTreeObserver().addOnPreDrawListener(pdl);
            a.rv.invalidateItemDecorations();         // tight, even spacing while the window is open
            a.ui.postDelayed(() -> { padFix(); update(true); }, 200);
        } else {
            unregister();
            if (lcl != null) { a.rv.removeOnLayoutChangeListener(lcl); lcl = null; }
            if (acl != null) { a.rv.removeOnChildAttachStateChangeListener(acl); acl = null; }
            if (pdl != null) { a.rv.getViewTreeObserver().removeOnPreDrawListener(pdl); pdl = null; }
            pairMode = false;
            ls = null;
            for (int i = 0; i < a.rv.getChildCount(); i++) a.rv.getChildAt(i).setAlpha(1f);   // every line visible again
            a.tempFs(savedFs);
            a.ad.notifyItemRangeChanged(0, a.ad.getItemCount(), ReaderAdapter.STYLE);          // sizes back to the user's own
            a.rv.invalidateItemDecorations();
            a.fixPad();
            if (!wasFull) a.setFull(false);
            int l = a.curLine >= 0 ? a.curLine : a.centerLine();
            if (l >= 0) a.ui.postDelayed(() -> a.reveal(a.curLine >= 0 ? a.curLine : l, false), 120);
        }
    }

    private void register() {
        if (rx != null) return;
        rx = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                String x = i.getAction();
                if (x == null) return;
                if (x.equals(act("PREV"))) a.stepLine(-1);
                else if (x.equals(act("NEXT"))) a.stepLine(1);
                else if (x.equals(act("PLAY"))) a.togglePlay();
                a.ui.postDelayed(Pip.this::refresh, 250);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(act("PREV"));
        f.addAction(act("PLAY"));
        f.addAction(act("NEXT"));
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(rx, f);
    }

    void unregister() {
        if (rx == null) return;
        try { a.unregisterReceiver(rx); } catch (Throwable ignored) { }
        rx = null;
    }
}
