package app.htmlapp;

import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.HashSet;

/**
 * "تعديل شكل الشاشة": every bar / button on the main screen can be moved (drag it), hidden, scaled, given its own border
 * and icon colour. Settings -> "تعديل شكل الشاشة" opens the main screen in edit mode; long-press any element for its options.
 * Everything is stored in one JSON (pref "ui_cfg") and goes into the backup.
 */
final class LayoutEdit {
    static final String[][] EL = {
            {"bar", "شريط البحث"}, {"tools", "شريط الأدوات"},
            {"bGo", "زر مكان القراءة"}, {"bBk", "زر الحفظ"}, {"bFz", "زر البحث التقريبي"}, {"bRp", "زر التكرار"},
            {"bTm", "زر مؤقّت النوم"}, {"bSt", "زر الإعدادات"}, {"bNt", "زر الوضع الليلي"},
            {"player", "شريط التشغيل"}, {"tm", "الوقت"}, {"b10", "زر السطر اللي قبله"}, {"pp", "زر التشغيل / الإيقاف"},
            {"f10", "زر السطر اللي بعده"}, {"spB", "زر السرعة"}, {"po", "زر وضع القصيدة"}, {"sk", "شريط التقدّم"}};
    private static final String[] COLS = {"#3e91ff", "#4fd49b", "#ffd27a", "#ff6b6b", "#a68bff", "#ff8fd0", "#ffffff", "#9e9e9e", "#000000"};
    private static final HashSet<String> CONTAINERS = new HashSet<>(java.util.Arrays.asList("bar", "tools", "player"));

    final MainActivity a;
    JSONObject cfg = new JSONObject();
    boolean editing;
    private FrameLayout banner;
    private final HashSet<View> gone = new HashSet<>();

    // touch state
    private String tgt;
    private float sx, sy, lx, ly;
    private boolean moved, longDone, bannerGesture;
    private Runnable longRun;

    LayoutEdit(MainActivity a) {
        this.a = a;
        load();
    }

    void load() {
        try { cfg = new JSONObject(a.sp.getString("ui_cfg", "{}")); } catch (Exception e) { cfg = new JSONObject(); }
    }

    void save() { a.put("ui_cfg", cfg.toString()); }

    String json() { return cfg.toString(); }

    void replace(String j) {
        try { cfg = new JSONObject(j == null ? "{}" : j); } catch (Exception e) { cfg = new JSONObject(); }
        save();
    }

    JSONObject of(String id) {
        JSONObject o = cfg.optJSONObject(id);
        return o == null ? new JSONObject() : o;
    }

    private JSONObject mut(String id) {
        JSONObject o = cfg.optJSONObject(id);
        if (o == null) {
            o = new JSONObject();
            try { cfg.put(id, o); } catch (Exception ignored) { }
        }
        return o;
    }

    private void set(String id, String k, Object v) {
        try { mut(id).put(k, v); } catch (Exception ignored) { }
    }

    View view(String id) {
        switch (id) {
            case "bar": return a.bar;
            case "tools": return a.tools;
            case "bGo": return a.bGo;
            case "bBk": return a.bBk;
            case "bFz": return a.bFz;
            case "bRp": return a.bRp;
            case "bTm": return a.bTm;
            case "bSt": return a.bSt;
            case "bNt": return a.bNt;
            case "player": return a.player;
            case "tm": return a.tm;
            case "b10": return a.b10;
            case "pp": return a.pp;
            case "f10": return a.f10;
            case "spB": return a.spB;
            case "po": return a.po;
            case "sk": return a.sk;
            default: return null;
        }
    }

    String idOf(View v) {
        if (v == null) return null;
        for (String[] e : EL) if (view(e[0]) == v) return e[0];
        return null;
    }

    private String nameOf(String id) {
        for (String[] e : EL) if (e[0].equals(id)) return e[1];
        return id;
    }

    int dxPx(String id) { return a.dp(of(id).optInt("dx", 0)); }
    int dyPx(String id) { return a.dp(of(id).optInt("dy", 0)); }

