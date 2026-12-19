package app.htmlapp;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;

/**
 * 17.2 — the full scan LISTENS: the large Arabic model hears the whole audio once (on the GPU), then every verse is compared with
 * what is really said, letter by letter (assets/align.html: SCAN_CORE). It reports only real problems:
 *  • a letter or a word of the text that is not said in the audio (or another letter is said in its place)
 *  • speech in the audio that is not in the text (before a verse or inside it), with what was heard
 *  • words whose saved time is far from where they are really said (alignment problems)
 *  • problems in the text itself (non-Arabic or Persian letters, a letter tripled, piled or misplaced diacritics, a digit glued to a word,
 *    the same word twice)
 * Normal recitation is not reported: assimilation (اللام الشمسية، الإدغام، الإقلاب)، hamzat al-wasl, silent alifs, the echo of a
 * verse's end, and the thresholds were set on real recitations so a correct text gives no report.
 * Exceptions: the intro/outro of the audio, the words the user lists, and the places the user chose to ignore.
 * The result is saved and NEVER changes until the user scans again.
 */
final class Scan {
    private Scan() {}

    static final String KEY = "scan_v2", OPT = "scan_opt", IGN = "scan_ign";

    static JSONObject opts(MainActivity a) {
        try { return new JSONObject(a.sp.getString(OPT, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    static HashSet<String> ignored(MainActivity a) {
        HashSet<String> s = new HashSet<>();
        try { JSONArray j = new JSONArray(a.sp.getString(IGN, "[]")); for (int i = 0; i < j.length(); i++) s.add(j.optString(i, "")); } catch (Exception ignored) { }
        return s;
    }

    /** Identity of a place (its text + the kind of problem), so "ignore" keeps working after other edits. */
    static String keyOf(MainActivity a, int l0, int l1) {
        StringBuilder b = new StringBuilder();
        for (int i = l0; i <= l1 && i < a.p.n; i++) if (a.p.words[i] != null) b.append(Text.nk(a.p.lineText(i))).append('|');
        return Integer.toHexString(b.toString().hashCode()) + ":" + b.length();
    }

    /** The verses with their saved timings, for the scan. */
    private static JSONArray verses(MainActivity a) throws Exception {
        int n = a.p.n;
        JSONArray L = a.D != null ? a.D.optJSONArray("lines") : null;
        double[][] S = new double[n][], E = new double[n][];
        for (int l = 0; l < n; l++) {
            String[] ws = a.p.words[l];
            if (ws == null) continue;
            S[l] = new double[ws.length]; E[l] = new double[ws.length];
            JSONArray dl = L != null && l < L.length() ? L.optJSONArray(l) : null;
            for (int k = 0; k < ws.length; k++) {
                JSONArray w = dl != null && k < dl.length() ? dl.optJSONArray(k) : null;
                S[l][k] = w != null ? w.optDouble(1, 0) : a.p.wStart[a.p.firstFlat[l] + k];
                E[l][k] = w != null && w.length() > 2 ? w.optDouble(2, S[l][k]) : Double.NaN;
            }
        }
        double nextS = Double.NaN;
        for (int l = n - 1; l >= 0; l--) {
            if (S[l] == null) continue;
            for (int k = S[l].length - 1; k >= 0; k--) { if (Double.isNaN(E[l][k])) E[l][k] = Double.isNaN(nextS) ? S[l][k] + 0.5 : nextS; nextS = S[l][k]; }
        }
        JSONArray out = new JSONArray();
        for (int l = 0; l < n; l++) {
            if (S[l] == null) continue;
            JSONArray w = new JSONArray(), ws = new JSONArray(), we = new JSONArray();
            for (int k = 0; k < S[l].length; k++) { w.put(a.p.words[l][k]); ws.put(S[l][k]); we.put(E[l][k]); }
            out.put(new JSONObject().put("id", l).put("words", w).put("ws", ws).put("we", we));
        }
        return out;
    }

    private static String q(String x) { return "«" + x + "»"; }

    /** One problem ⇒ a sentence. */
    private static String sentence(String[] words, JSONObject x) {
        String t = x.optString("type");
        int wi = x.optInt("w", -1);
        String w = wi >= 0 && wi < words.length ? words[wi] : "";
        switch (t) {
            case "letter": {
                String ch = x.optString("ch", ""), h = x.isNull("heard") ? "" : x.optString("heard", "");
                return "الحرف " + q(ch) + " في " + q(w) + " لا يُسمع" + (h.isEmpty() || h.equals(ch) ? "" : " — يُسمع مكانه " + q(h));
            }
            case "word": return "الكلمة " + q(w) + " لا تُسمع في الصوت (ليست في القراءة، أو تُقرأ كلمة أخرى)";
            case "extra": {
                String where = x.optString("where");
                int af = x.optInt("after", -1);
                String pos = "before".equals(where) ? "قبل البيت" : "after".equals(where) ? "بعد البيت" : af >= 0 && af < words.length ? "بعد " + q(words[af]) : "داخل البيت";
                return "كلام في الصوت ليس في النص " + pos + " (" + Text.fm(x.optDouble("t0", 0)) + "): يُسمع " + q(x.optString("heard"));
            }
            case "timing": {
                JSONArray ws = x.optJSONArray("ws");
                int k = ws == null ? 0 : ws.length(); double mx = 0;
                for (int i = 0; i < k; i++) mx = Math.max(mx, Math.abs(ws.optJSONObject(i).optDouble("d")));
                return "التوقيت غير مضبوط: " + (k == 1 ? "كلمة مُزاحة" : k + " كلمات مُزاحة") + " عن مكانها في الصوت حتى " + String.format(java.util.Locale.US, "%.1f", mx) + " ث";
            }
            case "text": return "في النص: " + x.optString("why") + (w.isEmpty() ? "" : " — " + q(w));
            case "fail": return "تعذّرت مقارنة هذا البيت بالصوت";
            default: return t;
        }
    }

    /** Scan answer ⇒ the saved list (one place per verse; its problems in order). */
    static JSONObject build(MainActivity a, JSONArray scan, boolean high) throws Exception {
        HashSet<String> ign = ignored(a);
        JSONArray items = new JSONArray();
        int nl = 0, nw = 0, ne = 0, nt = 0, nx = 0;
        for (int i = 0; i < scan.length(); i++) {
            JSONObject r = scan.getJSONObject(i);
            int l = r.getInt("id");
            if (l < 0 || l >= a.p.n || a.p.words[l] == null) continue;
            String key = keyOf(a, l, l);
            if (ign.contains(key)) continue;
            JSONArray is = r.getJSONArray("issues");
            ArrayList<String> why = new ArrayList<>();
            double t = Double.NaN;
            JSONArray kinds = new JSONArray();
            for (int k = 0; k < is.length(); k++) {
                JSONObject x = is.getJSONObject(k);
                String s1 = sentence(a.p.words[l], x);
                if (!why.contains(s1)) why.add(s1);
                String ty = x.optString("type");
                kinds.put(ty);
                switch (ty) { case "letter": nl++; break; case "word": nw++; break; case "extra": ne++; if (Double.isNaN(t)) t = x.optDouble("t0", Double.NaN); break; case "timing": nt++; break; default: nx++; }
            }
            if (why.isEmpty()) continue;
            if (Double.isNaN(t)) t = a.p.wStart[a.p.firstFlat[l]];
            JSONObject it = new JSONObject();
            it.put("l0", l).put("l1", l).put("o0", a.ordOf[l]).put("o1", a.ordOf[l]).put("t", t).put("key", key).put("kinds", kinds);
            StringBuilder w = new StringBuilder(); for (String y : why) { if (w.length() > 0) w.append("\n"); w.append("• ").append(y); }
            it.put("why", w.toString());
            String sn = a.p.lineText(l); if (sn.length() > 80) sn = sn.substring(0, 80) + "…";
            it.put("snip", sn);
            items.put(it);
        }
        JSONObject res = new JSONObject();
        res.put("date", System.currentTimeMillis()).put("items", items).put("high", high)
                .put("count", new JSONObject().put("letter", nl).put("word", nw).put("extra", ne).put("timing", nt).put("text", nx));
        a.put(KEY, res.toString());
        return res;
    }

    /** The scan: decode the whole audio, the model hears it, compare. Progress window; the list opens at the end. */
    static void start(MainActivity a) {
        if (a.D == null) { a.toast("هذه النسخة من التطبيق ليس فيها بيانات التعديل"); return; }
        final JSONObject o = opts(a);
        final Edits.Run R = new Edits.Run();
        R.title = "المسح الشامل";
        Edits.runUi(a, R);
        final String audioUri = a.audioUri;
        new Thread(() -> {
            String err = null; JSONObject res = null;
            try {
                ModelStore.M m = ModelStore.AR;
                if (!ModelStore.ready(a, m)) {
                    Edits.logLine(a, R, "📥 تنزيل النموذج " + m.name + " (مرة واحدة)…");
                    ModelStore.download(a, m, (w, f) -> Edits.upd(a, R, w, f), R.stop);
                }
                JSONArray vs = verses(a);
                double total = Pcm.duration(a, audioUri);
                if (!(total > 0)) throw new IllegalStateException("تعذّرت معرفة مدة الصوت");
                Edits.upd(a, R, "تجهيز الصوت كله…", 0);
                Pcm.Info pcm = Pcm.decodeRegion(a, audioUri, 0, total, f -> Edits.upd(a, R, null, 0.08 * f), R.stop);
                if (R.stop.get()) throw new InterruptedException("__STOP__");
                JSONArray words = new JSONArray();
                for (String w : o.optString("words", "").split("[\\s،,]+")) if (!w.trim().isEmpty()) words.put(w.trim());
                final boolean high = o.optBoolean("high", false);
                JSONObject job = new JSONObject().put("kind", "scan").put("verses", vs).put("ends", o.optBoolean("ends", true)).put("words", words)
                        .put("high", high).put("r0", pcm.base).put("r1", pcm.base + pcm.n);
                final JSONObject[] got = {null}; final String[] fail = {null};
                final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                int threads = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors()));
                a.ui.post(() -> {
                    if (R.stop.get()) { fail[0] = "__STOP__"; latch.countDown(); return; }
                    R.al = new Aligner(a);
                    R.al.start(pcm, job, threads, new Aligner.Cb() {
                        @Override public void log(String s) { Edits.logLine(a, R, s); }
                        @Override public void progress(String what, double f) { Edits.upd(a, R, "المحاذاة".equals(what) ? "النموذج يسمع الصوت كله…" : what, 0.08 + 0.9 * Math.max(0, Math.min(1, f))); }
                        @Override public void done(JSONArray lines, JSONObject st) { got[0] = st; latch.countDown(); }
                        @Override public void failed(String why) { fail[0] = why == null ? "?" : why; latch.countDown(); }
                    });
                });
                while (!latch.await(1, java.util.concurrent.TimeUnit.SECONDS)) if (R.stop.get() && R.al != null) R.al.cancel();
                if ("__STOP__".equals(fail[0])) throw new InterruptedException("__STOP__");
                if (fail[0] != null) throw new IllegalStateException(fail[0].length() > 300 ? fail[0].substring(0, 300) : fail[0]);
                final JSONArray scan = got[0].getJSONArray("scan");
                final JSONObject[] out = {null}; final Exception[] be = {null};
                final java.util.concurrent.CountDownLatch bl = new java.util.concurrent.CountDownLatch(1);
                a.ui.post(() -> { try { out[0] = build(a, scan, high); } catch (Exception e) { be[0] = e; } bl.countDown(); });
                bl.await();
                if (be[0] != null) throw be[0];
                res = out[0];
            } catch (InterruptedException ie) {
                err = "__STOP__";
            } catch (Throwable e) {
                err = R.stop.get() ? "__STOP__" : String.valueOf(e.getMessage());
            } finally {
                ModelStore.unload();
            }
            final String e2 = err; final JSONObject r2 = res;
            a.ui.post(() -> {
                R.running = false;
                if (r2 != null) {
                    if (R.sheet != null) R.sheet.close();
                    int n = r2.optJSONArray("items").length();
                    a.toast("انتهى المسح: " + (n == 0 ? "لا يوجد خلل" : n + " موضع"));
                    listSheet(a);
                } else {
                    R.what = "__STOP__".equals(e2) ? "توقف المسح — بقيت النتيجة السابقة كما هي" : "⚠️ لم يكتمل المسح: " + e2;
                    if (R.sheet != null) R.sheet.rebuild();
                }
            });
        }, "h2a-scan").start();
    }

    static JSONObject saved(MainActivity a) {
        try { String s = a.sp.getString(KEY, null); return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }

    static String when(long t) { return new java.text.SimpleDateFormat("yyyy/MM/dd  HH:mm", java.util.Locale.US).format(new java.util.Date(t)); }

    // ---------------------------------------------------------------- UI

    /** Scan options + start. */
    static void scanSheet(MainActivity a) {
        new Sheet(a, "مسح شامل لمناطق الخلل", "search", (s, b) -> {
            final JSONObject o = opts(a);
            b.addView(Kit.hint(a, "يسمع النموذج العربي الكبير الصوت كله (على كرت الشاشة) ويقارنه بالنص حرفاً حرفاً. يعرض المشاكل الحقيقية فقط: حرف أو كلمة لا تُقرأ كما هي مكتوبة، كلام في الصوت ليس في النص، توقيت غير مضبوط، وأخطاء في النص نفسه. النتيجة تُحفظ في «مناطق الخلل» ولا تتغيّر إلا بمسح جديد."));
            b.addView(Kit.label(a, "الحساسية", null));
            final int[] hi = {o.optBoolean("high", false) ? 1 : 0};
            b.addView(Kit.seg(a, new String[]{"المؤكد فقط", "عالية"}, hi[0], false, k -> { hi[0] = k; try { JSONObject x = opts(a); x.put("high", k == 1); a.put(OPT, x.toString()); } catch (Exception ignored) { } s.rebuild(); }));
            b.addView(Kit.hint(a, hi[0] == 0 ? "لا يُبلَّغ إلا عن الخلل المؤكد (على تلاوات صحيحة: لا بلاغات خاطئة)." : "يلتقط أخطاء حرف واحد أكثر، وقد يُظهر أحياناً موضعاً سليماً."));
            b.addView(Kit.label(a, "الاستثناءات", null));
            b.addView(opt(a, o, "ends", true, "مقدمة الصوت وخاتمته (كلام قبل أول بيت وبعد آخر بيت)"));
            b.addView(Kit.label(a, "كلمات تُقال في الصوت وليست في النص (أو العكس)", null));
            final EditText w = Kit.field(a, "مثلاً: قال الناظم رحمه الله", false);
            w.setSingleLine(false);
            w.setText(o.optString("words", ""));
            b.addView(w, Kit.margins(Kit.mw(), a, 4, 0, 4));
            b.addView(Kit.hint(a, "افصل بينها بمسافة أو فاصلة."));
            int ni = ignored(a).size();
            if (ni > 0) {
                TextView ci = Kit.smallBtn(a, "إعادة المواضع المتجاهَلة (" + ni + ")");
                ci.setOnClickListener(v -> { a.put(IGN, "[]"); a.toast("ستظهر مرة أخرى في المسح القادم"); s.rebuild(); });
                b.addView(ci);
            }
            TextView go = Kit.addBtn(a, "ابدأ المسح", "search");
            go.setTextColor(a.th.on);
            go.setBackground(Kit.round(a.th.ac, a.dp(14)));
            go.setOnClickListener(v -> {
                try {
                    JSONObject x = opts(a);
                    x.put("words", w.getText().toString().trim());
                    a.put(OPT, x.toString());
                } catch (Exception ignored) { }
                s.close();
                start(a);
            });
            b.addView(go, Kit.margins(Kit.mw(), a, 12, 0, 0));
        }).show();
    }

    private static View opt(MainActivity a, JSONObject o, String k, boolean def, String label) {
        return Kit.switchRow(a, label, null, o.optBoolean(k, def), on -> { try { JSONObject x = opts(a); x.put(k, on); a.put(OPT, x.toString()); } catch (Exception ignored) { } });
    }

    /** The saved places (unchanged until the next scan). */
    static void listSheet(MainActivity a) {
        final JSONObject r = saved(a);
        JSONObject r0 = null;
        try { String old = a.sp.getString("scan_v1", null); if (old != null) { r0 = new JSONObject(old); a.sp.edit().remove("scan_v1").apply(); } } catch (Exception ignored) { }
        final JSONObject r0f = r0;
        new Sheet(a, "مناطق الخلل", "search", (s, b) -> {
            if (r == null) {
                b.addView(Kit.hint(a, r0f != null ? "نتيجة مسح قديم (قبل 17.2) حُذفت لأنها كانت تُظهر مواضع سليمة — اضغط «مسح جديد»." : "لم تُجرِ مسحاً بعد."));
            } else {
                JSONArray it = r.optJSONArray("items");
                int n = it == null ? 0 : it.length();
                JSONObject cn = r.optJSONObject("count");
                String det = cn == null || n == 0 ? "" : " (" + (cn.optInt("letter") > 0 ? cn.optInt("letter") + " حرف، " : "") + (cn.optInt("word") > 0 ? cn.optInt("word") + " كلمة، " : "") + (cn.optInt("extra") > 0 ? cn.optInt("extra") + " كلام زائد، " : "") + (cn.optInt("timing") > 0 ? cn.optInt("timing") + " توقيت، " : "") + (cn.optInt("text") > 0 ? cn.optInt("text") + " في النص، " : "");
                if (det.endsWith("، ")) det = det.substring(0, det.length() - 2) + ")";
                b.addView(Kit.hint(a, "آخر مسح: " + when(r.optLong("date", 0)) + (r.optBoolean("high") ? " (حساسية عالية)" : "") + " — " + (n == 0 ? "لا يوجد خلل 👌" : n + " بيت فيه خلل" + det) + ". هذه القائمة ثابتة حتى المسح القادم."));
                if (n > 0) {
                    final ArrayList<Integer> all = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        JSONObject x = it.optJSONObject(i);
                        if (x == null) continue;
                        for (int l = Math.max(0, x.optInt("l0")); l <= Math.min(a.p.n - 1, x.optInt("l1")); l++) if (a.p.words[l] != null && !all.contains(l)) all.add(l);
                    }
                    TextView ra = Kit.addBtn(a, "أعد محاذاة كل هذه الأبيات (" + all.size() + ")", "approx");
                    ra.setTextColor(a.th.on);
                    ra.setBackground(Kit.round(a.th.ac, a.dp(14)));
                    ra.setOnClickListener(v -> { s.close(); Edits.realign(a, all, "إعادة محاذاة مناطق الخلل (" + all.size() + " بيت)"); });
                    b.addView(ra, Kit.margins(Kit.mw(), a, 8, 0, 4));
                    b.addView(Kit.hint(a, "الأبيات المتتالية تُحاذى معاً، وكل جزء يُحفظ فور انتهائه — إن أُغلق التطبيق في المنتصف بقي ما انتهى محفوظاً. والخلل في النص نفسه يُصلح بـ«عدّل وحاذِ»."));
                }
                for (int i = 0; i < Math.min(n, 400); i++) {
                    final JSONObject x = it.optJSONObject(i);
                    if (x == null) continue;
                    LinearLayout c = new LinearLayout(a);
                    c.setOrientation(LinearLayout.VERTICAL);
                    c.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
                    c.setBackground(Kit.stroke(a.th.card, a.th.ln, Math.max(1, a.dp(1)), a.dp(14)));
                    int o0 = x.optInt("o0"), o1 = x.optInt("o1");
                    TextView h = Kit.text(a, (o0 == o1 ? "البيت " + o0 : "الأبيات " + o0 + "–" + o1) + "  ·  " + Text.fm(x.optDouble("t", 0)), 15f, a.th.ac);
                    h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    c.addView(h);
                    c.addView(Kit.text(a, x.optString("snip"), 15f, a.th.tx));
                    c.addView(Kit.text(a, x.optString("why"), 12.5f, a.th.mu));
                    LinearLayout row = new LinearLayout(a);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    TextView go = Kit.smallBtn(a, "اذهب إليه");
                    go.setOnClickListener(v -> { s.close(); int l = Math.min(a.p.n - 1, Math.max(0, x.optInt("l0"))); a.gotoTime(l, x.optDouble("t", Double.NaN)); });
                    TextView ed = Kit.smallBtn(a, "عدّل وحاذِ");
                    ed.setOnClickListener(v -> {
                        s.close();
                        int l = Math.min(a.p.n - 1, Math.max(0, x.optInt("l0")));
                        while (l < a.p.n - 1 && a.p.words[l] == null) l++;
                        Edits.editSheetRange(a, l, x.optInt("o1"));
                    });
                    TextView ig = Kit.smallBtn(a, "تجاهله");
                    ig.setOnClickListener(v -> {
                        try { JSONArray j = new JSONArray(a.sp.getString(IGN, "[]")); j.put(x.optString("key")); a.put(IGN, j.toString()); } catch (Exception ignored) { }
                        a.toast("لن يظهر في المسح القادم");
                        ig.setEnabled(false); ig.setAlpha(.4f);
                    });
                    row.addView(go); row.addView(space(a)); row.addView(ed); row.addView(space(a)); row.addView(ig);
                    c.addView(row, Kit.margins(Kit.mw(), a, 6, 0, 0));
                    b.addView(c, Kit.margins(Kit.mw(), a, 8, 0, 0));
                }
                if (n > 400) b.addView(Kit.hint(a, "… و" + (n - 400) + " بيتاً آخر."));
            }
            TextView again = Kit.addBtn(a, "مسح جديد", "search");
            again.setOnClickListener(v -> { s.close(); scanSheet(a); });
            b.addView(again, Kit.margins(Kit.mw(), a, 12, 0, 0));
        }).show();
    }

    private static View space(MainActivity a) { View v = new View(a); v.setLayoutParams(new LinearLayout.LayoutParams(a.dp(8), 1)); return v; }
}
