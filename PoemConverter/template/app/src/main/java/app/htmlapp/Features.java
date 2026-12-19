package app.htmlapp;

import android.animation.LayoutTransition;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.SystemClock;
import android.text.Html;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Locale;

/** Everything behind the buttons: settings, bookmarks, line panel, waving UI, speed, repeat, sleep, memorising, sharing. */
final class Features {
    private Features() {}

    static String hex(int c) { return String.format(Locale.US, "#%06x", c & 0xffffff); }

    // ================================================================== bookmarks

    static final class Bm { String n; int l; double t; String s; long d; int imp; }

    static ArrayList<Bm> loadBms(String json) {
        ArrayList<Bm> r = new ArrayList<>();
        if (json == null) return r;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Bm b = new Bm();
                b.n = o.optString("n", "نقطة " + (i + 1));
                b.l = o.optInt("l", 0);
                b.t = o.optDouble("t", Double.NaN);
                b.s = o.optString("s", "");
                b.d = o.optLong("d", 0);
                b.imp = o.optInt("i", 0);
                r.add(b);
            }
        } catch (Exception ignored) { }
        return r;
    }

    static void saveBms(MainActivity a) {
        JSONArray arr = new JSONArray();
        try {
            for (Bm b : a.bms) {
                JSONObject o = new JSONObject().put("n", b.n).put("l", b.l).put("s", b.s).put("d", b.d).put("i", b.imp);
                if (!Double.isNaN(b.t)) o.put("t", b.t);
                arr.put(o);
            }
        } catch (Exception ignored) { }
        a.put("bm", arr.toString());
    }

    static String snippet(MainActivity a, int l) {
        String[] w = a.p.words[l];
        if (w == null) return "";
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < Math.min(6, w.length); k++) { if (k > 0) b.append(' '); b.append(w[k]); }
        return b.toString();
    }

    static void saveBm(MainActivity a) {
        int l = a.centerLine();
        if (l < 0) { a.toast("مفيش موضع ظاهر"); return; }
        int n = 1;
        while (true) {
            boolean used = false;
            for (Bm b : a.bms) if (("نقطة " + n).equals(b.n)) { used = true; break; }
            if (!used) break;
            n++;
        }
        Bm b = new Bm();
        b.n = "نقطة " + n;
        b.l = l;
        b.t = a.p.lineT[l];
        // السطر اللي بيتقري دلوقتي ظاهر؟ نحفظ وقت الصوت بالظبط بدل بداية البيت
        if (a.ctl != null && a.sourceSet && a.curLine >= 0 && a.lineVisible(a.curLine)) {
            b.l = a.curLine;
            b.t = a.ctl.getCurrentPosition() / 1000.0;
        }
        b.s = snippet(a, b.l);
        b.d = System.currentTimeMillis();
        a.bms.add(b);
        saveBms(a);
        Kit.bump(a.bBk);
        a.toast("اتحفظ: نقطة " + n);
    }

    /** The line being read now (if it is on screen), otherwise the line in the middle of the screen. */
    static int bmLine(MainActivity a) {
        if (a.ctl != null && a.sourceSet && a.curLine >= 0 && a.lineVisible(a.curLine)) return a.curLine;
        return a.centerLine();
    }

    /** Save from the START of the current line (fromStanza: from the first line after the previous gap). */
    static void saveBmStart(MainActivity a, boolean fromStanza) {
        int l = bmLine(a);
        if (l < 0 || l >= a.p.n || a.p.words[l] == null) { a.toast("مفيش موضع ظاهر"); return; }
        if (fromStanza) while (l > 0 && a.p.words[l - 1] != null) l--;
        int n = 1;
        while (true) {
            boolean used = false;
            for (Bm b : a.bms) if (("نقطة " + n).equals(b.n)) { used = true; break; }
            if (!used) break;
            n++;
        }
        Bm b = new Bm();
        b.n = "نقطة " + n;
        b.l = l;
        b.t = a.p.lineT[l];
        b.s = snippet(a, l);
        b.d = System.currentTimeMillis();
        a.bms.add(b);
        saveBms(a);
        Kit.bump(a.bBk);
        a.toast("اتحفظ من بداية " + (fromStanza ? "المقطع" : "البيت") + ": نقطة " + n);
    }

    static String bmQuery = "";
    static Bm bmEditing;

    private static TextView bmPill(MainActivity a, String s, int color) {
        TextView t = Kit.text(a, s, 11.5f, color);
        t.setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(2));
        t.setBackground(Kit.round(Kit.alpha(color, .14f), a.dp(10)));
        return t;
    }

    private static LinearLayout bmTile(MainActivity a, String label, String icon, View.OnClickListener l) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.HORIZONTAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(a.dp(8), a.dp(11), a.dp(8), a.dp(11));
        t.setBackground(Kit.stroke(Kit.alpha(a.th.ac, .10f), Kit.alpha(a.th.ac, .45f), Math.max(1, a.dp(1)), a.dp(14)));
        ImageView iv = new ImageView(a);
        iv.setImageDrawable(new IconDrawable(icon, a.th.ac));
        t.addView(iv, new LinearLayout.LayoutParams(a.dp(18), a.dp(18)));
        TextView tv = Kit.text(a, label, 13.6f, a.th.ac);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(a.dp(6), 0, 0, 0);
        t.addView(tv);
        t.setOnClickListener(l);
        Kit.press(t);
        return t;
    }

    static void openBms(MainActivity a) {
        bmQuery = "";
        bmEditing = null;
        new Sheet(a, "النقاط المحفوظة", "bookmark", (s, body) -> buildBms(a, s, body)).show();
    }

    private static void buildBms(MainActivity a, Sheet s, LinearLayout body) {
        // ---- quick save: two tiles side by side
        LinearLayout tiles = new LinearLayout(a);
        tiles.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout t1 = bmTile(a, "من بداية البيت", "bookmark", v -> { saveBmStart(a, false); s.rebuild(); });
        LinearLayout t2 = bmTile(a, "من بداية المقطع", "bookmark", v -> { saveBmStart(a, true); s.rebuild(); });
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p2.setMarginStart(a.dp(8));
        tiles.addView(t1, p1);
        tiles.addView(t2, p2);
        body.addView(tiles, Kit.margins(Kit.mw(), a, 4, 0, 4));
        if (a.bms.isEmpty()) {
            TextView e = Kit.text(a, "مفيش نقاط محفوظة لسه.\nاضغط على زر الحفظ وانت بتقرا، أو استخدم الزرين فوق.", 15f, a.th.mu);
            e.setGravity(Gravity.CENTER);
            e.setPadding(a.dp(8), a.dp(26), a.dp(8), a.dp(26));
            body.addView(e, Kit.mw());
            return;
        }

        // ---- search + view options (these rebuild the sheet; typing and starring only refill the list)
        final int fl = a.sp.getInt("bmF", 0), so = a.sp.getInt("bmS", 0), vm = a.sp.getInt("bmV", 0);
        final TextView sum = Kit.text(a, "", 13.6f, a.th.mu);
        sum.setPadding(a.dp(4), a.dp(10), a.dp(4), a.dp(4));
        body.addView(sum, Kit.mw());
        final EditText q = Kit.field(a, "ابحث بالاسم أو بكلام البيت أو رقم البيت…", false);
        q.setText(bmQuery);
        body.addView(q, Kit.margins(Kit.mw(), a, 2, 0, 6));
        body.addView(Kit.seg(a, new String[]{"الكل", "المهم", "الفرعي"}, fl, false, k -> { a.put("bmF", k); s.rebuild(); }));
        body.addView(Kit.seg(a, new String[]{"ترتيبي أنا", "بالموضع", "المهم الأول"}, so, false, k -> { a.put("bmS", k); s.rebuild(); }));
        body.addView(Kit.seg(a, new String[]{"بطاقات", "قائمة مضغوطة"}, vm, false, k -> { a.put("bmV", k); s.rebuild(); }));

        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        body.addView(box, Kit.margins(Kit.mw(), a, 8, 0, 0));
        final Runnable[] fill = new Runnable[1];
        fill[0] = () -> fillBms(a, s, box, sum, fl, so, vm, fill[0]);
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence c, int x, int y, int z) { }
            @Override public void afterTextChanged(android.text.Editable e) { bmQuery = e.toString(); fill[0].run(); }
        });
        fill[0].run();
    }

    private static boolean bmMatch(MainActivity a, Bm b, String q, String qn) {
        if (q.isEmpty()) return true;
        if (Text.nk(b.n).contains(qn) || Text.nk(b.s).contains(qn)) return true;
        int o = b.l >= 0 && b.l < a.ordOf.length ? a.ordOf[b.l] : 0;
        return q.matches("\\d+") && o > 0 && String.valueOf(o).equals(q);
    }

    private static void fillBms(MainActivity a, Sheet s, LinearLayout box, TextView sum, int fl, int so, int vm, Runnable again) {
        box.removeAllViews();
        int nImp = 0;
        for (Bm x : a.bms) if (x.imp == 1) nImp++;
        final String q = bmQuery.trim(), qn = Text.nk(q);
        final ArrayList<Bm> vis = new ArrayList<>();
        for (Bm x : a.bms) if ((fl == 0 || (fl == 1 && x.imp == 1) || (fl == 2 && x.imp == 0)) && bmMatch(a, x, q, qn)) vis.add(x);
        if (so == 1) java.util.Collections.sort(vis, (x, y) -> x.l != y.l ? Integer.compare(x.l, y.l)
                : Double.compare(Double.isNaN(x.t) ? 0 : x.t, Double.isNaN(y.t) ? 0 : y.t));
        else if (so == 2) java.util.Collections.sort(vis, (x, y) -> Integer.compare(y.imp, x.imp));
        sum.setText(a.bms.size() + " نقطة · " + nImp + " مهم · " + (a.bms.size() - nImp) + " فرعي" + (vis.size() != a.bms.size() ? "  —  ظاهر " + vis.size() : ""));
        if (vis.isEmpty()) {
            TextView e = Kit.text(a, q.isEmpty() ? (fl == 1 ? "مفيش نقاط مهمة. اضغط النجمة جنب أي نقطة." : "مفيش نقاط فرعية.") : "مفيش نتيجة للبحث.", 14.5f, a.th.mu);
            e.setGravity(Gravity.CENTER);
            e.setPadding(a.dp(8), a.dp(22), a.dp(8), a.dp(22));
            box.addView(e, Kit.mw());
            return;
        }
        if (so == 0 && fl == 0 && q.isEmpty()) box.addView(Kit.hint(a, "الأسهم ↑↓ بتحرّك النقطة في ترتيبك."));
        int lastImp = -1, shown = 0;
        for (int i = 0; i < vis.size(); i++) {
            final Bm b = vis.get(i);
            if (so == 2 && fl == 0 && b.imp != lastImp) {
                int cnt = 0;
                for (Bm x : vis) if (x.imp == b.imp) cnt++;
                TextView h = Kit.text(a, (b.imp == 1 ? "★ المهم" : "الفرعي") + "  (" + cnt + ")", 13.2f, b.imp == 1 ? a.th.ac : a.th.mu);
                h.setTypeface(Typeface.DEFAULT_BOLD);
                h.setPadding(a.dp(4), a.dp(i == 0 ? 2 : 12), a.dp(4), a.dp(4));
                box.addView(h, Kit.mw());
                lastImp = b.imp;
            }
            box.addView(bmRow(a, s, b, i, vis, so, vm, again), Kit.margins(Kit.mw(), a, 0, 0, 7));
        }
    }

    private static View bmRow(MainActivity a, Sheet s, Bm b, int i, ArrayList<Bm> vis, int so, int vm, Runnable again) {
        final boolean editing = b == bmEditing;
        final boolean compact = vm == 1 && !editing;
        final int ord = b.l >= 0 && b.l < a.ordOf.length ? a.ordOf[b.l] : 0;
        final LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(a.dp(10), a.dp(compact ? 7 : 10), a.dp(8), a.dp(compact ? 7 : 10));
        row.setBackground(Kit.stroke(editing ? Kit.alpha(a.th.ac, .08f) : a.th.bg, b.imp == 1 || editing ? Kit.alpha(a.th.ac, .6f) : a.th.ln, Math.max(1, a.dp(b.imp == 1 ? 2 : 1)), a.dp(16)));
        final View.OnClickListener go = v -> { s.close(); a.gotoTime(b.l, b.t); };
        if (!editing) row.setOnClickListener(go);

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView num = Kit.text(a, String.valueOf(i + 1), 12.5f, b.imp == 1 ? a.th.on : a.th.mu);
        num.setGravity(Gravity.CENTER);
        num.setTypeface(Typeface.DEFAULT_BOLD);
        num.setBackground(Kit.round(b.imp == 1 ? a.th.ac : Kit.alpha(a.th.mu, .16f), a.dp(12)));
        top.addView(num, new LinearLayout.LayoutParams(a.dp(26), a.dp(26)));

        LinearLayout mid = new LinearLayout(a);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(a.dp(10), 0, a.dp(6), 0);
        if (editing) {
            final EditText in = Kit.field(a, "اسم النقطة", false);
            in.setText(b.n);
            in.setSelection(in.getText().length());
            final Runnable commit = () -> {
                String t = in.getText().toString().trim();
                b.n = t.isEmpty() ? "نقطة " + (a.bms.indexOf(b) + 1) : t;
                saveBms(a);
                bmEditing = null;
                again.run();
            };
            in.setOnEditorActionListener((v, id, e) -> { commit.run(); return true; });
            mid.addView(in, Kit.mw());
            row.setTag(commit);
        } else {
            TextView nm = Kit.text(a, b.n, compact ? 14.8f : 16f, a.th.tx);
            nm.setTypeface(Typeface.DEFAULT_BOLD);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            mid.addView(nm, Kit.mw());
            if (compact) {
                TextView sn = Kit.text(a, (Double.isNaN(b.t) ? "" : Text.fm(b.t) + " · ") + b.s, 12.4f, a.th.mu);
                sn.setSingleLine(true);
                sn.setEllipsize(android.text.TextUtils.TruncateAt.END);
                mid.addView(sn, Kit.mw());
            } else {
                LinearLayout chips = new LinearLayout(a);
                chips.setOrientation(LinearLayout.HORIZONTAL);
                if (!Double.isNaN(b.t)) chips.addView(bmPill(a, Text.fm(b.t), a.th.ac));
                if (ord > 0) {
                    TextView pv = bmPill(a, "بيت " + ord, a.th.mu);
                    LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    pp.setMarginStart(a.dp(6));
                    chips.addView(pv, pp);
                }
                mid.addView(chips, Kit.margins(Kit.mw(), a, 4, 0, 0));
            }
        }
        top.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView star = Kit.iconBtn(a, "star", b.imp == 1 ? a.th.ac : a.th.mu, v -> {
            b.imp = b.imp == 1 ? 0 : 1;
            saveBms(a);
            Kit.haptic(v);
            s.rebuild();
        });
        if (b.imp == 1) star.setBackground(Kit.round(Kit.alpha(a.th.ac, .2f), a.dp(19)));
        top.addView(star);
        row.addView(top, Kit.mw());

        if (!compact && !editing) {
            TextView sn = Kit.text(a, b.s, 14f, a.th.mu);
            sn.setMaxLines(2);
            sn.setEllipsize(android.text.TextUtils.TruncateAt.END);
            sn.setPadding(a.dp(4), a.dp(6), a.dp(4), 0);
            row.addView(sn, Kit.mw());
        }

        // ---- actions
        LinearLayout bot = new LinearLayout(a);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        bot.setGravity(Gravity.CENTER_VERTICAL);
        if (editing) {
            TextView done = Kit.smallBtn(a, "تم");
            done.setOnClickListener(v -> { Object c = row.getTag(); if (c instanceof Runnable) ((Runnable) c).run(); });
            bot.addView(done);
            View sp = new View(a);
            bot.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
            bot.addView(Kit.iconBtn(a, "trash", a.th.ac, v -> row.animate().alpha(0f).translationX(a.dp(18) * (a.p.rtl ? -1 : 1))
                    .setDuration(230).withEndAction(() -> {
                        a.bms.remove(b);
                        bmEditing = null;
                        saveBms(a);
                        s.rebuild();
                    }).start()));
            row.addView(bot, Kit.margins(Kit.mw(), a, 8, 0, 0));
            return row;
        }
        if (!compact) {
            TextView gb = Kit.smallBtn(a, "اذهب لها");
            gb.setOnClickListener(go);
            bot.addView(gb);
        }
        if (!compact) {
            // in the compact row the buttons sit beside the name; a weighted spacer here
            // would swallow all the width and squeeze the name/time to zero
            View sp = new View(a);
            bot.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        }
        final int pos = i;
        if (so == 0 && bmQuery.trim().isEmpty()) {
            if (pos > 0) bot.addView(Kit.iconBtn(a, "arrow-up", a.th.ac, v -> bmSwap(a, b, vis.get(pos - 1), s)));
            if (pos < vis.size() - 1) bot.addView(Kit.iconBtn(a, "arrow-down", a.th.ac, v -> bmSwap(a, b, vis.get(pos + 1), s)));
        }
        bot.addView(Kit.iconBtn(a, "pencil", a.th.mu, v -> { bmEditing = b; again.run(); }));
        if (compact) top.addView(bot);
        else row.addView(bot, Kit.margins(Kit.mw(), a, 6, 0, 0));
        return row;
    }

    /** Swap two saved points in my own order. */
    private static void bmSwap(MainActivity a, Bm x, Bm y, Sheet s) {
        int i = a.bms.indexOf(x), j = a.bms.indexOf(y);
        if (i < 0 || j < 0) return;
        a.bms.set(i, y);
        a.bms.set(j, x);
        saveBms(a);
        s.rebuild();
    }

    // ================================================================== small cards under the tools

    private static LinearLayout headRow(MainActivity a, TextView left, View right) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (right != null) r.addView(right);
        return r;
    }

    private static LinearLayout hints(MainActivity a, String l, String r) {
        LinearLayout h = new LinearLayout(a);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.addView(Kit.text(a, l, 12f, a.th.mu), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        h.addView(Kit.text(a, r, 12f, a.th.mu));
        return h;
    }

    static void fuzzyPanel(MainActivity a, LinearLayout box) {
        final TextView l = Kit.text(a, "نسبة التقريب: " + a.fzP + "%", 15.2f, a.th.tx);
        TextView t = Kit.smallBtn(a, a.fzOn ? "تقريبي" : "دقيق");
        t.setPadding(a.dp(14), a.dp(4), a.dp(14), a.dp(4));
        t.setOnClickListener(v -> { a.fzOn = !a.fzOn; a.fuzzyChanged(); });
        box.addView(headRow(a, l, t), Kit.mw());
        SeekBar s = Kit.slider(a, 0, 100, 5, a.fzP, v -> {
            a.fzP = (int) Math.round(v);
            l.setText("نسبة التقريب: " + a.fzP + "%");
            a.put("fzP", a.fzP);
            a.styleTools();
            a.ui.removeCallbacks(a.searchRun);
            if (!a.q.getText().toString().trim().isEmpty()) a.ui.postDelayed(a.searchRun, 140);
        });
        s.setEnabled(a.fzOn);
        s.setAlpha(a.fzOn ? 1f : .4f);
        box.addView(s, Kit.margins(Kit.mw(), a, 8, 0, 2));
        box.addView(hints(a, "أدق", "أوسع"), Kit.mw());
    }

    // ---------------------------------------------------------------- repeat

    static TextView rpStatus;

    static String rpStatusText(MainActivity a) {
        if (!a.rpOn) return "التكرار: واقف";
        String n = a.rpN == 0 ? "∞" : String.valueOf(a.rpN);
        return "التكرار شغّال · المرة " + Math.min(a.rpDone + 1, a.rpN == 0 ? Integer.MAX_VALUE : a.rpN) + " من " + n;
    }

    static void refreshRepeat(MainActivity a) {
        if (rpStatus != null) rpStatus.setText(rpStatusText(a));
        a.styleTools();
    }

    static void repeatPanel(MainActivity a, LinearLayout box) {
        rpStatus = Kit.text(a, rpStatusText(a), 15.2f, a.th.tx);
        TextView go = Kit.smallBtn(a, a.rpOn ? "وقّف" : "ابدأ");
        go.setPadding(a.dp(14), a.dp(4), a.dp(14), a.dp(4));
        go.setOnClickListener(v -> { a.toggleRepeat(); a.rpPanel.rebuild(); });
        box.addView(headRow(a, rpStatus, go), Kit.mw());
        box.addView(Kit.seg(a, new String[]{"الشطر", "البيت", "من سطر لسطر"}, a.rpMode, false, k -> {
            a.rpMode = k;
            a.put("rpMode", k);
            a.ui.postDelayed(() -> a.rpPanel.rebuild(), 280);
        }));
        if (a.rpMode == 2) {
            box.addView(Kit.rangeRow(a, a.rpA, a.rpB, "", (x, y) -> {
                a.rpA = x;
                a.rpB = y;
                a.put("rpA", x);
                a.put("rpB", y);
            }));
        }
        box.addView(Kit.stepper(a, "عدد المرات", 1, 11, () -> a.rpN == 0 ? 11 : a.rpN,
                v -> v >= 11 ? "∞" : String.valueOf(v), v -> {
                    a.rpN = v >= 11 ? 0 : v;
                    a.put("rpN", a.rpN);
                    refreshRepeat(a);
                }));
        final LinearLayout gl = Kit.label(a, "سكوت بين كل مرة", gapLabel(a.rpGap));
        gl.setLayoutParams(Kit.margins(Kit.mw(), a, 4, 4, 0));
        box.addView(gl);
        box.addView(Kit.slider(a, 0, 10, 1, a.rpGap, v -> {
            a.rpGap = (int) Math.round(v);
            a.put("rpGap", a.rpGap);
            Kit.labelValue(gl).setText(gapLabel(a.rpGap));
        }), Kit.mw());
        box.addView(Kit.hint(a, "ضغطة على الزر تبدأ أو توقف التكرار. البيت = السطر واللي بعده. السكوت يديك وقت تردد ورا الصوت."));
    }

    private static String gapLabel(int s) { return s == 0 ? "بدون" : s + " ث"; }

    private static long startMs(MainActivity a, int line) { return Math.max(0, (long) ((a.p.lineT[line] - .15) * 1000)); }

    private static long endMs(MainActivity a, int line, long dur) {
        int o = a.ordOf[line];
        if (o < a.p.verses.length) return (long) (a.p.lineT[a.p.verses[o]] * 1000) - 60;
        return dur > 0 ? dur - 150 : Long.MAX_VALUE;
    }

    /** Start repeating. line >= 0 = this exact line (from the line panel); -1 = by the repeat settings. */
    static void startRepeat(MainActivity a, int line) {
        int anchor = line >= 0 ? line : (a.curLine >= 0 ? a.curLine : a.centerLine());
        if (anchor < 0) return;
        if (!a.hasAudio) { a.toast("اختر الملف الصوتي أولاً"); a.pickAudio(); return; }
        if (a.ctl == null || !a.sourceSet) { a.toast("الصوت لسه بيتحمّل…"); return; }
        int nv = a.p.verses.length, s, e;
        String what;
        if (line >= 0 || a.rpMode == 0) { s = e = anchor; what = "الشطر"; }
        else if (a.rpMode == 1) {
            int o = a.ordOf[anchor], first = o - ((o - 1) % 2);
            s = a.p.verses[first - 1];
            e = first < nv ? a.p.verses[first] : s;
            what = "البيت";
        } else {
            int x = a.rpA > 0 ? a.rpA : a.visOrd(), y = a.rpB > 0 ? a.rpB : x;
            if (y < x) { int t = x; x = y; y = t; }
            x = Math.max(1, Math.min(nv, x));
            y = Math.max(1, Math.min(nv, y));
            s = a.p.verses[x - 1];
            e = a.p.verses[y - 1];
            what = "من " + x + " إلى " + y;
        }
        a.rpStart = s;
        a.rpEnd = e;
        a.rpDone = 0;
        a.rpWaiting = false;
        a.rpOn = true;
        a.ctl.seekTo(startMs(a, s));
        a.ctl.play();
        refreshRepeat(a);
        Kit.bump(a.bRp);
        a.toast("تكرار " + what + " " + (a.rpN == 0 ? "بلا نهاية" : "×" + a.rpN));
    }

    static void stopRepeat(MainActivity a, boolean toast) {
        a.rpOn = false;
        a.rpWaiting = false;
        refreshRepeat(a);
        if (a.rpPanel != null) a.rpPanel.rebuild();
        if (toast) a.toast("وقف التكرار");
    }

    static void repeatTick(MainActivity a, long pos, long dur) {
        if (a.rpWaiting || a.rpStart < 0) return;
        final long st = startMs(a, a.rpStart);
        long en = endMs(a, a.rpEnd, dur);
        if (pos < st - 1500 || pos > en + 2500) { stopRepeat(a, false); a.toast("وقف التكرار (اتحركت لمكان تاني)"); return; }
        if (pos < en) return;
        a.rpDone++;
        if (a.rpN > 0 && a.rpDone >= a.rpN) { stopRepeat(a, false); a.toast("خلص التكرار"); return; }
        a.rpWaiting = true;
        long gap = a.rpGap * 1000L;
        if (gap > 0) a.ctl.pause();
        refreshRepeat(a);
        a.ui.postDelayed(() -> {
            a.rpWaiting = false;
            if (!a.rpOn || a.ctl == null) return;
            a.ctl.seekTo(st);
            a.ctl.play();
        }, Math.max(30, gap));
    }

    // ---------------------------------------------------------------- sleep timer

    static TextView tmStatus;

    static String tmText(MainActivity a) {
        if (a.slEndAt > 0) return "باقي " + Text.fm((a.slEndAt - SystemClock.uptimeMillis()) / 1000.0);
        if (a.slVerse) return "هيقف في آخر البيت";
        return "مقفول";
    }

    static void timerPanel(MainActivity a, LinearLayout box) {
        TextView l = Kit.text(a, "مؤقّت النوم", 15.2f, a.th.tx);
        tmStatus = Kit.text(a, tmText(a), 13.6f, a.th.mu);
        box.addView(headRow(a, l, tmStatus), Kit.mw());
        Kit.Flow f = new Kit.Flow(a, a.dp(6));
        int[] mins = {15, 30, 45, 60, 90};
        for (int m : mins) {
            TextView b = Kit.smallBtn(a, m + " دقيقة");
            b.setOnClickListener(v -> setSleep(a, m));
            f.addView(b, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        TextView ev = Kit.smallBtn(a, "آخر البيت");
        ev.setOnClickListener(v -> setSleepVerse(a));
        f.addView(ev, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(f, Kit.margins(Kit.mw(), a, 10, 0, 4));
        if (a.slEndAt > 0 || a.slVerse) {
            TextView c = Kit.addBtn(a, "إلغاء المؤقّت", "x");
            c.setOnClickListener(v -> { cancelSleep(a); a.toast("اتلغى المؤقّت"); });
            box.addView(c);
        }
        box.addView(Kit.hint(a, "الصوت بيوطى بالتدريج قبل ما يقف."));
    }

    static void setSleep(MainActivity a, int min) {
        a.cancelFade();
        a.slVerse = false;
        a.slEndAt = SystemClock.uptimeMillis() + min * 60000L;
        a.styleTools();
        a.tmPanel.rebuild();
        a.toast("هيقف الصوت بعد " + min + " دقيقة");
    }

    static void setSleepVerse(MainActivity a) {
        int anchor = a.curLine >= 0 ? a.curLine : a.centerLine();
        if (anchor < 0) return;
        int o = a.ordOf[anchor], first = o - ((o - 1) % 2), nv = a.p.verses.length;
        a.slEndLine = first < nv ? a.p.verses[first] : a.p.verses[first - 1];
        a.slVerse = true;
        a.slEndAt = 0;
        a.cancelFade();
        a.styleTools();
        a.tmPanel.rebuild();
        a.toast("هيقف الصوت في آخر البيت");
    }

    static void cancelSleep(MainActivity a) {
        a.slEndAt = 0;
        a.slVerse = false;
        a.slEndLine = -1;
        a.cancelFade();
        a.styleTools();
        a.tmPanel.rebuild();
    }

    private static long lastTmUpd;

    static void sleepTick(MainActivity a, long now) {
        long left = a.slEndAt - now;
        if (tmStatus != null && now - lastTmUpd > 500) { lastTmUpd = now; tmStatus.setText(tmText(a)); }
        if (a.fadeAn != null) return;
        if (left <= 8000) {
            if (a.ctl == null || !a.ctl.isPlaying()) {
                if (left <= 0) { a.slEndAt = 0; a.styleTools(); a.tmPanel.rebuild(); }
                return;
            }
            sleepNow(a, Math.max(300, left));
        }
    }

    /** Fade the volume down over ms, then pause and put the volume back. */
    static void sleepNow(MainActivity a, long ms) {
        if (a.ctl == null || a.fadeAn != null) return;
        final float v0 = a.ctl.getVolume();
        a.fadeAn = ValueAnimator.ofFloat(v0, 0f);
        a.fadeAn.setDuration(ms);
        a.fadeAn.addUpdateListener(x -> { if (a.ctl != null) a.ctl.setVolume((float) x.getAnimatedValue()); });
        a.fadeAn.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator an) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator an) {
                if (cancelled) return;
                if (a.ctl != null) { a.ctl.pause(); a.ctl.setVolume(v0 > 0 ? v0 : 1f); }
                a.fadeAn = null;
                a.slEndAt = 0;
                a.slVerse = false;
                a.slEndLine = -1;
                a.styleTools();
                a.tmPanel.rebuild();
                a.toast("وقف الصوت (مؤقّت النوم)");
            }
        });
        a.fadeAn.start();
    }

    // ================================================================== settings
    //
    // The settings are a short home page of group cards (each with a live summary) + a search box that finds any single
    // setting by name; a card opens its group on its own page with a back arrow. Every option that used to hide behind a
    // long-press now has a visible button.

    private static final String[][] SET_PAGES = {
            // key, title, icon
            {"audio", "الصوت والتتبع", "headphones"},
            {"pip", "النافذة العائمة", "pip"},
            {"screen", "الشاشة والعرض", "maximize"},
            {"look", "المظهر والخط", "sun"},
            {"wave", "تموّج الأسطر", "approx"},
            {"text", "النص والمحاذاة والتصدير", "pencil"},
            {"memo", "الحفظ والخصوصية", "eye-off"},
            {"backup", "نسخة احتياطية", "download"},
    };

    /** Every single setting, for the search box: page key, name, extra words people may type. */
    private static final String[][] SET_ITEMS = {
            {"audio", "تغيير الصوت", "ملف صوت أوديو"},
            {"audio", "تقديم التتبع", "تأخير الكلمة متأخرة متقدمة مللي ثانية مزامنة"},
            {"audio", "الانتقال التلقائي لمكان القراءة", "تتبع تلقائي يرجع"},
            {"audio", "خيارات التتبع", "شريط البيت مربع الكلمة وقت الرجوع"},
            {"audio", "السرعة", "سرعة العودة سرعة التتبع سرعة التمرير"},
            {"pip", "النافذة العائمة", "pip زوم خروج التطبيق"},
            {"pip", "عدد السطور في النافذة العائمة", "ابيات"},
            {"pip", "حجم الخط بالنسبة للنافذة", "خط نافذة"},
            {"screen", "ملء الشاشة", "اخفاء الازرار"},
            {"screen", "ملء الشاشة حتى فتحة الكاميرا", "نوتش قطع"},
            {"screen", "مساحة الكاميرا", "تنزيل الشريط"},
            {"screen", "إبقاء الشاشة منوّرة", "سهر اضاءة لا تنطفئ"},
            {"screen", "تعديل شكل الشاشة", "نقل الازرار اخفاء لون شريط"},
            {"look", "الثيم والألوان", "خلفية اسود amoled فاتح داكن"},
            {"look", "تخصيص ألوان الثيم", "لون النص الكلمة الحالية شريط التتبع"},
            {"look", "حجم الخط", "تكبير تصغير"},
            {"look", "توهّج النص", "glow"},
            {"wave", "تفعيل التموّج", "يمين شمال تبديل"},
            {"wave", "نقاط التموّج", "موجة جديدة"},
            {"wave", "كلمات تتجاهل سطورها", "استثناء"},
            {"wave", "البعد بين اليمين والشمال", "مسافة افقية"},
            {"wave", "المسافة بين السطور", "مسافة راسية"},
            {"text", "تعديل النص والمحاذاة", "نموذج عربي كرت الشاشة سامسونج دقة 32 16"},
            {"text", "مسح شامل لمناطق الخلل", "اخطاء توقيت حرف كلمة كلام زائد"},
            {"text", "تصدير HTML", "html audiostory"},
            {"text", "حذف النموذج المنزّل", "مسح الموديلات تنزيل"},
            {"memo", "اختبار الحفظ", "اخفاء كلمات اسطر"},
            {"memo", "منع تحديد ونسخ النص", "نسخ تحديد"},
            {"backup", "نسخة احتياطية", "حفظ ملف استرجاع نقل جهاز"},
    };

    private static String[] setPage(String key) {
        for (String[] p : SET_PAGES) if (p[0].equals(key)) return p;
        return SET_PAGES[0];
    }

    static void settings(MainActivity a) { settings(a, null); }

    /** Open the settings straight on one group (key from SET_PAGES), or on the home page when key is null. */
    static void settings(MainActivity a, String key) {
        final Sheet sh = new Sheet(a, "الإعدادات", "settings", (s, b) -> settingsBody(a, s, b));
        sh.onBack = () -> sh.nav(null, "الإعدادات", "settings");
        if (key != null) {
            String[] p = setPage(key);
            sh.page = p[0];
            sh.title = p[1];
            sh.icon = p[2];
        }
        sh.show();
    }

    private static LinearLayout actionRow(MainActivity a, String icon, String title, String sub) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        r.setBackground(Kit.stroke(Color.TRANSPARENT, a.th.ln, a.dp(1), a.dp(14)));
        ImageView ic = new ImageView(a);
        ic.setImageDrawable(new IconDrawable(icon, a.th.ac));
        r.addView(ic, new LinearLayout.LayoutParams(a.dp(20), a.dp(20)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(a.dp(10), 0, a.dp(10), 0);
        col.addView(Kit.text(a, title, 15.2f, a.th.ac));
        TextView st = Kit.text(a, sub, 12f, a.th.mu);
        st.setTag("sub");
        col.addView(st);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Kit.press(r);
        r.setLayoutParams(Kit.margins(Kit.mw(), a, 10, 0, 2));
        return r;
    }

    static String offText(int ms) {
        return (ms > 0 ? "+" : "") + ms + " ملّي ثانية";
    }

    static String speedSummary(MainActivity a) {
        return "العودة ×" + Text.num(a.spReturn) + " · التتبّع ×" + Text.num(a.spTrack) + " · التمرير ×" + Text.num(a.spScroll);
    }

    static String rangeText(int x, int y) {
        if (x <= 0 && y <= 0) return "على كل القصيدة";
        return "من سطر " + (x <= 0 ? 1 : x) + " إلى " + (y <= 0 ? "الآخر" : String.valueOf(y));
    }

    private static final String[] MEMO_MODES = {"كل الأبيات", "اللي جاي بس", "كلمات متفرقة"};

    /** A small titled group inside a settings page. */
    private static void section(MainActivity a, LinearLayout b, String icon, String title, boolean first) {
        if (!first) {
            View dv = new View(a);
            dv.setBackgroundColor(a.th.ln);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, a.dp(1)));
            dl.setMargins(0, a.dp(22), 0, 0);
            b.addView(dv, dl);
        }
        TextView t = Kit.text(a, title, 16f, a.th.ac);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(new IconDrawable(icon, a.th.ac, a.dp(20)), null, null, null);
        t.setCompoundDrawablePadding(a.dp(8));
        b.addView(t, Kit.margins(Kit.mw(), a, first ? 4 : 14, 4, 6));
    }

    /** One line that says what the group on this page is for. */
    private static void pageNote(MainActivity a, LinearLayout b, String s) {
        TextView n = Kit.text(a, s, 13f, a.th.mu);
        n.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(8));
        b.addView(n, Kit.mw());
    }

    private static String onOff(boolean v) { return v ? "شغّال" : "مقفول"; }

    private static String pageSummary(MainActivity a, String key) {
        switch (key) {
            case "audio": return "التتبع " + onOff(a.trFollow) + " · التقديم " + offText(a.trOff);
            case "pip":
                if (!Pip.supported(a)) return "جهازك مش بيدعمها";
                return (a.pipOn ? "شغّالة" : "مقفولة") + " · " + (a.pipAll ? "كل السطور" : Text.num(a.pipLines) + " سطر") + " · الخط " + a.pipFill + "%";
            case "screen": return "ملء الشاشة · الكاميرا · الشاشة منوّرة " + onOff(a.keepOn);
            case "look": return a.th.name + " · الخط " + Math.round(a.fs / 1.35f * 100) + "%";
            case "wave": return a.Z.on ? "شغّال · " + a.Z.segs.size() + " نقطة" : "مقفول";
            case "text": return Edits.edited(a) ? "النص متعدّل · المحاذاة · التصدير" : "تعديل النص · المحاذاة · التصدير";
            case "memo": return "اختبار الحفظ " + onOff(a.memoOn) + (a.nosel ? " · منع التحديد" : "");
            default: return "حفظ واسترجاع النقاط والإعدادات";
        }
    }

    private static View homeCard(MainActivity a, String icon, String title, String sum, View.OnClickListener l) {
        Themes.T th = a.th;
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12));
        r.setBackground(Kit.stroke(Kit.alpha(th.ac, .05f), th.ln, a.dp(1), a.dp(16)));
        LinearLayout chip = new LinearLayout(a);
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(Kit.round(Kit.alpha(th.ac, .14f), a.dp(12)));
        ImageView ic = new ImageView(a);
        ic.setImageDrawable(new IconDrawable(icon, th.ac));
        chip.addView(ic, new LinearLayout.LayoutParams(a.dp(22), a.dp(22)));
        r.addView(chip, new LinearLayout.LayoutParams(a.dp(42), a.dp(42)));
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(a.dp(12), 0, a.dp(8), 0);
        TextView t = Kit.text(a, title, 16f, th.tx);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);
        TextView sm = Kit.text(a, sum, 12.2f, th.mu);
        sm.setSingleLine(true);
        sm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(sm);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView go = new ImageView(a);
        go.setImageDrawable(new IconDrawable(a.root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? "arrow-left" : "arrow-right", th.mu));
        r.addView(go, new LinearLayout.LayoutParams(a.dp(18), a.dp(18)));
        r.setOnClickListener(l);
        Kit.press(r);
        r.setLayoutParams(Kit.margins(Kit.mw(), a, 6, 0, 2));
        return r;
    }

    private static void openPage(Sheet s, String key) {
        String[] p = setPage(key);
        s.nav(p[0], p[1], p[2]);
    }

    private static void settingsHome(MainActivity a, Sheet s, LinearLayout b) {
        final EditText q = Kit.field(a, "ابحث عن أي إعداد… (مثلاً: خط، كاميرا، صوت)", false);
        b.addView(q, Kit.margins(Kit.mw(), a, 6, 0, 6));
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        b.addView(list, Kit.mw());
        final Runnable draw = () -> {
            list.removeAllViews();
            String f = Text.nk(q.getText().toString().trim());
            if (f.isEmpty()) {
                for (String[] p : SET_PAGES) {
                    final String key = p[0];
                    list.addView(homeCard(a, p[2], p[1], pageSummary(a, key), v -> openPage(s, key)));
                }
                return;
            }
            int n = 0;
            for (String[] it : SET_ITEMS) {
                if (!Text.nk(it[1] + " " + it[2]).contains(f)) continue;
                final String key = it[0];
                String[] pg = setPage(key);
                list.addView(homeCard(a, pg[2], it[1], "في: " + pg[1], v -> openPage(s, key)));
                n++;
            }
            if (n == 0) {
                TextView none = Kit.text(a, "مفيش إعداد بالاسم ده. جرّب كلمة تانية.", 14f, a.th.mu);
                none.setGravity(Gravity.CENTER);
                none.setPadding(a.dp(8), a.dp(24), a.dp(8), a.dp(24));
                list.addView(none, Kit.mw());
            }
        };
        draw.run();
        q.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int st, int c, int af) { }
            @Override public void onTextChanged(CharSequence x, int st, int bf, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { draw.run(); }
        });
    }

    private static void settingsBody(MainActivity a, Sheet s, LinearLayout b) {
        if (s.page == null) { settingsHome(a, s, b); return; }
        switch (s.page) {
            case "audio": pageAudio(a, s, b); break;
            case "pip": pagePip(a, s, b); break;
            case "screen": pageScreen(a, s, b); break;
            case "look": pageLook(a, s, b); break;
            case "wave": pageNote(a, b, "التبديل بين اليمين والشمال على الأسطر، والمسافات بينها."); zUi(a, s, b); break;
            case "text": Edits.settingsSection(a, b); break;
            case "memo": pageMemo(a, s, b); break;
            default: pageBackup(a, s, b); break;
        }
    }

    // ---------------------------------------------------------------- page: sound & tracking

    private static void pageAudio(MainActivity a, Sheet s, LinearLayout b) {
        section(a, b, "headphones", "الصوت", true);
        final LinearLayout au = actionRow(a, "headphones", "تغيير الصوت", a.audioLabel());
        au.setOnClickListener(v -> { s.close(); a.ui.postDelayed(a::pickAudio, 220); });
        b.addView(au);

        section(a, b, "map-pin", "التتبع", false);
        final LinearLayout trRow = Kit.switchRow(a, "الانتقال التلقائي لمكان القراءة", null, a.trFollow, v -> { a.trFollow = v; a.put("trFollow", v); });
        b.addView(trRow);
        final TextView trH = Kit.hint(a, trackSummary(a));
        b.addView(trH);
        TextView trOpt = Kit.addBtn(a, "خيارات التتبع (وقت الرجوع · الشريط · المربع)", "settings");
        trOpt.setOnClickListener(v -> trackSheet(a, () -> {
            trH.setText(trackSummary(a));
            ((Kit.Toggle) trRow.getTag()).set(a.trFollow, true);
        }));
        b.addView(trOpt);

        final LinearLayout offRow = Kit.label(a, "تقديم التتبع (لو متأخر عن الصوت)", offText(a.trOff));
        b.addView(offRow, Kit.margins(Kit.mw(), a, 14, 0, 0));
        b.addView(Kit.slider(a, -500, 1200, 10, a.trOff, v -> {
            a.setTrOff((int) Math.round(v));
            Kit.labelValue(offRow).setText(offText(a.trOff));
        }), Kit.mw());
        b.addView(Kit.hint(a, "لو الكلمة بتنوّر بعد ما الصوت يقولها زوّد الرقم (جرّب من 150 لـ 300). لو بتنوّر قبله قلّله لتحت الصفر."));

        section(a, b, "zap", "السرعة", false);
        final LinearLayout spd = actionRow(a, "zap", "ضبط السرعات", speedSummary(a));
        final TextView spSub = (TextView) spd.findViewWithTag("sub");
        spd.setOnClickListener(v -> speedSheet(a, () -> spSub.setText(speedSummary(a))));
        b.addView(spd);
        b.addView(Kit.hint(a, "سرعة العودة لمكان القراءة، وحركة مؤشّر التتبع، والتمرير. جواها زر الرجوع للوضع الافتراضي."));
    }

    // ---------------------------------------------------------------- page: floating window

    private static void pagePip(MainActivity a, Sheet s, LinearLayout b) {
        final LinearLayout pipRow = Kit.switchRow(a, "النافذة العائمة لما تطلع من التطبيق", "pip", a.pipOn, v -> {
            a.pipOn = v;
            a.put("pipOn", v);
            if (a.pip != null) a.pip.refresh();
        });
        b.addView(pipRow);
        b.addView(Kit.hint(a, Pip.supported(a)
                ? "بتطلع لما تخرج والصوت شغّال، وأزرارها: سطر للخلف · إيقاف · سطر للأمام."
                : "جهازك مش بيدعم النافذة العائمة."));
        pipBody(a, s, b);
    }

    // ---------------------------------------------------------------- page: screen

    private static void pageScreen(MainActivity a, Sheet s, LinearLayout b) {
        Themes.T th = a.th;
        section(a, b, "maximize", "ملء الشاشة", true);
        LinearLayout fb = new LinearLayout(a);
        fb.setOrientation(LinearLayout.VERTICAL);
        fb.setGravity(Gravity.CENTER_HORIZONTAL);
        fb.setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10));
        fb.setBackground(Kit.stroke(Color.TRANSPARENT, th.ln, a.dp(1), a.dp(14)));
        TextView ft = Kit.text(a, "ملء الشاشة", 15.2f, th.ac);
        ft.setCompoundDrawablesRelativeWithIntrinsicBounds(new IconDrawable("maximize", th.ac, a.dp(18)), null, null, null);
        ft.setCompoundDrawablePadding(a.dp(6));
        fb.addView(ft);
        TextView fh = Kit.text(a, "يخفي كل الأزرار والأدوات. للرجوع اضغط مرتين على مكان فاضي.", 11.5f, th.mu);
        fh.setGravity(Gravity.CENTER);
        fb.addView(fh);
        fb.setOnClickListener(v -> { s.close(); a.ui.postDelayed(() -> a.setFull(true), 220); });
        Kit.press(fb);
        b.addView(fb, Kit.margins(Kit.mw(), a, 10, 0, 2));

        b.addView(Kit.switchRow(a, "ملء الشاشة حتى فتحة الكاميرا", "maximize", a.fillCut, v -> {
            a.fillCut = v;
            a.put("fillCut", v);
            a.applyCutout();
        }));
        b.addView(Kit.hint(a, "بيشيل المستطيل الأسود اللي جنب فتحة الكاميرا. لو حصل أي مشكلة في الشكل عطّله."));

        section(a, b, "camera", "مساحة الكاميرا", false);
        LinearLayout cam = new LinearLayout(a);
        cam.setOrientation(LinearLayout.VERTICAL);
        cam.setBackground(Kit.round(Kit.alpha(th.ac, .07f), a.dp(18)));
        cam.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(10));
        final LinearLayout camRg = new LinearLayout(a);
        final TextView cv = Kit.text(a, a.camDp + "px", 13.6f, th.mu);
        LinearLayout sw = Kit.switchRow(a, "مساحة الكاميرا (تنزيل الشريط لتحت)", "camera", a.camOn, v -> {
            a.camOn = v;
            a.put("camOn", v);
            a.applyCam(true);
            camRg.animate().alpha(v ? 1f : .45f).setDuration(200).start();
            for (int i = 0; i < camRg.getChildCount(); i++) camRg.getChildAt(i).setEnabled(v);
        });
        sw.setLayoutParams(Kit.margins(Kit.mw(), a, 4, 6, 8));
        cam.addView(sw);
        camRg.setOrientation(LinearLayout.HORIZONTAL);
        camRg.setGravity(Gravity.CENTER_VERTICAL);
        camRg.setPadding(a.dp(6), 0, a.dp(6), 0);
        SeekBar cs = Kit.slider(a, 0, 90, 2, a.camDp, v -> {
            a.camDp = (int) Math.round(v);
            cv.setText(a.camDp + "px");
            a.put("camPx", a.camDp);
            a.applyCam(false);
        });
        camRg.addView(cs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cv.setGravity(Gravity.CENTER);
        camRg.addView(cv, new LinearLayout.LayoutParams(a.dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        camRg.setAlpha(a.camOn ? 1f : .45f);
        cs.setEnabled(a.camOn);
        cam.addView(camRg, Kit.mw());
        b.addView(cam, Kit.mw());

        section(a, b, "smartphone", "إبقاء الشاشة منوّرة", false);
        final LinearLayout keep = Kit.switchRow(a, "إبقاء الشاشة منوّرة", "smartphone", a.keepOn, v -> { a.keepOn = v; a.put("keepOn", v); });
        final TextView keepH = Kit.hint(a, rangeText(a.keepA, a.keepB));
        b.addView(keep);
        b.addView(keepH);
        TextView keepOpt = Kit.addBtn(a, "تحديد من سطر لسطر", "settings");
        keepOpt.setOnClickListener(v -> keepSheet(a, () -> {
            keepH.setText(rangeText(a.keepA, a.keepB));
            ((Kit.Toggle) keep.getTag()).set(a.keepOn, true);
        }));
        b.addView(keepOpt);

        section(a, b, "move", "شكل الشاشة", false);
        final LinearLayout le = actionRow(a, "move", "تعديل شكل الشاشة", "انقل أو أخفِ أو لوّن أي زر أو شريط — اسحبه أو اضغط عليه مطوّلاً");
        le.setOnClickListener(v -> { s.close(); a.ui.postDelayed(() -> a.lay.enter(), 260); });
        b.addView(le);
    }

    // ---------------------------------------------------------------- page: look & font

    private static void pageLook(MainActivity a, Sheet s, LinearLayout b) {
        Themes.T th = a.th;
        section(a, b, "sun", "الثيم والألوان", true);
        themeGroup(a, b, null, new Themes.T[]{Themes.ALL[0]});
        ArrayList<Themes.T> day = new ArrayList<>(), night = new ArrayList<>();
        for (Themes.T t : Themes.ALL) { if ("day".equals(t.group)) day.add(t); else if ("night".equals(t.group)) night.add(t); }
        themeGroup(a, b, "sun", day.toArray(new Themes.T[0]));
        themeGroup(a, b, "moon", night.toArray(new Themes.T[0]));
        final boolean cuOn = !a.sp.getString(Themes.cuKey(a.themeId, Themes.resolve(a.themeId, th.dark)), "{}").equals("{}");
        LinearLayout cu = actionRow(a, "settings", "تخصيص ألوان «" + th.name + "»", cuOn ? "متعدّل — اضغط للتعديل أو الرجوع للأصل" : "درجة الخلفية، النص، الأزرار، الكلمة الحالية، شريط التتبع");
        cu.setOnClickListener(v -> colorsSheet(a));
        b.addView(cu);

        section(a, b, "type", "حجم الخط", false);
        final LinearLayout fl = Kit.label(a, "حجم الخط", Math.round(a.fs / 1.35f * 100) + "%");
        b.addView(fl);
        LinearLayout fr = new LinearLayout(a);
        fr.setOrientation(LinearLayout.HORIZONTAL);
        fr.setGravity(Gravity.CENTER_VERTICAL);
        fr.setPadding(a.dp(6), 0, a.dp(6), 0);
        ImageView small = new ImageView(a);
        small.setImageDrawable(new IconDrawable("type", th.ac));
        fr.addView(small, new LinearLayout.LayoutParams(a.dp(14), a.dp(14)));
        fr.addView(Kit.slider(a, .9, 2.2, .05, a.fs, v -> {
            a.setFs((float) v);
            Kit.labelValue(fl).setText(Math.round(a.fs / 1.35f * 100) + "%");
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView big = new ImageView(a);
        big.setImageDrawable(new IconDrawable("type", th.ac));
        fr.addView(big, new LinearLayout.LayoutParams(a.dp(22), a.dp(22)));
        b.addView(fr, Kit.mw());
        b.addView(Kit.switchRow(a, "توهّج النص في الأوضاع الداكنة", null, a.glow, v -> { a.setGlow(v); s.rebuild(); }));
    }

    // ---------------------------------------------------------------- page: memorising & privacy

    private static void pageMemo(MainActivity a, Sheet s, LinearLayout b) {
        section(a, b, "eye-off", "اختبار الحفظ", true);
        final LinearLayout memo = Kit.switchRow(a, "اختبار الحفظ", "eye-off", a.memoOn, v -> {
            a.memoOn = v;
            a.put("memoOn", v);
            a.revealed.clear();
            a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
        });
        final TextView memoH = Kit.hint(a, MEMO_MODES[a.memoMode] + " · " + rangeText(a.memoA, a.memoB));
        b.addView(memo);
        b.addView(memoH);
        TextView memoOpt = Kit.addBtn(a, "خيارات اختبار الحفظ (النمط · من سطر لسطر)", "settings");
        memoOpt.setOnClickListener(v -> memoSheet(a, () -> {
            memoH.setText(MEMO_MODES[a.memoMode] + " · " + rangeText(a.memoA, a.memoB));
            ((Kit.Toggle) memo.getTag()).set(a.memoOn, true);
        }));
        b.addView(memoOpt);

        section(a, b, "copy", "الخصوصية", false);
        b.addView(Kit.switchRow(a, "منع تحديد ونسخ النص", null, a.nosel, a::setNosel));
    }

    // ---------------------------------------------------------------- page: backup

    private static void pageBackup(MainActivity a, Sheet s, LinearLayout b) {
        Themes.T th = a.th;
        LinearLayout bk = new LinearLayout(a);
        bk.setOrientation(LinearLayout.VERTICAL);
        bk.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        bk.setBackground(Kit.stroke(Color.TRANSPARENT, th.ln, a.dp(1), a.dp(18)));
        LinearLayout br = new LinearLayout(a);
        br.setOrientation(LinearLayout.HORIZONTAL);
        TextView ex = Kit.addBtn(a, "حفظ ملف", "download");
        TextView im = Kit.addBtn(a, "استرجاع من ملف", "folder-open");
        LinearLayout.LayoutParams h1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        h1.setMarginEnd(a.dp(4));
        LinearLayout.LayoutParams h2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        h2.setMarginStart(a.dp(4));
        br.addView(ex, h1);
        br.addView(im, h2);
        bk.addView(br, Kit.margins(Kit.mw(), a, 8, 0, 6));
        bk.addView(Kit.text(a, "الملف فيه النقاط والثيم والتموّج والاستثناءات والتتبع والسرعات ومكان القراءة. ينفع تفتحه على جهاز تاني أو في ملف المتصفح.", 11.5f, th.mu));
        ex.setOnClickListener(v -> startBackup(a));
        im.setOnClickListener(v -> pickBackup(a));
        b.addView(bk, Kit.margins(Kit.mw(), a, 6, 0, 2));
    }

    // ---------------------------------------------------------------- theme colours (per theme)

    static final String[] TX_DARK = {"#ffffff", "#f4f4f4", "#e6e6e6", "#cfcfcf", "#e8e2d0", "#f1d6a3", "#eed796", "#cfe6ff", "#c4efd5", "#dccfff", "#f5d2cb", "#b8c4d6"};
    static final String[] TX_LIGHT = {"#000000", "#1b1b1b", "#2b2b2b", "#404040", "#3f3324", "#332b22", "#18283d", "#1d3a2c", "#2a2238", "#3a2328", "#4a3a1a", "#0b3d5c"};
    static final String[] AC_ALL = {"#3e91ff", "#6cb8ff", "#00bcd4", "#4fd49b", "#1f9d6a", "#8bc34a", "#e6b94d", "#ffb454", "#ff8f5a", "#ff6b6b", "#ff8f9e", "#c4506b", "#a68bff", "#7b5cc4", "#8b6b3d", "#9e9e9e"};
    static final String[] MK_ALL = {"#ff8a00", "#ffb347", "#ffd27a", "#ffe066", "#ff8f5a", "#ff5e7a", "#c0392b", "#e07b39", "#7ee081", "#4fd49b", "#6cb8ff", "#b388ff"};
    static final String[] HL_ALL = {"#ffe680", "#f3d58a", "#ffd9a0", "#ffd9de", "#e3d6ff", "#cfe4ff", "#c8efc0", "#b2ebf2", "#ffffff", "#ffb454", "#6cb8ff", "#4fd49b"};

    static org.json.JSONObject cuGet(MainActivity a) {
        try { return new org.json.JSONObject(a.sp.getString(Themes.cuKey(a.themeId, Themes.resolve(a.themeId, a.th.dark)), "{}")); }
        catch (Exception e) { return new org.json.JSONObject(); }
    }

    static void cuPut(MainActivity a, org.json.JSONObject o) {
        a.put(Themes.cuKey(a.themeId, Themes.resolve(a.themeId, a.th.dark)), o.toString());
        a.applyTheme();
    }

    /** One row of colour circles (+ "the theme's own" + a #hex field). */
    private static void swatchRow(MainActivity a, LinearLayout box, String title, String key, String[] cols, int cur, int orig) {
        box.addView(Kit.label(a, title, Themes.hex(cur)));
        Kit.Flow f = Kit.chips(a);
        final int sz = a.dp(34);
        final org.json.JSONObject o0 = cuGet(a);
        // the theme's own colour first
        TextView own = Kit.text(a, "الأصلي", 11.5f, a.th.tx);
        own.setGravity(Gravity.CENTER);
        own.setPadding(a.dp(10), 0, a.dp(10), 0);
        own.setBackground(Kit.stroke(orig, !o0.has(key) ? a.th.ac : a.th.ln, a.dp(!o0.has(key) ? 3 : 1), a.dp(17)));
        own.setTextColor(isLight(orig) ? 0xff000000 : 0xffffffff);
        own.setOnClickListener(v -> { org.json.JSONObject o = cuGet(a); o.remove(key); cuPut(a, o); });
        Kit.press(own);
        f.addView(own, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, sz));
        for (String cs : cols) {
            final int c = Themes.c(cs);
            View d = new View(a);
            boolean sel = o0.has(key) && (cur & 0xffffff) == (c & 0xffffff);
            d.setBackground(Kit.stroke(c, sel ? a.th.ac : 0x55888888, a.dp(sel ? 3 : 1), sz / 2));
            d.setOnClickListener(v -> { try { org.json.JSONObject o = cuGet(a); o.put(key, cs); cuPut(a, o); } catch (Exception ignored) { } });
            Kit.press(d);
            f.addView(d, new ViewGroup.LayoutParams(sz, sz));
        }
        final EditText hx = Kit.field(a, "#RRGGBB", false);
        hx.setText(o0.has(key) ? Themes.hex(cur) : "");
        hx.setTextDirection(View.TEXT_DIRECTION_LTR);
        hx.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        hx.setOnEditorActionListener((v, id, e) -> {
            String t = hx.getText().toString().trim();
            int c = Themes.parse(t, 0x01000000);
            if (c == 0x01000000) { a.toast("اكتب اللون كده: #ff8800"); return true; }
            try { org.json.JSONObject o = cuGet(a); o.put(key, Themes.hex(c)); cuPut(a, o); } catch (Exception ignored) { }
            return false;
        });
        f.addView(hx, new ViewGroup.LayoutParams(a.dp(118), sz));
        box.addView(f);
    }

    static boolean isLight(int c) { return (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 150; }

    /** Live preview of the colour sheet (repainted while a slider moves, without rebuilding anything). */
    static final class Pv { LinearLayout box; TextView l1, l2, l3, btn; View cardV; }

    static void paintPv(MainActivity a, Pv v, Themes.T t) {
        if (v == null || v.box == null) return;
        v.box.setBackground(Kit.stroke(t.bg, t.ln, a.dp(1), a.dp(18)));
        v.cardV.setBackground(Kit.round(t.card, a.dp(12)));
        android.text.SpannableString ss = new android.text.SpannableString("سطرٌ يُقرأ الآن");
        ss.setSpan(new android.text.style.BackgroundColorSpan(t.hl), 5, 10, 0);
        ss.setSpan(new android.text.style.ForegroundColorSpan(t.mk), 5, 10, 0);
        v.l1.setText(ss);
        v.l1.setTextColor(t.tx);
        v.l1.setBackground(Kit.round(Kit.mix(t.card, t.bd, t.ba), a.dp(10)));
        v.l2.setTextColor(t.tx);
        v.l3.setTextColor(t.mu);
        v.btn.setTextColor(t.on);
        v.btn.setBackground(Kit.round(t.ac, a.dp(14)));
    }

    /** Slider: the preview follows the finger live; saved (app re-coloured) when the finger is lifted. */
    private static void cuSlider(MainActivity a, LinearLayout box, Pv pv, String title, String key, int def, String lo, String hi) {
        final org.json.JSONObject o0 = cuGet(a);
        final int v0 = o0.has(key) ? o0.optInt(key, def) : def;
        final LinearLayout lab = Kit.label(a, title, o0.has(key) ? v0 + "%" : "الأصلي");
        box.addView(lab);
        final SeekBar sb = new SeekBar(a);
        sb.setMax(100);
        sb.setProgress(v0);
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(a.th.ac));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(a.th.ac));
        sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(a.th.ln));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                if (!user) return;
                Kit.labelValue(lab).setText(p + "%");
                try { org.json.JSONObject o = cuGet(a); o.put(key, p); paintPv(a, pv, Themes.custom(Themes.resolve(a.themeId, a.th.dark), o.toString())); } catch (Exception ignored) { }
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) {
                try { org.json.JSONObject o = cuGet(a); o.put(key, b.getProgress()); cuPut(a, o); } catch (Exception ignored) { }
            }
        });
        box.addView(sb, Kit.mw());
        box.addView(hints(a, lo, hi));
    }

    private static TextView section(MainActivity a, String t) {
        TextView k = Kit.text(a, t, 15.5f, a.th.ac);
        k.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        k.setPadding(0, a.dp(16), 0, a.dp(2));
        return k;
    }

    static void colorsSheet(MainActivity a) {
        new Sheet(a, "ألوان الثيم", "settings", (s, b) -> {
            final Themes.T t = a.th, o = Themes.resolve(a.themeId, t.dark);
            final org.json.JSONObject cur = cuGet(a);
            // ---- preview
            final Pv pv = new Pv();
            pv.box = new LinearLayout(a);
            pv.box.setOrientation(LinearLayout.VERTICAL);
            pv.box.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12));
            pv.cardV = new LinearLayout(a);
            LinearLayout card = (LinearLayout) pv.cardV;
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10));
            pv.l1 = Kit.text(a, "سطرٌ يُقرأ الآن", 19f, t.tx);
            pv.l1.setGravity(Gravity.CENTER);
            pv.l1.setPadding(0, a.dp(6), 0, a.dp(6));
            card.addView(pv.l1, Kit.mw());
            pv.l2 = Kit.text(a, "والسطر اللي بعده بلون النص", 17f, t.tx);
            pv.l2.setGravity(Gravity.CENTER);
            pv.l2.setPadding(0, a.dp(8), 0, a.dp(4));
            card.addView(pv.l2, Kit.mw());
            pv.box.addView(card, Kit.mw());
            pv.l3 = Kit.text(a, "نص ثانوي", 13f, t.mu);
            pv.l3.setGravity(Gravity.CENTER);
            pv.l3.setPadding(0, a.dp(8), 0, 0);
            pv.box.addView(pv.l3, Kit.mw());
            pv.btn = Kit.smallBtn(a, "زر بلون التمييز");
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.gravity = Gravity.CENTER_HORIZONTAL;
            bl.topMargin = a.dp(8);
            pv.box.addView(pv.btn, bl);
            paintPv(a, pv, t);
            b.addView(pv.box, Kit.mw());

            // ---- background
            b.addView(section(a, "الخلفية"));
            if (t.dark) {
                final boolean amoled = cur.optInt("bg", -1) == 0 && cur.optInt("cd", -1) == 0;
                LinearLayout am = Kit.switchRow(a, "أسود حقيقي (AMOLED)", "moon", amoled, on -> {
                    try { org.json.JSONObject x = cuGet(a); if (on) { x.put("bg", 0); x.put("cd", 0); } else { x.remove("bg"); x.remove("cd"); } cuPut(a, x); } catch (Exception ignored) { }
                });
                b.addView(am);
                b.addView(Kit.hint(a, "الخلفية والبطاقات والقوايم أسود 100% — مش رصاصي، وبيوفّر بطارية."));
            }
            cuSlider(a, b, pv, t.dark ? "درجة الخلفية" : "درجة الخلفية", "bg", 0, t.dark ? "أسود حقيقي" : "أبيض ناصع", t.dark ? "رمادي غامق" : "ورقي");
            cuSlider(a, b, pv, "تمييز البطاقات عن الخلفية", "cd", t.dark ? 40 : 60, "زي الخلفية بالظبط", "واضحة");

            // ---- colours
            b.addView(section(a, "الألوان"));
            swatchRow(a, b, "لون النص", "tx", t.dark ? TX_DARK : TX_LIGHT, t.tx, o.tx);
            swatchRow(a, b, "لون الأزرار والتمييز", "ac", AC_ALL, t.ac, o.ac);
            swatchRow(a, b, "لون الكلمة الحالية", "mk", MK_ALL, t.mk, o.mk);

            // ---- the word box (current word)
            b.addView(section(a, "مربع الكلمة الحالية"));
            swatchRow(a, b, "لونه", "hl", HL_ALL, t.hl, o.hl);
            cuSlider(a, b, pv, "قوته", "hs", 50, "خفيف", "واضح");

            // ---- the big band on the whole line: follows the box, or has its own colour
            b.addView(section(a, "الشريط الكبير على السطر كله"));
            final boolean sep = cur.optInt("bf", 1) == 0;
            b.addView(Kit.switchRow(a, "لون الشريط مستقل عن المربع", "approx", sep, on -> {
                try {
                    org.json.JSONObject x = cuGet(a);
                    if (on) { x.put("bf", 0); if (!x.has("bc")) x.put("bc", Themes.hex(t.hl)); }
                    else { x.remove("bf"); x.remove("bc"); x.remove("bs"); }
                    cuPut(a, x);
                } catch (Exception ignored) { }
            }));
            b.addView(Kit.hint(a, sep ? "الشريط له لون وقوة لوحده، ومربع الكلمة ليه لونه فوق." : "الشريط تابع للمربع (نفس اللون). شغّل الزر ده عشان تتحكم فيه لوحده."));
            if (sep) {
                swatchRow(a, b, "لون الشريط", "bc", HL_ALL, t.bd, o.hl);
                cuSlider(a, b, pv, "قوة الشريط", "bs", 50, "شفاف", "غامق");
            }
            cuSlider(a, b, pv, "سُمك الشريط (يزيد حواليه)", "bpp", 0, "زي حجم السطر", "أعرض");

            TextView rs = Kit.addBtn(a, "رجوع لألوان الثيم الأصلية", "x");
            rs.setOnClickListener(v -> { a.put(Themes.cuKey(a.themeId, o), "{}"); a.applyTheme(); a.toast("رجعت الألوان الأصلية"); });
            b.addView(rs, Kit.margins(Kit.mw(), a, 16, 0, 0));
            b.addView(Kit.hint(a, "المعاينة فوق بتتغيّر وانت بتحرّك، والتطبيق كله بيتلوّن لما تشيل صباعك. التعديل لثيم «" + t.name + "» بس — كل ثيم ليه ألوانه. «الأصلي» في أي صف بيرجّع اللون ده لوحده."));
        }).show();
    }

    private static void themeGroup(MainActivity a, LinearLayout b, String icon, Themes.T[] list) {
        if (icon != null) {
            TextView h = Kit.text(a, "sun".equals(icon) ? "ثيمات نهارية" : "ثيمات ليلية", 13.1f, a.th.mu);
            h.setCompoundDrawablesRelativeWithIntrinsicBounds(new IconDrawable(icon, a.th.mu, a.dp(15)), null, null, null);
            h.setCompoundDrawablePadding(a.dp(6));
            b.addView(h, Kit.margins(Kit.mw(), a, 10, 6, 2));
        }
        LinearLayout row = null;
        for (int i = 0; i < list.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                b.addView(row, Kit.mw());
            }
            row.addView(themeCard(a, list[i]), cellLp(a));
        }
        if (row != null && list.length % 3 != 0) for (int k = list.length % 3; k < 3; k++) row.addView(new View(a), cellLp(a));
    }

    private static LinearLayout.LayoutParams cellLp(MainActivity a) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        return lp;
    }

    /** The diagonal light/dark preview of the "auto" theme. */
    static final class Split extends Drawable {
        final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float rad;
        final Path clip = new Path(), dark = new Path();

        Split(float rad) { this.rad = rad; }

        @Override
        public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            clip.reset();
            clip.addRoundRect(new RectF(b), rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            pt.setColor(0xfff6f6f6);
            c.drawRect(b, pt);
            dark.reset();
            dark.moveTo(b.left + b.width() * .62f, b.top);
            dark.lineTo(b.right, b.top);
            dark.lineTo(b.right, b.bottom);
            dark.lineTo(b.left + b.width() * .38f, b.bottom);
            dark.close();
            pt.setColor(0xff000000);
            c.drawPath(dark, pt);
            c.restore();
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private static View themeCard(MainActivity a, Themes.T t) {
        boolean sel = t.id.equals(a.themeId);
        FrameLayout f = new FrameLayout(a);
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6));
        TextView pv = Kit.text(a, "أبجد", 20f, "auto".equals(t.id) ? 0xff888888 : t.tx);
        pv.setGravity(Gravity.CENTER);
        if ("auto".equals(t.id)) pv.setBackground(new Split(a.dp(11)));
        else pv.setBackground(Kit.stroke(t.bg, 0x44888888, Math.max(1, a.dp(1)), a.dp(11)));
        if (t.dark && a.glow) pv.setShadowLayer(a.dp(6), 0, 0, Kit.alpha(t.tx, .4f));
        c.addView(pv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(54)));
        TextView nm = Kit.text(a, t.name, 13.1f, a.th.tx);
        nm.setGravity(Gravity.CENTER);
        nm.setPadding(0, a.dp(6), 0, 0);
        c.addView(nm, Kit.mw());
        f.addView(c);
        f.setBackground(Kit.stroke(Color.TRANSPARENT, sel ? a.th.ac : a.th.ln, Math.round(1.5f * a.getResources().getDisplayMetrics().density), a.dp(16)));
        if (sel) {
            ImageView ck = new ImageView(a);
            ck.setImageDrawable(new IconDrawable("check", a.th.on));
            ck.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
            ck.setBackground(Kit.round(a.th.ac, a.dp(10)));
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(a.dp(20), a.dp(20), Gravity.TOP | Gravity.START);
            cl.setMargins(a.dp(10), a.dp(10), a.dp(10), 0);
            f.addView(ck, cl);
            ck.setScaleX(.4f);
            ck.setScaleY(.4f);
            ck.animate().scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(new android.view.animation.OvershootInterpolator(2.4f)).start();
        }
        f.setOnClickListener(v -> {
            int[] l = new int[2], r = new int[2];
            v.getLocationOnScreen(l);
            a.root.getLocationOnScreen(r);
            a.setThemeId(t.id, l[0] - r[0] + v.getWidth() / 2f, l[1] - r[1] + v.getHeight() / 2f);
        });
        Kit.press(f);
        return f;
    }

    // ---------------------------------------------------------------- waving UI (web zUi)

    static String gapTxt(double v) {
        if (Math.abs(v) < 1e-9) return "طبيعي";
        return (v > 0 ? "أكبر +" : "أصغر ") + String.format(Locale.US, "%.2f", Math.abs(v));
    }

    private static void zUi(MainActivity a, Sheet s, LinearLayout box) {
        final Wave Z = a.Z;
        final int nv = a.p.verses.length;
        box.addView(Kit.switchRow(a, "تفعيل التموّج على الأسطر", null, Z.on, v -> { Z.on = v; a.applyZ(true); }));
        box.addView(Kit.label(a, "النقاط (كل نقطة تبدأ موجة جديدة)", nv + " سطر"));
        final LinearLayout segs = new LinearLayout(a);
        segs.setOrientation(LinearLayout.VERTICAL);
        LayoutTransition lt = new LayoutTransition();
        lt.enableTransitionType(LayoutTransition.CHANGING);
        segs.setLayoutTransition(lt);
        box.addView(segs, Kit.mw());
        for (Wave.Seg g : Z.segs) segs.addView(segView(a, segs, g));
        TextView add = Kit.addBtn(a, "+ إضافة نقطة من السطر الظاهر", null);
        add.setOnClickListener(v -> {
            Wave.Seg g = new Wave.Seg();
            g.a = a.visOrd();
            Z.segs.add(g);
            a.applyZ(true);
            segs.addView(segView(a, segs, g));
        });
        box.addView(add);

        final LinearLayout exl = Kit.label(a, "كلمات تتجاهل سطورها في التبديل", Z.ex.isEmpty() ? "" : Z.ex.size() + " كلمة");
        box.addView(exl);
        TextView gb = Kit.addBtn(a, "إعدادات عامة لكل الكلمات (مساحة فوق وتحت)", "settings");
        gb.setOnClickListener(v -> globalPop(a, s));
        box.addView(gb);
        LinearLayout xr = new LinearLayout(a);
        xr.setOrientation(LinearLayout.HORIZONTAL);
        xr.setGravity(Gravity.CENTER_VERTICAL);
        final EditText xi = Kit.field(a, "اكتب كلمة أو رمز (مثلاً [ ) واضغط إضافة", false);
        xr.addView(xi, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView xb = Kit.smallBtn(a, "إضافة");
        LinearLayout.LayoutParams xbl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        xbl.setMarginStart(a.dp(6));
        xr.addView(xb, xbl);
        box.addView(xr, Kit.margins(Kit.mw(), a, 8, 0, 0));
        final Kit.Flow chips = Kit.chips(a);
        chips.setLayoutTransition(new LayoutTransition());
        box.addView(chips);
        final Runnable[] drawEx = new Runnable[1];
        drawEx[0] = () -> {
            chips.removeAllViews();
            for (final Wave.Ex o : new ArrayList<>(Z.ex)) chips.addView(chipFor(a, s, chips, exl, o),
                    new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Kit.labelValue(exl).setText(Z.ex.isEmpty() ? "" : Z.ex.size() + " كلمة");
        };
        drawEx[0].run();
        Runnable addEx = () -> {
            String t = xi.getText().toString().trim();
            if (t.isEmpty()) return;
            boolean dup = false;
            for (Wave.Ex o : Z.ex) if (o.t.equals(t)) { dup = true; break; }
            xi.setText("");
            if (dup) return;
            Wave.Ex o = new Wave.Ex();
            o.t = t;
            Z.ex.add(o);
            a.applyZ(true);
            chips.addView(chipFor(a, s, chips, exl, o), new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            Kit.labelValue(exl).setText(Z.ex.size() + " كلمة");
        };
        xb.setOnClickListener(v -> addEx.run());
        xi.setOnEditorActionListener((v, id, e) -> { addEx.run(); return true; });

        final LinearLayout ol = Kit.label(a, "البعد بين اليمين والشمال (0 = متقاربين)", Z.off + "%");
        box.addView(ol);
        final SeekBar os = Kit.slider(a, 0, 100, 1, Z.off, v -> {
            Z.off = (int) Math.round(v);
            Kit.labelValue(ol).setText(Z.off + "%");
            a.applyZ(false);
        });
        box.addView(sliderRow(a, os, () -> {
            Z.off = 80;
            Kit.setSlider(os, 0, 1, 80);
            Kit.labelValue(ol).setText("80%");
            a.applyZ(true);
        }));
        final LinearLayout gl = Kit.label(a, "المسافة بين السطر واللي تحته", gapTxt(Z.gap));
        box.addView(gl);
        final SeekBar gs = Kit.slider(a, -.5, 1.2, .05, Z.gap, v -> {
            Z.gap = Math.round(v * 100) / 100.0;
            Kit.labelValue(gl).setText(gapTxt(Z.gap));
            a.applyZ(false);
        });
        box.addView(sliderRow(a, gs, () -> {
            Z.gap = 0;
            Kit.setSlider(gs, -.5, .05, 0);
            Kit.labelValue(gl).setText(gapTxt(0));
            a.applyZ(true);
        }));
    }

    private static LinearLayout sliderRow(MainActivity a, SeekBar s, Runnable reset) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(a.dp(6), 0, a.dp(6), 0);
        r.addView(s, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView b = Kit.smallBtn(a, "طبيعي");
        b.setOnClickListener(v -> reset.run());
        r.addView(b);
        return r;
    }

    private static View segView(MainActivity a, LinearLayout parent, Wave.Seg g) {
        final LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8));
        box.setBackground(Kit.stroke(Color.TRANSPARENT, a.th.ln, a.dp(1), a.dp(16)));
        final int nv = a.p.verses.length;
        LinearLayout rr = Kit.rangeRow(a, g.a, g.b, "للآخر", (x, y) -> {
            g.a = Math.max(1, Math.min(nv, x <= 0 ? 1 : x));
            g.b = y > 0 ? Math.min(y, nv) : 0;
            a.applyZ(true);
        });
        rr.addView(Kit.iconBtn(a, "trash", a.th.ac, v -> {
            if (a.Z.segs.size() > 1) {
                a.Z.segs.remove(g);
                a.applyZ(true);
                parent.removeView(box);
            } else a.toast("لازم تفضل نقطة واحدة على الأقل");
        }));
        box.addView(rr, Kit.mw());
        LinearLayout r2 = new LinearLayout(a);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        r2.addView(Kit.text(a, "أول سطر على", 14.4f, a.th.tx));
        Kit.Seg sg = Kit.seg(a, new String[]{"اليمين", "الشمال"}, g.s == 'l' ? 1 : 0, false, k -> { g.s = k == 1 ? 'l' : 'r'; a.applyZ(true); });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(a.dp(170), ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.setMarginStart(a.dp(8));
        r2.addView(sg, sl);
        box.addView(r2, Kit.margins(Kit.mw(), a, 4, 0, 0));
        LinearLayout.LayoutParams lp = Kit.mw();
        lp.bottomMargin = a.dp(8);
        box.setLayoutParams(lp);
        return box;
    }

    private static View chipFor(MainActivity a, Sheet s, Kit.Flow chips, LinearLayout exl, Wave.Ex o) {
        String note = (o.u != null || o.d != null) ? (o.u == null ? "عام" : String.valueOf(o.u)) + "↑ " + (o.d == null ? "عام" : String.valueOf(o.d)) + "↓" : null;
        final LinearLayout[] holder = new LinearLayout[1];
        holder[0] = Kit.chip(a, o.t, note, () -> {
            a.Z.ex.remove(o);
            a.applyZ(true);
            chips.removeView(holder[0]);
            Kit.labelValue(exl).setText(a.Z.ex.isEmpty() ? "" : a.Z.ex.size() + " كلمة");
        });
        holder[0].setOnLongClickListener(v -> { Kit.haptic(v); wordPop(a, o, s); return true; });
        return holder[0];
    }

    static void wordPop(MainActivity a, Wave.Ex o, Sheet parent) {
        Sheet w = new Sheet(a, "إعدادات: " + o.t, "settings", (s, b) -> {
            TextView n = Kit.text(a, "سطر فاضي = مساحة بدون كلام. فوق وتحت مستقلين: تقدر تحط مساحة في جهة وتسيب التانية.", 14f, a.th.mu);
            n.setGravity(Gravity.CENTER);
            n.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(12));
            b.addView(n);
            b.addView(Kit.stepper(a, "مساحة فوق السطر", 0, 6, () -> o.u == null ? a.Z.gu : o.u,
                    v -> (o.u == null ? "عام · " : "") + v, v -> { o.u = v; a.applyZ(true); }));
            b.addView(Kit.stepper(a, "مساحة تحت السطر", 0, 6, () -> o.d == null ? a.Z.gd : o.d,
                    v -> (o.d == null ? "عام · " : "") + v, v -> { o.d = v; a.applyZ(true); }));
            TextView rs = Kit.addBtn(a, "استخدم الإعداد العام", null);
            rs.setOnClickListener(v -> { o.u = null; o.d = null; a.applyZ(true); s.close(); });
            b.addView(rs);
            TextView ln = Kit.addBtn(a, "السطور اللي فيها الكلمة دي (" + linesOf(a, o).size() + ")", "book-open");
            ln.setOnClickListener(v -> exLines(a, o));
            b.addView(ln, Kit.margins(Kit.mw(), a, 8, 0, 2));
        });
        w.onClosed = parent::rebuild;
        w.show();
    }

    static void globalPop(MainActivity a, Sheet parent) {
        Sheet w = new Sheet(a, "إعدادات عامة لكل الكلمات", "settings", (s, b) -> {
            TextView n = Kit.text(a, "القيم دي بتنطبق على أي كلمة ما ليهاش إعداد خاص بيها.", 14f, a.th.mu);
            n.setGravity(Gravity.CENTER);
            n.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(12));
            b.addView(n);
            b.addView(Kit.stepper(a, "مساحة فوق السطر", 0, 6, () -> a.Z.gu, String::valueOf, v -> { a.Z.gu = v; a.applyZ(true); }));
            b.addView(Kit.stepper(a, "مساحة تحت السطر", 0, 6, () -> a.Z.gd, String::valueOf, v -> { a.Z.gd = v; a.applyZ(true); }));
            TextView ap = Kit.addBtn(a, "تطبيق على كل الكلمات (يمسح الإعدادات الخاصة)", null);
            ap.setOnClickListener(v -> {
                for (Wave.Ex o : a.Z.ex) { o.u = null; o.d = null; }
                a.applyZ(true);
                a.toast("اتطبّق على كل الكلمات");
            });
            b.addView(ap);
        });
        w.onClosed = parent::rebuild;
        w.show();
    }

    // ================================================================== line panel (swipe on a line)

    private static String sideTxt(char s) { return s == 'r' ? "اليمين" : s == 'l' ? "الشمال" : "—"; }

    private static TextView lb(MainActivity a, String t) {
        TextView v = Kit.text(a, t, 13.1f, a.th.mu);
        v.setLayoutParams(Kit.margins(Kit.mw(), a, 12, 6, 0));
        return v;
    }

    static void linePanel(MainActivity a, int i) {
        if (i < 0 || a.p.words[i] == null) return;
        final int ord = a.ordOf[i], nv = a.p.verses.length;
        a.deco.setPick(i);
        Sheet sh = new Sheet(a, "سطر " + ord, "book-open", (s, b) -> {
            Wave Z = a.Z;
            Wave.Ov o = Z.ln.get(i);
            ArrayList<Wave.Ex> mt = Z.exMatch(a.p, a.nkw, i);
            char side = Z.side != null && i < Z.side.length ? Z.side[i] : 0;
            String ac = hex(a.th.ac), st;
            if (!Z.on) st = "التموّج مقفول (فعّله من الإعدادات)";
            else if (o != null && "ex".equals(o.m)) st = "مستثنى يدويًا من التبديل";
            else if (o != null && "in".equals(o.m)) st = "داخل التبديل (إجباري) — " + sideTxt(side);
            else if (!mt.isEmpty()) {
                StringBuilder w = new StringBuilder();
                for (int k = 0; k < mt.size(); k++) { if (k > 0) w.append("، "); w.append(Html.escapeHtml(mt.get(k).t)); }
                st = "مستثنى بسبب كلمة: <b><font color='" + ac + "'>" + w + "</font></b>";
            } else if (side != 0) st = "داخل التبديل — على <b><font color='" + ac + "'>" + sideTxt(side) + "</font></b>";
            else st = "خارج نطاق النقاط (مش داخل أي موجة)";
            TextView inf = Kit.text(a, "", 14.7f, a.th.tx);
            inf.setText(Html.fromHtml("رقم السطر: <b><font color='" + ac + "'>" + ord + "</font></b> من " + nv
                    + " <font color='" + hex(a.th.mu) + "'>(سطر الملف " + (i + 1) + ")</font><br>الحالة: " + st, Html.FROM_HTML_MODE_LEGACY));
            inf.setLineSpacing(0, 1.35f);
            inf.setBackground(Kit.round(Kit.alpha(a.th.ac, .08f), a.dp(16)));
            inf.setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(10));
            inf.setLayoutParams(Kit.margins(Kit.mw(), a, 2, 0, 8));
            b.addView(inf);
            TextView sn = Kit.text(a, snippet(a, i), 13.6f, a.th.mu);
            sn.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(8));
            b.addView(sn);
            TextView edt = Kit.addBtn(a, "تعديل النص (ومحاذاته على الصوت)", "type");
            edt.setOnClickListener(v -> { s.close(); Edits.editSheet(a, i); });
            b.addView(edt);

            final Runnable chg = () -> {
                Wave.Ov x = Z.ln.get(i);
                if (x != null && x.m == null && x.s == null && x.u == null && x.d == null) Z.ln.remove(i);
                a.applyZ(true);
                a.ui.postDelayed(s::rebuild, 300);
            };
            b.addView(lb(a, "التبديل يمين/شمال"));
            int m = o == null || o.m == null ? 0 : "ex".equals(o.m) ? 1 : 2;
            b.addView(Kit.seg(a, new String[]{"تلقائي", "مستثنى", "داخل إجباري"}, m, false, k -> {
                Wave.Ov x = ov(Z, i);
                x.m = k == 0 ? null : k == 1 ? "ex" : "in";
                chg.run();
            }));
            b.addView(lb(a, "الجهة (للسطور الداخلة في التبديل)"));
            int sd = o == null || o.s == null ? 0 : o.s == 'r' ? 1 : 2;
            b.addView(Kit.seg(a, new String[]{"تلقائي", "يمين", "شمال"}, sd, false, k -> {
                Wave.Ov x = ov(Z, i);
                x.s = k == 0 ? null : k == 1 ? 'r' : 'l';
                chg.run();
            }));
            final int pu = Z.pu != null ? Z.pu[i] : 0, pd = Z.pd != null ? Z.pd[i] : 0;
            b.addView(Kit.stepper(a, "مساحة فوق السطر", 0, 6, () -> { Wave.Ov x = Z.ln.get(i); return x == null || x.u == null ? pu : x.u; },
                    v -> { Wave.Ov x = Z.ln.get(i); return (x == null || x.u == null ? "تلقائي · " : "") + v; },
                    v -> { ov(Z, i).u = v; a.applyZ(true); }));
            b.addView(Kit.stepper(a, "مساحة تحت السطر", 0, 6, () -> { Wave.Ov x = Z.ln.get(i); return x == null || x.d == null ? pd : x.d; },
                    v -> { Wave.Ov x = Z.ln.get(i); return (x == null || x.d == null ? "تلقائي · " : "") + v; },
                    v -> { ov(Z, i).d = v; a.applyZ(true); }));
            if (!mt.isEmpty()) {
                b.addView(lb(a, "كلمات الاستثناء في السطر ده (× لحذف الكلمة من كل الملف)"));
                Kit.Flow ch = Kit.chips(a);
                for (final Wave.Ex x : mt) {
                    ch.addView(Kit.chip(a, x.t, null, () -> { Z.ex.remove(x); chg.run(); }),
                            new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
                b.addView(ch);
            }
            b.addView(lb(a, "نسخ"));
            b.addView(Kit.seg(a, new String[]{"الشطر ده", "مع اللي بعده", "مع اللي قبله"}, -1, true, k -> {
                String t = a.p.lineText(i);
                int n2 = neighbour(a, i, k == 1 ? 1 : -1);
                if (k == 1 && n2 >= 0) t = t + "\n" + a.p.lineText(n2);
                else if (k == 2 && n2 >= 0) t = a.p.lineText(n2) + "\n" + t;
                copy(a, t);
            }));
            b.addView(lb(a, "مشاركة كصورة"));
            b.addView(Kit.seg(a, new String[]{"الشطر ده", "البيت كامل"}, -1, true, k -> {
                if (k == 0) shareImage(a, new int[]{i});
                else {
                    int o2 = a.ordOf[i], first = o2 - ((o2 - 1) % 2);
                    int l1 = a.p.verses[first - 1], l2 = first < nv ? a.p.verses[first] : -1;
                    shareImage(a, l2 >= 0 ? new int[]{l1, l2} : new int[]{l1});
                }
            }));
            TextView rp = Kit.addBtn(a, "كرّر السطر ده", "repeat");
            rp.setOnClickListener(v -> { s.close(); startRepeat(a, i); });
            b.addView(rp, Kit.margins(Kit.mw(), a, 12, 0, 2));
            TextView rs = Kit.addBtn(a, "رجّع السطر ده للوضع التلقائي", null);
            rs.setOnClickListener(v -> { Z.ln.remove(i); a.applyZ(true); a.ui.postDelayed(s::rebuild, 300); });
            b.addView(rs, Kit.margins(Kit.mw(), a, 6, 0, 2));
        });
        sh.onClosed = () -> a.deco.setPick(-1);
        sh.show();
    }

    private static Wave.Ov ov(Wave z, int i) {
        Wave.Ov o = z.ln.get(i);
        if (o == null) { o = new Wave.Ov(); z.ln.put(i, o); }
        return o;
    }

    private static int neighbour(MainActivity a, int i, int d) {
        int k = a.ordOf[i] - 1 + d;
        return k >= 0 && k < a.p.verses.length ? a.p.verses[k] : -1;
    }

    static void copy(MainActivity a, String t) {
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("poem", t));
            a.toast("اتنسخ");
        } catch (Exception e) {
            a.toast("ماقدرتش أنسخ");
        }
    }

    /** Render the verse as a picture in the current theme and open the share sheet. */
    static void shareImage(MainActivity a, int[] lines) {
        try {
            Themes.T th = a.th;
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < lines.length; k++) { if (k > 0) sb.append('\n'); sb.append(a.p.lineText(lines[k])); }
            int W = 1080, pad = 110, inner = W - pad * 2;
            TextPaint vp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            vp.setColor(th.tx);
            vp.setTextSize(62);
            if (th.dark && a.glow) vp.setShadowLayer(28, 0, 0, Kit.alpha(th.tx, .35f));
            StaticLayout vl = StaticLayout.Builder.obtain(sb, 0, sb.length(), vp, inner)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 1.7f)
                    .setTextDirection(a.p.rtl ? TextDirectionHeuristics.RTL : TextDirectionHeuristics.LTR).build();
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(th.mu);
            tp.setTextSize(36);
            String title = a.p.title == null ? "" : a.p.title;
            StaticLayout tl = StaticLayout.Builder.obtain(title, 0, title.length(), tp, inner)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
            int H = pad + tl.getHeight() + 70 + vl.getHeight() + pad;
            Bitmap bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            c.drawColor(th.bg);
            Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
            card.setColor(th.card);
            c.drawRoundRect(new RectF(40, 40, W - 40, H - 40), 56, 56, card);
            Paint acc = new Paint(Paint.ANTI_ALIAS_FLAG);
            acc.setColor(th.ac);
            c.drawRoundRect(new RectF(W / 2f - 60, pad + tl.getHeight() + 28, W / 2f + 60, pad + tl.getHeight() + 36), 4, 4, acc);
            c.save();
            c.translate(pad, pad);
            tl.draw(c);
            c.translate(0, tl.getHeight() + 70);
            vl.draw(c);
            c.restore();
            File dir = new File(a.getCacheDir(), "share");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File f = new File(dir, "verse.png");
            try (FileOutputStream out = new FileOutputStream(f)) { bm.compress(Bitmap.CompressFormat.PNG, 100, out); }
            bm.recycle();
            Uri u = FileProvider.getUriForFile(a, a.getPackageName() + ".files", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.putExtra(Intent.EXTRA_TEXT, sb.toString());
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(Intent.createChooser(i, "مشاركة"));
        } catch (Exception e) {
            a.toast("ماقدرتش أعمل الصورة");
        }
    }

    // ================================================================== speed / keep awake / memorising

    private static String spVal(float v) { return Math.abs(v - 1f) < .001f ? "عادية (×1)" : "×" + Text.num(v); }

    private interface FSet { void set(float v); }

    private static void speedBlock(MainActivity a, LinearLayout b, String title, float val, FSet set) {
        final LinearLayout l = Kit.label(a, title, spVal(val));
        ((TextView) l.getChildAt(0)).setTextColor(a.th.tx);
        ((TextView) l.getChildAt(0)).setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.2f);
        b.addView(l);
        b.addView(Kit.slider(a, .25, 3, .05, val, v -> { set.set((float) v); Kit.labelValue(l).setText(spVal((float) v)); }), Kit.mw());
        b.addView(hints(a, "أبطأ", "أسرع"), Kit.mw());
    }

    /** Options of the floating window (also reachable as its own sheet). */
    static void pipSheet(MainActivity a) {
        new Sheet(a, "النافذة العائمة", "pip", (s, b) -> pipBody(a, s, b)).show();
    }

    /** The floating window's options: lines shown, no limit, font relative to the window, reset. Shown on the settings page. */
    static void pipBody(MainActivity a, Sheet s, LinearLayout b) {
        TextView n = Kit.text(a, "لو السطر اللي بيتقرا ليه جهة (يمين/شمال): بيظهر اليمين فوق واليسار تحت، والباقي حسب العدد اللي تحدده. لو مالوش جهة: بتظهر القصيدة عادي من غير حد.", 13.2f, a.th.mu);
        n.setPadding(a.dp(6), a.dp(8), a.dp(6), a.dp(6));
        b.addView(n);
        b.addView(Kit.stepper(a, "عدد السطور (٢ = البيتين بس)", 2, 12, () -> a.pipLines, x -> Text.num(x), x -> {
            a.pipLines = x;
            a.put("pipLines", x);
            if (a.pip != null && a.pip.in) a.pip.update(true);
        }));
        b.addView(Kit.switchRow(a, "كل السطور من غير حد", null, a.pipAll, v -> {
            a.pipAll = v;
            a.put("pipAll", v);
            if (a.pip != null && a.pip.in) a.pip.update(true);
        }));
        b.addView(Kit.hint(a, "لما تفتحه، عدد السطور اللي فوق مابيفرقش: بتتعرض كل السطور اللي تكفي في النافذة."));
        final LinearLayout pfRow = Kit.label(a, "حجم الخط بالنسبة للنافذة", a.pipFill + "%");
        b.addView(pfRow, Kit.margins(Kit.mw(), a, 8, 0, 0));
        b.addView(Kit.slider(a, 30, 100, 5, a.pipFill, v -> {
            a.pipFill = (int) Math.round(v);
            a.put("pipFill", a.pipFill);
            Kit.labelValue(pfRow).setText(a.pipFill + "%");
            if (a.pip != null && a.pip.in) a.pip.update(true);
        }), Kit.mw());
        b.addView(Kit.hint(a, "الخط بيتناسب مع حجم النافذة: لما تكبّرها بيكبر بنفس النسبة ولما تصغّرها بيصغر. ١٠٠٪ = يملا النافذة على قد ما يقدر. السطور دايماً في نص النافذة، والمسافات بينها ثابتة ومضبوطة (مش بتتأثر بمسافات التموّج)."));
        TextView rs = Kit.addBtn(a, "إرجاع الكل إلى الوضع الافتراضي", null);
        rs.setOnClickListener(v -> {
            a.pipLines = 2; a.pipAll = false; a.pipFill = 85;
            a.put("pipLines", 2); a.put("pipAll", false); a.put("pipFill", 85);
            s.rebuild();
            if (a.pip != null && a.pip.in) a.pip.update(true);
        });
        b.addView(rs, Kit.margins(Kit.mw(), a, 14, 0, 2));
    }

    static void speedSheet(MainActivity a, Runnable onChange) {
        Sheet sh = new Sheet(a, "السرعة", "zap", (s, b) -> {
            TextView n = Kit.text(a, "القيمة ×١ هي السرعة العادية. حرّك الشريط لليسار للإبطاء ولليمين للإسراع.", 13.6f, a.th.mu);
            n.setGravity(Gravity.CENTER);
            n.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(6));
            b.addView(n);
            speedBlock(a, b, "سرعة العودة إلى موضع القراءة", a.spReturn, v -> { a.spReturn = v; a.put("spReturn", v); });
            speedBlock(a, b, "سرعة حركة مؤشّر التتبّع", a.spTrack, v -> { a.spTrack = v; a.put("spTrack", v); });
            speedBlock(a, b, "سرعة التمرير والتقليب", a.spScroll, v -> { a.spScroll = v; a.put("spScroll", v); });
            TextView rs = Kit.addBtn(a, "إرجاع الكل إلى الوضع الافتراضي", null);
            rs.setOnClickListener(v -> {
                a.spReturn = 1f; a.spTrack = 1f; a.spScroll = 1f;
                a.put("spReturn", 1f); a.put("spTrack", 1f); a.put("spScroll", 1f);
                s.rebuild();
                a.toast("رجعت السرعات للوضع الافتراضي");
            });
            b.addView(rs, Kit.margins(Kit.mw(), a, 14, 0, 2));
        });
        sh.onClosed = onChange;
        sh.show();
    }

    static void keepSheet(MainActivity a, Runnable onChange) {
        Sheet sh = new Sheet(a, "إبقاء الشاشة منوّرة", "smartphone", (s, b) -> {
            b.addView(Kit.switchRow(a, "إبقاء الشاشة منوّرة", null, a.keepOn, v -> { a.keepOn = v; a.put("keepOn", v); }));
            b.addView(Kit.hint(a, "الشاشة مش هتطفي لوحدها طول ما التطبيق مفتوح ومكان القراءة جوه النطاق."));
            b.addView(Kit.label(a, "النطاق (فاضي = كل القصيدة)", null));
            b.addView(Kit.rangeRow(a, a.keepA, a.keepB, "للآخر", (x, y) -> {
                a.keepA = x; a.keepB = y;
                a.put("keepA", x); a.put("keepB", y);
            }));
            TextView all = Kit.addBtn(a, "كل القصيدة", null);
            all.setOnClickListener(v -> { a.keepA = 0; a.keepB = 0; a.put("keepA", 0); a.put("keepB", 0); s.rebuild(); });
            b.addView(all);
        });
        sh.onClosed = onChange;
        sh.show();
    }

    static void memoSheet(MainActivity a, Runnable onChange) {
        Sheet sh = new Sheet(a, "اختبار الحفظ", "eye-off", (s, b) -> {
            b.addView(Kit.switchRow(a, "تشغيل اختبار الحفظ", null, a.memoOn, v -> {
                a.memoOn = v; a.put("memoOn", v); a.revealed.clear();
                a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
            }));
            b.addView(Kit.label(a, "طريقة الإخفاء", null));
            b.addView(Kit.seg(a, MEMO_MODES, a.memoMode, false, k -> {
                a.memoMode = k; a.put("memoMode", k); a.revealed.clear();
                a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
                a.ui.postDelayed(s::rebuild, 300);
            }));
            String[] h = {"كل الأبيات في النطاق بتستخبى، واضغط على أي بيت عشان يظهر.",
                    "الأبيات اللي بعد مكان القراءة بس هي اللي بتستخبى، وبتظهر لوحدها مع الصوت.",
                    "كلمات متفرقة من كل بيت بتستخبى، واضغط على البيت عشان يظهر كامل."};
            b.addView(Kit.hint(a, h[a.memoMode]));
            b.addView(Kit.label(a, "النطاق (فاضي = كل القصيدة)", null));
            b.addView(Kit.rangeRow(a, a.memoA, a.memoB, "للآخر", (x, y) -> {
                a.memoA = x; a.memoB = y;
                a.put("memoA", x); a.put("memoB", y);
                a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
            }));
            TextView all = Kit.addBtn(a, "كل القصيدة", null);
            all.setOnClickListener(v -> {
                a.memoA = 0; a.memoB = 0; a.put("memoA", 0); a.put("memoB", 0);
                a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
                s.rebuild();
            });
            b.addView(all);
            TextView again = Kit.addBtn(a, "إخفاء من جديد", "eye-off");
            again.setOnClickListener(v -> {
                a.revealed.clear();
                a.ad.notifyItemRangeChanged(2, a.p.n, ReaderAdapter.STYLE);
                a.toast("اتخبّت تاني");
            });
            b.addView(again);
        });
        sh.onClosed = onChange;
        sh.show();
    }

    // ================================================================== tracking options

    static String trackSummary(MainActivity a) {
        return (a.trFollow ? "شغّال · بعد " + a.trDelay + " ث من آخر لمسة" : "مقفول")
                + (a.trBand ? "" : " · بدون شريط البيت") + (a.trBox ? "" : " · بدون مربع الكلمة");
    }

    static void trackSheet(MainActivity a, Runnable onChange) {
        Sheet sh = new Sheet(a, "التتبع", "map-pin", (s, b) -> {
            b.addView(Kit.switchRow(a, "الانتقال التلقائي لمكان القراءة", null, a.trFollow, v -> { a.trFollow = v; a.put("trFollow", v); }));
            final LinearLayout dl = Kit.label(a, "يرجع بعد آخر لمسة بـ", a.trDelay + " ث");
            b.addView(dl);
            b.addView(Kit.slider(a, 1, 15, 1, a.trDelay, v -> {
                a.trDelay = (int) Math.round(v);
                a.put("trDelay", a.trDelay);
                Kit.labelValue(dl).setText(a.trDelay + " ث");
            }), Kit.mw());
            b.addView(Kit.label(a, "شكل التتبع", null));
            b.addView(Kit.switchRow(a, "الشريط الملوّن على البيت الحالي", null, a.trBand, v -> { a.trBand = v; a.put("trBand", v); a.rv.invalidate(); }));
            b.addView(Kit.switchRow(a, "المربع على الكلمة الحالية", null, a.trBox, v -> { a.trBox = v; a.put("trBox", v); a.rv.invalidate(); }));
        });
        sh.onClosed = onChange;
        sh.show();
    }

    // ================================================================== lines that contain an exclusion word

    static ArrayList<Integer> linesOf(MainActivity a, Wave.Ex o) {
        ArrayList<Integer> r = new ArrayList<>();
        for (int i : a.p.verses) if (a.Z.exMatch(a.p, a.nkw, i).contains(o)) r.add(i);
        return r;
    }

    /** A row with a small switch; the whole row tints when the line is excluded. */
    static final class ExRow extends LinearLayout {
        final Kit.Toggle tg;
        ExRow(Context c) { super(c); tg = new Kit.Toggle(c); }
    }

    static void exLines(MainActivity a, Wave.Ex o) {
        new Sheet(a, "السطور اللي فيها: " + o.t, "book-open", (s, b) -> {
            final ArrayList<Integer> ls = linesOf(a, o);
            TextView n = Kit.text(a, ls.isEmpty() ? "مفيش سطور فيها الكلمة دي." : "السطر الملوّن = مستثنى من التبديل. اضغط على أي سطر عشان تغيّر حالته.", 13.6f, a.th.mu);
            n.setGravity(Gravity.CENTER);
            n.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(8));
            b.addView(n);
            int shown = Math.min(600, ls.size());
            for (int q = 0; q < shown; q++) {
                final int i = ls.get(q);
                final ExRow r = new ExRow(a);
                r.setOrientation(LinearLayout.HORIZONTAL);
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
                TextView num = Kit.text(a, String.valueOf(a.ordOf[i]), 12.8f, a.th.mu);
                num.setGravity(Gravity.CENTER);
                r.addView(num, new LinearLayout.LayoutParams(a.dp(34), ViewGroup.LayoutParams.WRAP_CONTENT));
                TextView tx = Kit.text(a, snippet(a, i), 15.2f, a.th.tx);
                r.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                r.tg.cOff = a.th.ln;
                r.tg.cOn = a.th.ac;
                r.addView(r.tg);
                final Runnable paint = () -> {
                    Wave.Ov v = a.Z.ln.get(i);
                    boolean on = !(v != null && "in".equals(v.m));
                    r.tg.set(on, true);
                    int from = r.getTag() instanceof Integer ? (Integer) r.getTag() : Color.TRANSPARENT;
                    int to = on ? Kit.alpha(a.th.ac, .15f) : Color.TRANSPARENT;
                    int st = on ? Kit.mix(a.th.ln, a.th.ac, .45f) : a.th.ln;
                    ValueAnimator an = ValueAnimator.ofFloat(0f, 1f);
                    an.setDuration(320);
                    an.addUpdateListener(x -> r.setBackground(Kit.stroke(Kit.mix(from, to, x.getAnimatedFraction()), st, a.dp(1), a.dp(16))));
                    an.start();
                    r.setTag(to);
                };
                Wave.Ov v0 = a.Z.ln.get(i);
                boolean on0 = !(v0 != null && "in".equals(v0.m));
                r.tg.set(on0, false);
                int bg0 = on0 ? Kit.alpha(a.th.ac, .15f) : Color.TRANSPARENT;
                r.setTag(bg0);
                r.setBackground(Kit.stroke(bg0, on0 ? Kit.mix(a.th.ln, a.th.ac, .45f) : a.th.ln, a.dp(1), a.dp(16)));
                r.setOnClickListener(x -> {
                    Wave.Ov v = a.Z.ln.get(i);
                    boolean on = !(v != null && "in".equals(v.m));
                    if (on) { if (v == null) { v = new Wave.Ov(); a.Z.ln.put(i, v); } v.m = "in"; }
                    else {
                        v.m = null;
                        if (v.s == null && v.u == null && v.d == null) a.Z.ln.remove(i);
                    }
                    paint.run();
                    a.applyZ(true);
                });
                Kit.press(r);
                b.addView(r, Kit.margins(Kit.mw(), a, 6, 0, 0));
            }
            if (ls.size() > shown) b.addView(Kit.hint(a, "… أول 600 سطر من " + ls.size()));
        }).show();
    }

    // ================================================================== backup (same file format as the web tool)

    static void startBackup(MainActivity a) {
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            String name = (a.p.title == null || a.p.title.trim().isEmpty() ? "poem" : a.p.title.trim()).replaceAll("[\\\\/:*?\"<>|]+", " ");
            i.putExtra(Intent.EXTRA_TITLE, name + "-backup.json");
            a.startActivityForResult(i, 78);
        } catch (Exception e) {
            a.toast("مفيش تطبيق لحفظ الملفات");
        }
    }

    static void pickBackup(MainActivity a) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            a.startActivityForResult(i, 79);
        } catch (Exception e) {
            a.toast("مفيش تطبيق لاختيار الملفات");
        }
    }

    static JSONObject backupJson(MainActivity a) throws Exception {
        JSONObject d = new JSONObject();
        d.put("fz", new JSONObject().put("on", a.fzOn).put("p", a.fzP));
        d.put("bm", new JSONArray(a.sp.getString("bm", "[]")));
        String zz = a.Z.save();
        if (zz != null) d.put("zz", new JSONObject(zz));
        d.put("theme", new JSONObject().put("t", a.themeId).put("fs", (double) a.realFs()).put("glow", a.glow ? 1 : 0)
                .put("ld", a.lastDark).put("ll", a.lastLight).put("nosel", a.nosel ? 1 : 0)
                .put("cam", new JSONObject().put("on", a.camOn ? 1 : 0).put("px", a.camDp)));
        d.put("tr", new JSONObject().put("f", a.trFollow ? 1 : 0).put("d", a.trDelay).put("band", a.trBand ? 1 : 0).put("box", a.trBox ? 1 : 0));
        double t = Double.longBitsToDouble(a.sp.getLong("pos", Double.doubleToLongBits(-1)));
        if (a.ctl != null && a.sourceSet) t = a.ctl.getCurrentPosition() / 1000.0;
        if (t >= 0) d.put("pos", new JSONObject().put("t", t).put("l", a.curLine));
        d.put("native", new JSONObject().put("poem", a.poemMode).put("spReturn", (double) a.spReturn).put("spTrack", (double) a.spTrack)
                .put("spScroll", (double) a.spScroll).put("speedIdx", a.speedIdx).put("keepOn", a.keepOn).put("keepA", a.keepA).put("keepB", a.keepB)
                .put("memoOn", a.memoOn).put("memoMode", a.memoMode).put("memoA", a.memoA).put("memoB", a.memoB)
                .put("rpMode", a.rpMode).put("rpN", a.rpN).put("rpGap", a.rpGap).put("rpA", a.rpA).put("rpB", a.rpB)
                .put("trOff", a.trOff).put("pipOn", a.pipOn).put("pipGrow", a.pipGrow).put("pipLines", a.pipLines).put("pipFill", a.pipFill).put("pipAll", a.pipAll).put("pipMax", (double) a.pipMax).put("fillCut", a.fillCut)
                .put("bmF", a.sp.getInt("bmF", 0)).put("bmS", a.sp.getInt("bmS", 0))
                .put("edModel", a.sp.getString("edModel", "ar")).put("edPick", a.sp.getString("edPick", "safe")));
        // شكل الشاشة (أماكن وإخفاء وحواف وألوان الأزرار والأشرطة)
        d.put("ui", new JSONObject(a.lay.json()));
        // ألوان الثيمات المتعدّلة + النص المتعدّل (لو فيه)
        JSONObject cu = new JSONObject();
        for (java.util.Map.Entry<String, ?> en : a.sp.getAll().entrySet()) if (en.getKey().startsWith("cu_") && en.getValue() instanceof String) cu.put(en.getKey(), en.getValue());
        d.put("colors", cu);
        if (Edits.edited(a) && a.D != null) d.put("text", a.D);
        return new JSONObject().put("app", "poem-tools").put("v", 2).put("title", a.p.title).put("lines", a.p.verses.length)
                .put("date", String.valueOf(System.currentTimeMillis())).put("data", d);
    }

    static void writeBackup(MainActivity a, Uri u) {
        try (java.io.OutputStream out = a.getContentResolver().openOutputStream(u, "wt")) {
            out.write(backupJson(a).toString(1).getBytes("UTF-8"));
            a.toast("اتعمل ملف النسخة الاحتياطية");
        } catch (Exception e) {
            a.toast("ماقدرتش أحفظ الملف");
        }
    }

    static void readBackup(MainActivity a, Uri u) {
        try (java.io.InputStream in = a.getContentResolver().openInputStream(u)) {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            JSONObject o = new JSONObject(bo.toString("UTF-8"));
            if (!"poem-tools".equals(o.optString("app")) || o.optJSONObject("data") == null) throw new Exception("bad");
            JSONObject d = o.getJSONObject("data");
            android.content.SharedPreferences.Editor e = a.sp.edit();
            JSONObject cu = d.optJSONObject("colors");
            if (cu != null) { java.util.Iterator<String> it = cu.keys(); while (it.hasNext()) { String k = it.next(); if (k.startsWith("cu_")) e.putString(k, cu.optString(k, "{}")); } }
            JSONObject tx = d.optJSONObject("text");
            // النص المتعدّل بيرجع بس لو النسخة من نفس القصيدة
            if (tx != null && a.D != null && tx.optString("title", "").equals(a.D.optString("title", ""))) { try { Edits.save(a, tx); } catch (Exception ignored) { } }
            JSONObject fz = d.optJSONObject("fz");
            if (fz != null) { e.putBoolean("fzOn", fz.optBoolean("on", true)); e.putInt("fzP", fz.optInt("p", 70)); }
            JSONArray bm = d.optJSONArray("bm");
            if (bm != null) e.putString("bm", bm.toString());
            JSONObject zz = d.optJSONObject("zz");
            if (zz != null) e.putString("zz", zz.toString());
            JSONObject th = d.optJSONObject("theme");
            if (th != null) {
                e.putString("theme", th.optString("t", "auto"));
                e.putFloat("fs", (float) th.optDouble("fs", 1.35));
                e.putBoolean("glow", th.optInt("glow", 1) != 0);
                e.putString("lastDark", th.optString("ld", "amber"));
                e.putString("lastLight", th.optString("ll", "light"));
                e.putBoolean("nosel", th.optInt("nosel", 0) != 0);
                JSONObject cam = th.optJSONObject("cam");
                if (cam != null) { e.putBoolean("camOn", cam.optInt("on", 0) != 0); e.putInt("camPx", cam.optInt("px", 30)); }
            }
            JSONObject tr = d.optJSONObject("tr");
            if (tr != null) {
                e.putBoolean("trFollow", tr.optInt("f", 1) != 0);
                e.putInt("trDelay", tr.optInt("d", 3));
                e.putBoolean("trBand", tr.optInt("band", 1) != 0);
                e.putBoolean("trBox", tr.optInt("box", 1) != 0);
            }
            JSONObject pos = d.optJSONObject("pos");
            if (pos != null && pos.has("t")) {
                e.putLong("pos", Double.doubleToLongBits(pos.optDouble("t", 0)));
                e.putInt("line", pos.optInt("l", -1));
            }
            JSONObject nx = d.optJSONObject("native");
            if (nx != null) {
                e.putBoolean("poem", nx.optBoolean("poem", false));
                e.putFloat("spReturn", (float) nx.optDouble("spReturn", 1));
                e.putFloat("spTrack", (float) nx.optDouble("spTrack", 1));
                e.putFloat("spScroll", (float) nx.optDouble("spScroll", 1));
                e.putInt("speedIdx", nx.optInt("speedIdx", 0));
                e.putBoolean("keepOn", nx.optBoolean("keepOn", false));
                e.putInt("keepA", nx.optInt("keepA", 0));
                e.putInt("keepB", nx.optInt("keepB", 0));
                e.putBoolean("memoOn", nx.optBoolean("memoOn", false));
                e.putInt("memoMode", nx.optInt("memoMode", 0));
                e.putInt("memoA", nx.optInt("memoA", 0));
                e.putInt("memoB", nx.optInt("memoB", 0));
                e.putInt("rpMode", nx.optInt("rpMode", 1));
                e.putInt("rpN", nx.optInt("rpN", 3));
                e.putInt("rpGap", nx.optInt("rpGap", 1));
                e.putInt("rpA", nx.optInt("rpA", 0));
                e.putInt("rpB", nx.optInt("rpB", 0));
                e.putInt("trOff", nx.optInt("trOff", 0));
                e.putBoolean("pipOn", nx.optBoolean("pipOn", true));
                e.putBoolean("pipGrow", nx.optBoolean("pipGrow", false));
                e.putInt("pipLines", Math.max(2, nx.optInt("pipLines", 2)));
                e.putBoolean("pipAll", nx.optBoolean("pipAll", false));
                e.putInt("pipFill", Math.max(30, Math.min(100, nx.optInt("pipFill", 85))));
                e.putFloat("pipMax", (float) nx.optDouble("pipMax", 2));
                e.putBoolean("fillCut", nx.optBoolean("fillCut", true));
                e.putInt("bmF", nx.optInt("bmF", 0));
                e.putInt("bmS", nx.optInt("bmS", 0));
                e.putString("edModel", nx.optString("edModel", "ar"));
                e.putString("edPick", nx.optString("edPick", "safe"));
            }
            JSONObject uiCfg = d.optJSONObject("ui");
            if (uiCfg != null) e.putString("ui_cfg", uiCfg.toString());
            e.apply();
            a.toast("اترجّعت النسخة الاحتياطية");
            a.ui.postDelayed(a::recreate, 700);
        } catch (Exception ex) {
            a.toast("الملف ده مش نسخة احتياطية صالحة");
        }
    }

    /** Words hidden in the "scattered words" mode: about one in three, always the same ones. */
    static boolean memoWordHidden(int line, int k, String w) {
        if (w == null || w.length() < 2) return false;
        int h = (line * 31 + k * 17) % 3;
        return h == 0;
    }
}