    // ---- looks used by the main screen

    Drawable bg(String id, Themes.T t, int r) {
        JSONObject o = of(id);
        if (o.has("bc") || o.has("bw")) {
            int w = Math.max(1, a.dp(o.optInt("bw", 1)));
            return Kit.stroke(t.card, Themes.parse(o.optString("bc", null), t.ln), w, a.dp(r));
        }
        return a.surf(t, r);
    }

    Drawable borderFor(View v, Drawable fallback, int rDp) {
        String id = idOf(v);
        if (id == null) return fallback;
        JSONObject o = of(id);
        if (!o.has("bc") && !o.has("bw")) return fallback;
        int w = Math.max(1, a.dp(o.optInt("bw", 1)));
        return Kit.stroke(Color.TRANSPARENT, Themes.parse(o.optString("bc", null), a.th.ln), w, a.dp(rDp));
    }

    int colorFor(View v, int def) {
        String id = idOf(v);
        if (id == null) return def;
        JSONObject o = of(id);
        return o.has("ic") ? Themes.parse(o.optString("ic", null), def) : def;
    }

    /** Push the saved layout onto the real views (hidden, scale, position). */
    void apply() {
        for (String[] e : EL) {
            View v = view(e[0]);
            if (v == null) continue;
            JSONObject o = of(e[0]);
            boolean hid = o.optInt("h", 0) == 1;
            float sc = o.optInt("sc", 100) / 100f;
            v.setScaleX(sc);
            v.setScaleY(sc);
            if (!e[0].equals("player")) {
                v.setTranslationX(a.dp(o.optInt("dx", 0)));
                v.setTranslationY(a.dp(o.optInt("dy", 0)));
            }
            if (hid && !editing) {
                if (v.getVisibility() != View.GONE) { v.setVisibility(View.GONE); gone.add(v); }
            } else if (gone.remove(v)) {
                v.setVisibility(View.VISIBLE);
            }
            if (!e[0].equals("player") && !e[0].equals("bNt")) v.setAlpha(hid && editing ? .35f : 1f);
        }
        a.updateTop();
    }

    // ---- edit mode

    void enter() {
        if (editing) return;
        a.setFull(false);
        editing = true;
        buildBanner();
        apply();
        a.toast("اسحب أي عنصر لنقله، واضغط مطوّلاً للخيارات");
    }

    void exit() {
        if (!editing) return;
        editing = false;
        if (banner != null) { a.root.removeView(banner); banner = null; }
        save();
        apply();
        a.applyTheme();
    }

    private void buildBanner() {
        banner = new FrameLayout(a);
        banner.setElevation(a.dp(60));
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setPadding(a.dp(14), a.dp(10), a.dp(14), a.dp(12));
        card.setBackground(Kit.stroke(a.th.card, a.th.ac, a.dp(2), a.dp(18)));
        TextView t = Kit.text(a, "وضع تعديل الشاشة", 15f, a.th.ac);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(t);
        TextView h = Kit.text(a, "اسحب لنقل أي عنصر · اضغط مطوّلاً للإخفاء والحجم والحافة واللون", 12.2f, a.th.mu);
        h.setGravity(Gravity.CENTER);
        card.addView(h);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        TextView done = Kit.smallBtn(a, "تم");
        done.setOnClickListener(v -> exit());
        TextView reset = Kit.smallBtn(a, "رجّع كل حاجة للأصل");
        reset.setOnClickListener(v -> { replace("{}"); apply(); a.applyTheme(); a.toast("اتعادت الشاشة زي الأول"); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(a.dp(4), a.dp(8), a.dp(4), 0);
        row.addView(done, lp);
        row.addView(reset, lp);
        card.addView(row);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        banner.addView(card, fp);
        a.root.addView(banner, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private boolean inBanner(float x, float y) {
        if (banner == null) return false;
        Rect r = new Rect();
        return banner.getGlobalVisibleRect(r) && r.contains((int) x, (int) y);
    }

    /** The smallest element under the finger. */
    private String pick(float x, float y) {
        String best = null;
        long bestArea = Long.MAX_VALUE;
        Rect r = new Rect();
        for (String[] e : EL) {
            View v = view(e[0]);
            if (v == null || v.getVisibility() == View.GONE) continue;
            if (!v.getGlobalVisibleRect(r)) continue;
            r.inset(-a.dp(6), -a.dp(6));
            if (!r.contains((int) x, (int) y)) continue;
            long ar = (long) r.width() * r.height();
            if (ar < bestArea) { bestArea = ar; best = e[0]; }
        }
        return best;
    }

    /** Edit-mode touches: drag moves, long-press opens the options. Returns false when the touch belongs to the banner. */
    boolean handle(MotionEvent e) {
        float x = e.getRawX(), y = e.getRawY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                bannerGesture = inBanner(x, y);
                if (bannerGesture) return false;
                tgt = pick(x, y);
                moved = false;
                longDone = false;
                sx = lx = x;
                sy = ly = y;
                if (tgt != null) {
                    final String id = tgt;
                    longRun = () -> {
                        if (!moved && tgt != null && tgt.equals(id)) { longDone = true; Kit.haptic(a.root); menu(id); }
                    };
                    a.ui.postDelayed(longRun, 480);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (bannerGesture) return false;
                if (tgt == null || longDone) return true;
                if (!moved && Math.hypot(x - sx, y - sy) > a.dp(10)) {
                    moved = true;
                    if (longRun != null) a.ui.removeCallbacks(longRun);
                }
                if (moved) {
                    JSONObject o = mut(tgt);
                    float dpx = a.density;
                    try {
                        o.put("dx", Math.round(o.optInt("dx", 0) + (x - lx) / dpx));
                        o.put("dy", Math.round(o.optInt("dy", 0) + (y - ly) / dpx));
                    } catch (Exception ignored) { }
                    lx = x;
                    ly = y;
                    live(tgt);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (bannerGesture) { bannerGesture = false; return false; }
                if (longRun != null) a.ui.removeCallbacks(longRun);
                if (moved) save();
                tgt = null;
                return true;
            default:
                return true;
        }
    }

    private void live(String id) {
        View v = view(id);
        if (v == null) return;
        if (id.equals("player")) { a.updateTop(); return; }
        v.setTranslationX(dxPx(id));
        v.setTranslationY(dyPx(id));
    }

    // ---- options of one element

    private TextView head(String t) {
        TextView k = Kit.text(a, t, 15f, a.th.ac);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        k.setPadding(0, a.dp(14), 0, a.dp(2));
        return k;
    }

    private void colorChips(LinearLayout b, final String id, final String key) {
        Kit.Flow f = Kit.chips(a);
        final int sz = a.dp(34);
        final JSONObject o0 = of(id);
        TextView own = Kit.text(a, "الأصلي", 11.5f, a.th.tx);
        own.setGravity(Gravity.CENTER);
        own.setPadding(a.dp(10), 0, a.dp(10), 0);
        own.setBackground(Kit.stroke(Color.TRANSPARENT, !o0.has(key) ? a.th.ac : a.th.ln, a.dp(!o0.has(key) ? 3 : 1), a.dp(17)));
        own.setOnClickListener(v -> { mut(id).remove(key); save(); apply(); a.applyTheme(); });
        Kit.press(own);
        f.addView(own, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, sz));
        for (String cs : COLS) {
            final int c = Themes.c(cs);
            View d = new View(a);
            boolean sel = o0.has(key) && (Themes.parse(o0.optString(key, null), 0) & 0xffffff) == (c & 0xffffff);
            d.setBackground(Kit.stroke(c, sel ? a.th.ac : 0x55888888, a.dp(sel ? 3 : 1), sz / 2));
            d.setOnClickListener(v -> { set(id, key, cs); save(); apply(); a.applyTheme(); });
            Kit.press(d);
            f.addView(d, new ViewGroup.LayoutParams(sz, sz));
        }
        b.addView(f, Kit.margins(Kit.mw(), a, 6, 0, 2));
    }

    private void nudge(String id, int dx, int dy) {
        JSONObject o = mut(id);
        try {
            o.put("dx", o.optInt("dx", 0) + dx);
            o.put("dy", o.optInt("dy", 0) + dy);
        } catch (Exception ignored) { }
        save();
        live(id);
    }

    void menu(final String id) {
        new Sheet(a, nameOf(id), "move", (s, b) -> {
            final JSONObject o = of(id);
            b.addView(Kit.switchRow(a, "إخفاء العنصر ده", "eye-off", o.optInt("h", 0) == 1, on -> {
                set(id, "h", on ? 1 : 0); save(); apply();
            }));
            b.addView(Kit.hint(a, "المخفي بيفضل باهت هنا عشان تقدر ترجّعه، وبيختفي تماماً بعد «تم»."));

            b.addView(head("الحجم"));
            final LinearLayout sl = Kit.label(a, "حجم العنصر", o.optInt("sc", 100) + "٪");
            b.addView(sl);
            b.addView(Kit.slider(a, 50, 180, 5, o.optInt("sc", 100), v -> {
                set(id, "sc", (int) Math.round(v)); save(); apply();
                Kit.labelValue(sl).setText(Math.round(v) + "٪");
            }), Kit.mw());

            b.addView(head("المكان"));
            LinearLayout ar = new LinearLayout(a);
            ar.setOrientation(LinearLayout.HORIZONTAL);
            ar.setGravity(Gravity.CENTER);
            ar.addView(Kit.iconBtn(a, "arrow-left", a.th.ac, v -> nudge(id, -3, 0)));
            ar.addView(Kit.iconBtn(a, "arrow-up", a.th.ac, v -> nudge(id, 0, -3)));
            ar.addView(Kit.iconBtn(a, "arrow-down", a.th.ac, v -> nudge(id, 0, 3)));
            ar.addView(Kit.iconBtn(a, "arrow-right", a.th.ac, v -> nudge(id, 3, 0)));
            TextView back = Kit.smallBtn(a, "رجّعه مكانه");
            back.setOnClickListener(v -> { mut(id).remove("dx"); mut(id).remove("dy"); save(); live(id); a.toast("رجع مكانه"); });
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bl.setMargins(a.dp(10), 0, 0, 0);
            ar.addView(back, bl);
            b.addView(ar, Kit.margins(Kit.mw(), a, 4, 0, 0));
            b.addView(Kit.hint(a, "تقدر كمان تسحبه بإصبعك على الشاشة نفسها."));

            b.addView(head("الحافة"));
            b.addView(Kit.label(a, "لون الحافة", ""));
            colorChips(b, id, "bc");
            final LinearLayout wl = Kit.label(a, "سُمك الحافة", o.optInt("bw", 0) + " بكسل");
            b.addView(wl);
            b.addView(Kit.slider(a, 0, 6, 1, o.optInt("bw", 0), v -> {
                int w = (int) Math.round(v);
                if (w == 0) mut(id).remove("bw"); else set(id, "bw", w);
                save(); apply();
                Kit.labelValue(wl).setText(w + " بكسل");
            }), Kit.mw());
            b.addView(Kit.hint(a, "السُمك صفر = بدون حافة مخصّصة."));

            if (!CONTAINERS.contains(id)) {
                b.addView(head("لون الأيقونة / الكلام"));
                colorChips(b, id, "ic");
            }

            TextView rs = Kit.smallBtn(a, "رجّع العنصر ده للأصل");
            rs.setOnClickListener(v -> { cfg.remove(id); save(); apply(); a.applyTheme(); s.close(); });
            b.addView(rs, Kit.margins(Kit.mw(), a, 18, 0, 6));
        }).show();
    }
}
