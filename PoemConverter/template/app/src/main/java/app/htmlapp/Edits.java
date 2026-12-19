package app.htmlapp;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Editing the poem text inside the app:
 *  • change the words of one or more lines (add/remove lines too), then realign ONLY that part on the audio with
 *    the large Arabic model on the GPU (the same code and results as AudioStory) or «نموذج سامسونج» (the phone's own engine)
 *  • realign any set of verses: consecutive verses are aligned together, so a run of wrong verses is fixed as one
 *  • save (the original stays untouched; one step undo; back to the original any time)
 *  • export an HTML file in exactly AudioStory's format (same page, same data, audio in <script class="ad"> blocks)
 * Any failure leaves the poem exactly as it was.
 */
final class Edits {
    private Edits() {}

    // ================================================================== data

    static File dir(Context c) { File d = new File(c.getFilesDir(), "edit"); //noinspection ResultOfMethodCallIgnored
        d.mkdirs(); return d; }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[1 << 16]; int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        return bo.toString("UTF-8");
    }

    static JSONObject loadOriginalD(Context c) {
        try (InputStream in = c.getAssets().open("d.json")) { JSONObject d = new JSONObject(readAll(in)); d.getJSONArray("lines"); return d; }
        catch (Exception e) { return null; }
    }

    static JSONObject loadD(Context c) {
        File f = new File(dir(c), "d.json");
        if (f.exists()) {
            try (InputStream in = new java.io.FileInputStream(f)) { JSONObject d = new JSONObject(readAll(in)); d.getJSONArray("lines"); return d; }
            catch (Exception ignored) { }
        }
        return loadOriginalD(c);
    }

    static boolean edited(Context c) { return new File(dir(c), "d.json").exists(); }
    static boolean canUndo(Context c) { return new File(dir(c), "d.prev.json").exists(); }

    private static void writeAtomic(File f, String s) throws Exception {
        File t = new File(f.getPath() + ".tmp");
        try (OutputStream os = new FileOutputStream(t)) { os.write(s.getBytes("UTF-8")); }
        if (f.exists() && !f.delete()) throw new IllegalStateException("مش قادر أكتب " + f.getName());
        if (!t.renameTo(f)) throw new IllegalStateException("مش قادر أكتب " + f.getName());
    }

    /** Save the new poem; the one before becomes the undo step. */
    static void save(MainActivity a, JSONObject nd) throws Exception { save(a, nd, true); }

    /** newUndoStep = false: the undo step stays the one from before the batch started (a batch is undone in one go). */
    static void save(MainActivity a, JSONObject nd, boolean newUndoStep) throws Exception {
        PoemData.fromD(nd); // must be readable before it replaces anything
        File cur = new File(dir(a), "d.json"), prev = new File(dir(a), "d.prev.json");
        if (newUndoStep) writeAtomic(prev, (cur.exists() ? loadD(a) : a.D).toString());
        writeAtomic(cur, nd.toString());
    }

    static void undo(MainActivity a) {
        File cur = new File(dir(a), "d.json"), prev = new File(dir(a), "d.prev.json");
        if (!prev.exists()) { a.toast("مفيش تعديل أتراجع عنه"); return; }
        try {
            String s = readAll(new java.io.FileInputStream(prev));
            PoemData.fromD(new JSONObject(s));
            writeAtomic(cur, s);
            //noinspection ResultOfMethodCallIgnored
            prev.delete();
            a.toast("رجعت للنص اللي قبل آخر تعديل");
            reopen(a);
        } catch (Exception e) { a.toast("التراجع ماتمّش: " + e.getMessage()); }
    }

    static void resetOriginal(MainActivity a) {
        File cur = new File(dir(a), "d.json"), prev = new File(dir(a), "d.prev.json");
        try {
            if (cur.exists()) writeAtomic(prev, readAll(new java.io.FileInputStream(cur)));
            //noinspection ResultOfMethodCallIgnored
            cur.delete();
            a.toast("رجع النص الأصلي (تقدر تتراجع)");
            reopen(a);
        } catch (Exception e) { a.toast("ماتمّش: " + e.getMessage()); }
    }

    private static void reopen(MainActivity a) { a.ui.postDelayed(a::recreate, 250); }

    // ================================================================== editor

    static String linesText(MainActivity a, int L0, int L1) {
        StringBuilder b = new StringBuilder();
        for (int i = L0; i <= L1; i++) { if (i > L0) b.append('\n'); if (a.p.words[i] != null) b.append(a.p.lineText(i)); }
        return b.toString();
    }

    /** User text ⇒ lines (arrays of words) — a run of empty lines is one gap, empty lines at the ends are dropped. */
    static JSONArray parseLines(String s) {
        ArrayList<String[]> out = new ArrayList<>();
        boolean blank = false;
        for (String l : s.split("\\r?\\n", -1)) {
            String t = l.trim();
            if (t.isEmpty()) { if (!out.isEmpty() && !blank) { out.add(null); blank = true; } continue; }
            blank = false;
            out.add(t.split("\\s+"));
        }
        while (!out.isEmpty() && out.get(out.size() - 1) == null) out.remove(out.size() - 1);
        JSONArray r = new JSONArray();
        for (String[] w : out) {
            if (w == null) { r.put(JSONObject.NULL); continue; }
            JSONArray x = new JSONArray();
            for (String y : w) x.put(y);
            r.put(x);
        }
        return r;
    }

    static String draftTxt; static int draftR0, draftR1;

    /** The text typed for an alignment is kept on the phone until it is saved (survives the app closing). */
    static void saveDraft(MainActivity a) {
        try { a.put("ed_draft", draftTxt == null ? "" : new JSONObject().put("t", draftTxt).put("r0", draftR0).put("r1", draftR1).toString()); } catch (Exception ignored) { }
    }
    static void loadDraft(MainActivity a) {
        try { String x = a.sp.getString("ed_draft", ""); if (x.isEmpty()) return; JSONObject o = new JSONObject(x); draftTxt = o.optString("t", null); draftR0 = o.optInt("r0", 0); draftR1 = o.optInt("r1", 0); }
        catch (Exception ignored) { }
    }
    static void clearDraft(MainActivity a) { draftTxt = null; saveDraftEmpty(a); }
    static void saveDraftEmpty(MainActivity a) { try { a.put("ed_draft", ""); } catch (Exception ignored) { } }

    /** The new text is the same words as the lines [L0, L1] now (only realigning). */
    static boolean sameText(MainActivity a, int L0, int L1, JSONArray nl) {
        if (nl.length() != L1 - L0 + 1) return false;
        for (int i = 0; i < nl.length(); i++) {
            JSONArray x = nl.optJSONArray(i);
            String[] w = a.p.words[L0 + i];
            if ((x == null) != (w == null)) return false;
            if (x == null) continue;
            if (x.length() != w.length) return false;
            for (int k = 0; k < w.length; k++) if (!w[k].equals(x.optString(k, ""))) return false;
        }
        return true;
    }

    static int countWords(JSONArray L) { int n = 0; for (int i = 0; i < L.length(); i++) { JSONArray x = L.optJSONArray(i); if (x != null) n += x.length(); } return n; }

    /** The editor opened on a range (from the scan list): from this line to the verse number o1. */
    static void editSheetRange(MainActivity a, int line, int o1) { pendingEnd = o1; editSheet(a, line); }
    static int pendingEnd = -1;

    static void editSheet(MainActivity a, int line) {
        if (a.D == null) { a.toast("النسخة دي من التطبيق مش فيها بيانات التعديل — اعمل التطبيق تاني بالمحوّل الجديد"); return; }
        if (line < 0 || line >= a.p.n || a.p.words[line] == null) return;
        final int nv = a.p.verses.length;
        final int[] r = {a.ordOf[line], a.ordOf[line]};
        if (pendingEnd >= r[0] && pendingEnd <= nv) r[1] = pendingEnd;
        pendingEnd = -1;
        final int[] er = {r[0], r[1]};      // the range the edited text belongs to
        final String[] txt = {null};         // the user's text (null = not changed yet)
        // if the last alignment did not finish, the text typed for it comes back (nothing typed is lost)
        if (draftTxt == null) loadDraft(a);
        if (draftTxt != null && draftR0 >= 1 && draftR1 <= nv && r[0] >= draftR0 && r[0] <= draftR1) { r[0] = draftR0; r[1] = draftR1; er[0] = draftR0; er[1] = draftR1; txt[0] = draftTxt; }
        final Sheet[] sh = new Sheet[1];
        final EditText[] edH = new EditText[1];
        final LinearLayout[] stH = new LinearLayout[2];
        final View[] rvH = new View[1];
        // change the range freely: lines that fall outside are parked (and come back if the range grows again)
        final java.util.ArrayDeque<String> stL = new java.util.ArrayDeque<>(), stT = new java.util.ArrayDeque<>();
        final java.util.function.BiConsumer<Integer, Integer> range = (n0, n1) -> {
            int a0 = Math.max(1, Math.min(nv, n0)), a1 = Math.max(a0, Math.min(nv, n1));
            if (txt[0] != null) {
                int oL0 = a.p.verses[er[0] - 1], oL1 = a.p.verses[er[1] - 1], nL0 = a.p.verses[a0 - 1], nL1 = a.p.verses[a1 - 1];
                // النطاق حر: لو صغّرته السطور اللي بقت برا بتتشال من تعديلك (وبتترجّع لو كبّرته تاني)، ولو كبّرته بيتضاف الأصلي
                java.util.ArrayList<String> tl = new java.util.ArrayList<>(java.util.Arrays.asList(txt[0].split("\n", -1)));
                int cut = 0;
                if (nL0 > oL0) { for (int j = 0; j < nL0 - oL0 && !tl.isEmpty(); j++) { stL.push(tl.remove(0)); cut++; } }
                else if (nL0 < oL0) { for (int L = oL0 - 1; L >= nL0; L--) tl.add(0, !stL.isEmpty() ? stL.pop() : linesText(a, L, L)); }
                if (nL1 < oL1) { for (int j = 0; j < oL1 - nL1 && !tl.isEmpty(); j++) { stT.push(tl.remove(tl.size() - 1)); cut++; } }
                else if (nL1 > oL1) { for (int L = oL1 + 1; L <= nL1; L++) tl.add(!stT.isEmpty() ? stT.pop() : linesText(a, L, L)); }
                txt[0] = tl.isEmpty() ? null : android.text.TextUtils.join("\n", tl);
                if (cut > 0) a.toast("اتشال " + cut + " سطر من تعديلك (برا النطاق الجديد) — هيرجعوا لو كبّرت النطاق تاني");
            }
            r[0] = a0; r[1] = a1; er[0] = a0; er[1] = a1;
            // update in place (no rebuild: the + / − being held keeps working)
            try {
                for (int k = 0; k < 2; k++) if (stH[k] != null) ((TextView) stH[k].getChildAt(2)).setText(String.valueOf(r[k]));
                if (edH[0] != null) edH[0].setText(txt[0] != null ? txt[0] : linesText(a, a.p.verses[r[0] - 1], a.p.verses[r[1] - 1]));
                if (rvH[0] != null) rvH[0].setVisibility(txt[0] != null ? View.VISIBLE : View.GONE);
            } catch (Exception ex) { sh[0].rebuild(); }
        };
        sh[0] = new Sheet(a, "تعديل النص", "type", (s, b) -> {
            final int L0 = a.p.verses[r[0] - 1], L1 = a.p.verses[r[1] - 1];
            b.addView(Kit.hint(a, "غيّر كلام السطور زي ما هو مقروء في الصوت. تقدر تزوّد أو تشيل سطور (سطر فاضي = فاصل). بعد الحفظ بيتحاذى الجزء ده بس على الصوت. تقدر تكبّر النطاق أو تصغّره براحتك: السطور اللي بتخرج من النطاق بتتشال من تعديلك وبترجع لو كبّرته تاني، من غير ما تضطر ترجّع النص الأصلي."));
            stH[0] = Kit.stepper(a, "من سطر", 1, nv, () -> r[0], v -> String.valueOf(v), v -> range.accept(v, Math.max(v, r[1])));
            stH[1] = Kit.stepper(a, "لحد سطر", 1, nv, () -> r[1], v -> String.valueOf(v), v -> range.accept(Math.min(v, r[0]), v));
            b.addView(stH[0]);
            b.addView(stH[1]);
            b.addView(Kit.hint(a, "اضغط مطوّل على + أو − يجري بسرعة، أو اضغط على الرقم واكتبه."));
            Kit.Flow q = Kit.chips(a);
            String[] qs = {"من أول المقطع", "لآخر المقطع", "من أول القصيدة", "لآخر القصيدة"};
            for (int k = 0; k < qs.length; k++) {
                final int kk = k;
                TextView c = Kit.smallBtn(a, qs[k]);
                c.setOnClickListener(v -> {
                    if (kk == 0) { int L = a.p.verses[r[0] - 1]; while (L > 0 && a.p.words[L - 1] != null) L--; range.accept(a.ordOf[L], r[1]); }
                    else if (kk == 1) { int L = a.p.verses[r[1] - 1]; while (L + 1 < a.p.n && a.p.words[L + 1] != null) L++; range.accept(r[0], a.ordOf[L]); }
                    else if (kk == 2) range.accept(1, r[1]);
                    else range.accept(r[0], nv);
                });
                q.addView(c);
            }
            b.addView(q);
            TextView rv = Kit.smallBtn(a, "رجّع النص الأصلي للنطاق ده");
            rv.setOnClickListener(v -> { txt[0] = null; stL.clear(); stT.clear(); s.rebuild(); });
            rv.setVisibility(txt[0] != null ? View.VISIBLE : View.GONE);
            rvH[0] = rv;
            b.addView(rv);
            final EditText ed = Kit.field(a, "النص", false);
            edH[0] = ed;
            ed.setSingleLine(false);
            ed.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            ed.setMinLines(3);
            ed.setMaxLines(14);
            ed.setGravity(Gravity.TOP | Gravity.START);
            ed.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 18f);
            ed.setLineSpacing(0, 1.3f);
            ed.setTextDirection(a.p.rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
            ed.setText(txt[0] != null ? txt[0] : linesText(a, L0, L1));
            ed.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence c, int x, int y, int z) { }
                public void onTextChanged(CharSequence c, int x, int y, int z) { }
                public void afterTextChanged(android.text.Editable e) {
                    String x = e.toString();
                    String orig = linesText(a, a.p.verses[r[0] - 1], a.p.verses[r[1] - 1]);
                    txt[0] = x.equals(orig) && txt[0] == null ? null : x.equals(orig) ? txt[0] : x;
                    if (rvH[0] != null) rvH[0].setVisibility(txt[0] != null ? View.VISIBLE : View.GONE);
                }
            });
            b.addView(ed, Kit.margins(Kit.mw(), a, 8, 0, 8));
            TextView go = Kit.addBtn(a, "احفظ وحاذي على الصوت", "check");
            go.setTextColor(a.th.on);
            go.setBackground(Kit.round(a.th.ac, a.dp(14)));
            go.setOnClickListener(v -> {
                JSONArray nl = parseLines(ed.getText().toString());
                if (countWords(nl) == 0) { a.toast("اكتب كلام الأول"); return; }
                draftTxt = ed.getText().toString(); draftR0 = r[0]; draftR1 = r[1];
                saveDraft(a);
                final int c0 = a.p.verses[r[0] - 1], c1 = a.p.verses[r[1] - 1]; // the range NOW (it can change without a rebuild)
                s.close();
                if (sameText(a, c0, c1, nl)) {
                    // the words did not change ⇒ realign verse by verse: every verse is saved as soon as it is done
                    ArrayList<Integer> vs = new ArrayList<>();
                    for (int i = c0; i <= c1; i++) if (a.p.words[i] != null) vs.add(i);
                    realign(a, vs, "إعادة محاذاة الأبيات " + r[0] + "–" + r[1]);
                } else {
                    final int fc0 = c0, fc1 = c1;
                    alignSheet(a, "المحاذاة على الصوت", (model, pick) -> {
                        ArrayList<Chunk> cs = new ArrayList<>();
                        Chunk c = new Chunk(); c.L0 = fc0; c.L1 = fc1; c.A1 = fc1; c.nl = nl; c.edited = true; cs.add(c);
                        run(a, cs, model, pick);
                    });
                }
            });
            b.addView(go);
            TextView plain = Kit.addBtn(a, "احفظ من غير محاذاة (توزيع على نفس الوقت)", null);
            plain.setOnClickListener(v -> {
                JSONArray nl = parseLines(ed.getText().toString());
                if (countWords(nl) == 0) { a.toast("اكتب كلام الأول"); return; }
                final int c0 = a.p.verses[r[0] - 1], c1 = a.p.verses[r[1] - 1];
                try { apply(a, c0, c1, distribute(a, c0, c1, nl), "اتحفظ (التوقيت اتوزّع بالتساوي على نفس المدة)"); s.close(); }
                catch (Exception e) { a.toast("ماتحفظش: " + e.getMessage()); }
            });
            b.addView(plain);
        });
        sh[0].show();
    }

    // ================================================================== timings helpers

    /** [start of the first word, end of the last word] of the lines [L0, L1] in the current data (NaN if none). */
    private static double[] span(MainActivity a, int L0, int L1) throws Exception {
        JSONArray L = a.D.getJSONArray("lines");
        double s = Double.NaN, e = Double.NaN;
        for (int i = L0; i <= L1 && i < L.length(); i++) {
            JSONArray l = L.optJSONArray(i);
            if (l == null || l.length() == 0) continue;
            if (Double.isNaN(s)) s = l.getJSONArray(0).optDouble(1, 0);
            JSONArray w = l.getJSONArray(l.length() - 1);
            e = Math.max(w.optDouble(1, 0), w.optDouble(2, w.optDouble(1, 0)));
        }
        return new double[]{s, e};
    }

    private static double[] prevWord(MainActivity a, int L0) throws Exception {
        JSONArray L = a.D.getJSONArray("lines");
        for (int i = L0 - 1; i >= 0; i--) { JSONArray l = L.optJSONArray(i); if (l != null && l.length() > 0) { JSONArray w = l.getJSONArray(l.length() - 1); double s = w.optDouble(1, 0); return new double[]{s, Math.max(s, w.optDouble(2, s))}; } }
        return null;
    }

    private static Double nextStart(MainActivity a, int L1) throws Exception {
        JSONArray L = a.D.getJSONArray("lines");
        for (int i = L1 + 1; i < L.length(); i++) { JSONArray l = L.optJSONArray(i); if (l != null && l.length() > 0) return l.getJSONArray(0).optDouble(1, 0); }
        return null;
    }

    /** Without the model: each new line gets its share of the old time (by letters), its words split evenly («الأضمن»). */
    static JSONArray distribute(MainActivity a, int L0, int L1, JSONArray nl) throws Exception {
        double[] sp = span(a, L0, L1);
        Double nx = nextStart(a, L1);
        double t0 = sp[0], t1 = nx != null ? nx : sp[1];
        if (!(t1 >= t0)) t1 = t0;
        int tot = 0;
        for (int i = 0; i < nl.length(); i++) { JSONArray x = nl.optJSONArray(i); if (x != null) for (int k = 0; k < x.length(); k++) tot += Math.max(1, Text.nk(x.getString(k)).length()); }
        JSONArray out = new JSONArray();
        double acc = 0;
        for (int i = 0; i < nl.length(); i++) {
            JSONArray x = nl.optJSONArray(i);
            if (x == null) { out.put(JSONObject.NULL); continue; }
            JSONArray l = new JSONArray();
            for (int k = 0; k < x.length(); k++) {
                int c = Math.max(1, Text.nk(x.getString(k)).length());
                double s = t0 + (t1 - t0) * acc / Math.max(1, tot); acc += c;
                double e = t0 + (t1 - t0) * acc / Math.max(1, tot);
                l.put(new JSONArray().put(x.getString(k)).put(r3(s)).put(r3(e)));
            }
            out.put(l);
        }
        return out;
    }

    static double r3(double v) { return Math.round(v * 1000) / 1000.0; }

    /** Replace lines [L0, L1] by the new ones, save, keep bookmarks pointing to the same places, reopen. */
    static void apply(MainActivity a, int L0, int L1, JSONArray res, String msg) throws Exception {
        JSONArray L = a.D.getJSONArray("lines"), N = new JSONArray();
        for (int i = 0; i < L0; i++) N.put(L.opt(i));
        for (int i = 0; i < res.length(); i++) N.put(res.opt(i));
        for (int i = L1 + 1; i < L.length(); i++) N.put(L.opt(i));
        JSONObject nd = new JSONObject(a.D.toString());
        nd.put("lines", N);
        int n = 0;
        for (int i = 0; i < N.length(); i++) { JSONArray x = N.optJSONArray(i); if (x != null) n += x.length(); }
        if (nd.has("n")) nd.put("n", n);
        save(a, nd);
        clearDraft(a);
        int delta = res.length() - (L1 - L0 + 1);
        boolean ch = false;
        for (Features.Bm b : a.bms) {
            if (b.l > L1) { b.l += delta; ch = true; }
            else if (b.l >= L0) { b.l = Math.min(L0 + Math.max(0, res.length() - 1), b.l); ch = true; }
        }
        if (ch) Features.saveBms(a);
        a.toast(msg);
        reopen(a);
    }

    // ================================================================== model choice + run

    /** 17.2: the large Arabic model (GPU, CPU only with a notice) or «نموذج سامسونج» (the phone's own engine, on its AI chip). */
    static final String[] MODELS = {"ar", "samsung"};

    interface Start { void go(String model, String pick); }

    static void alignSheet(MainActivity a, String title, Start start) {
        final int[] mi = {"samsung".equals(a.sp.getString("edModel", "ar")) ? 1 : 0};
        new Sheet(a, title, "approx", (s, b) -> {
            b.addView(Kit.label(a, "النموذج الذي يسمع الصوت", null));
            b.addView(Kit.seg(a, new String[]{"العربي الكبير", "نموذج سامسونج"}, mi[0], false, k -> { mi[0] = k; a.put("edModel", MODELS[k]); s.rebuild(); }));
            if (mi[0] == 0) {
                b.addView(Kit.hint(a, "XLSR-53 العربي الكبير — نفس خطوات AudioStory بالضبط، على كرت الشاشة. الكلام المكتوب غير المقروء: «الأضمن» دائماً."));
                final int[] pr = {"16".equals(ModelStore.gpuPrec(a)) ? 1 : 0};
                b.addView(Kit.label(a, "دقة كرت الشاشة", null));
                b.addView(Kit.seg(a, new String[]{"32 (الأدق)", "16 (أسرع)"}, pr[0], false, k -> { pr[0] = k; a.put("gpuPrec", k == 1 ? "16" : "32"); s.rebuild(); }));
                b.addView(Kit.hint(a, pr[0] == 0 ? "أعلى دقة." : "أخف على كرت الشاشة؛ إن أخرجت أرقاماً تالفة يُكمل بدقة 32 تلقائياً مع إخبارك."));
                String blk = GpuFa.crashBlock(a);
                if (!blk.isEmpty()) b.addView(Kit.hint(a, "⚠️ كرت الشاشة موقوف لهذا التطبيق: " + blk + " — ستعمل المحاذاة على المعالج المركزي مع إشعار. (الإعدادات ⇒ «إعادة تجربة كرت الشاشة»)"));
                ModelStore.M m = ModelStore.AR;
                boolean ok = ModelStore.ready(a, m);
                LinearLayout row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView t = Kit.text(a, "النموذج " + m.name + ": " + (ok ? "منزّل ✓" : "يُنزَّل مرة واحدة (~" + m.approxMB + "MB، يُفضَّل واي فاي)"), 13.6f, ok ? a.th.tx : a.th.mu);
                row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (!ok) {
                    TextView pick = Kit.smallBtn(a, "عندي الملف");
                    pick.setOnClickListener(v -> pickModel(a, m));
                    row.addView(pick);
                }
                row.setLayoutParams(Kit.margins(Kit.mw(), a, 8, 4, 2));
                b.addView(row);
                double av = Onnx.availMB(a);
                if (av >= 0 && av < 900) b.addView(Kit.hint(a, "⚠️ الذاكرة الفارغة قليلة الآن (" + Math.round(av) + "MB) — أغلق التطبيقات الأخرى قبل البدء. إن أُغلق التطبيق فالنص الجديد محفوظ ويمكنك محاذاته مرة أخرى."));
            } else {
                String en = SamsungAlign.engineName(a);
                b.addView(Kit.hint(a, "محرك الكلام الموجود في الهاتف نفسه" + (en.isEmpty() ? "" : " (" + en + ")") + "، يعمل على شريحة الذكاء الاصطناعي بلا إنترنت. يسمع الكلام ويعطي وقت كل كلمة، ثم تُطابَق كلمات النص عليه. يحتاج أندرويد 14 وحزمة اللغة العربية في المحرك؛ وإن نقص شيء يتوقف ويخبرك بالسبب."));
                if (!SamsungAlign.micGranted(a)) b.addView(Kit.hint(a, "يشترط المحرك إذن الميكروفون (لا يُسجَّل أي صوت؛ يسمع ملف القصيدة فقط)."));
            }
            TextView go = Kit.addBtn(a, "ابدأ", "check");
            go.setTextColor(a.th.on);
            go.setBackground(Kit.round(a.th.ac, a.dp(14)));
            go.setOnClickListener(v -> {
                if (mi[0] == 1 && !SamsungAlign.micGranted(a)) {
                    if (android.os.Build.VERSION.SDK_INT >= 23) a.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 6);
                    a.toast("اسمح بإذن الميكروفون ثم اضغط «ابدأ» مرة أخرى");
                    return;
                }
                s.close(); start.go(MODELS[mi[0]], "safe");
            });
            b.addView(go);
        }).show();
    }

    static void pickModel(MainActivity a, ModelStore.M m) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            a.startActivityForResult(i, 81);
            a.toast("اختار الملف " + m.file);
        } catch (Exception e) { a.toast("مش قادر أفتح الملفات: " + e.getMessage()); }
    }

    /** The progress window of a running job (state lives here so a theme change can rebuild the window). */
    static final class Run {
        String what = "بيجهّز…"; double frac = 0; final ArrayList<String> log = new ArrayList<>();
        Sheet sheet; TextView tw, tl; View bar; FrameLayout track; boolean running = true; Aligner al; final AtomicBoolean stop = new AtomicBoolean(false);
        String samsungLang, title = "المحاذاة";
        void cancel() { stop.set(true); if (al != null) al.cancel(); }
    }

    static void runUi(MainActivity a, Run R) {
        R.sheet = new Sheet(a, R.title, "approx", (s, b) -> {
            R.tw = Kit.text(a, R.what, 15.2f, a.th.tx);
            b.addView(R.tw, Kit.margins(Kit.mw(), a, 4, 4, 8));
            FrameLayout track = new FrameLayout(a);
            track.setBackground(Kit.round(a.th.ln, a.dp(4)));
            R.bar = new View(a);
            R.bar.setBackground(Kit.round(a.th.ac, a.dp(4)));
            track.addView(R.bar, new FrameLayout.LayoutParams(0, a.dp(8), Gravity.START));
            b.addView(track, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(8)));
            R.track = track;
            track.post(() -> barW(R));
            R.tl = Kit.text(a, "", 12.5f, a.th.mu);
            R.tl.setLineSpacing(0, 1.25f);
            b.addView(R.tl, Kit.margins(Kit.mw(), a, 10, 4, 8));
            showLog(R);
            TextView st = Kit.addBtn(a, R.running ? "إيقاف" : "إغلاق", "x");
            st.setOnClickListener(v -> { if (R.running) { R.cancel(); R.what = "بيوقف…"; if (R.tw != null) R.tw.setText(R.what); } else s.close(); });
            b.addView(st);
        });
        R.sheet.onClosed = () -> { if (R.running) R.cancel(); };
        R.sheet.show();
    }

    private static void barW(Run R) {
        if (R.bar == null || R.track == null || R.track.getWidth() <= 0) return;
        ViewGroup.LayoutParams lp = R.bar.getLayoutParams();
        lp.width = Math.max(1, (int) (R.track.getWidth() * Math.max(0, Math.min(1, R.frac))));
        R.bar.setLayoutParams(lp);
    }

    private static void showLog(Run R) {
        if (R.tl == null) return;
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, R.log.size() - 10); i < R.log.size(); i++) { if (b.length() > 0) b.append('\n'); b.append(R.log.get(i)); }
        R.tl.setText(b.toString());
    }

    static void upd(MainActivity a, Run R, String what, double f) {
        a.ui.post(() -> {
            if (what != null) R.what = what;
            if (f >= 0) R.frac = f;
            if (R.tw != null) R.tw.setText(R.what);
            barW(R);
        });
    }

    static void logLine(MainActivity a, Run R, String s) { a.ui.post(() -> { R.log.add(s); showLog(R); }); }

    static void finish(MainActivity a, Run R, String what) {
        a.ui.post(() -> { R.running = false; R.what = what; if (R.sheet != null) R.sheet.rebuild(); });
    }

    // ================================================================== registry of aligned verses

    static final String REG = "aligned_v1";

    /** Identity of every verse (its words + which copy of the same words it is), so it survives other edits. */
    static String[] verseKeys(MainActivity a) {
        String[] k = new String[a.p.n];
        java.util.HashMap<String, Integer> seen = new java.util.HashMap<>();
        for (int i = 0; i < a.p.n; i++) {
            if (a.p.words[i] == null) continue;
            String t = Text.nk(a.p.lineText(i));
            int c = seen.merge(t, 1, Integer::sum);
            k[i] = Integer.toHexString(t.hashCode()) + "." + t.length() + "." + c;
        }
        return k;
    }

    static JSONObject reg(MainActivity a) { try { return new JSONObject(a.sp.getString(REG, "{}")); } catch (Exception e) { return new JSONObject(); } }

    static void regAdd(MainActivity a, java.util.List<Integer> lines, String[] keysAfter, String model) {
        try {
            JSONObject r = reg(a);
            long now = System.currentTimeMillis();
            for (int l : lines) if (l >= 0 && l < keysAfter.length && keysAfter[l] != null) r.put(keysAfter[l], new JSONObject().put("t", now).put("m", model));
            a.put(REG, r.toString());
        } catch (Exception ignored) { }
    }

    /** "5–10، 14، 20–22" from verse numbers. */
    static String ranges(java.util.List<Integer> ords) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ords.size(); ) {
            int j = i; while (j + 1 < ords.size() && ords.get(j + 1) == ords.get(j) + 1) j++;
            if (b.length() > 0) b.append("، ");
            b.append(ords.get(i)); if (j > i) b.append("–").append(ords.get(j));
            i = j + 1;
        }
        return b.toString();
    }

    static String modelName(String m) { return "samsung".equals(m) ? "نموذج سامسونج" : "ar".equals(m) ? "العربي" : "both".equals(m) ? "MMS + العربي" : "MMS"; }

    /**
     * Realign these verses (line indexes). Verses already aligned before are listed first, with a choice:
     * realign them too, or leave them and do only the rest.
     */
    static void realign(MainActivity a, java.util.List<Integer> lines, String title) {
        if (a.D == null) { a.toast("النسخة دي من التطبيق مش فيها بيانات التعديل"); return; }
        if (lines.isEmpty()) { a.toast("مفيش أبيات"); return; }
        String[] keys = verseKeys(a);
        JSONObject r = reg(a);
        ArrayList<Integer> done = new ArrayList<>(), doneOrd = new ArrayList<>();
        java.util.HashMap<String, Integer> byModel = new java.util.HashMap<>();
        for (int l : lines) if (keys[l] != null && r.has(keys[l])) { done.add(l); doneOrd.add(a.ordOf[l]); JSONObject x = r.optJSONObject(keys[l]); if (x != null) byModel.merge(x.optString("m", "mms"), 1, Integer::sum); }
        final java.util.List<Integer> all = new ArrayList<>(lines);
        Runnable ask = () -> alignSheet(a, title, (model, pick) -> run(a, chunks(a, all, model), model, pick));
        if (done.isEmpty()) { ask.run(); return; }
        StringBuilder m = new StringBuilder();
        m.append(done.size() == lines.size() ? "كل الأبيات دي" : "الأبيات ").append(done.size() == lines.size() ? "" : ranges(doneOrd)).append(" اتعمل لها محاذاة قبل كده");
        if (!byModel.isEmpty()) { m.append(" ("); boolean f = true; for (java.util.Map.Entry<String, Integer> e : byModel.entrySet()) { if (!f) m.append("، "); f = false; m.append(modelName(e.getKey())); } m.append(")"); }
        m.append(".\nتعيد محاذاتهم ولا تسيبهم؟");
        android.app.AlertDialog.Builder d = new android.app.AlertDialog.Builder(a).setTitle("أبيات اتحاذت قبل كده").setMessage(m.toString());
        d.setPositiveButton("أعيد محاذاتهم", (x, w) -> ask.run());
        if (done.size() < lines.size()) d.setNeutralButton("سيبهم وحاذي الباقي (" + (lines.size() - done.size()) + ")", (x, w) -> {
            final ArrayList<Integer> rest = new ArrayList<>(lines); rest.removeAll(done);
            alignSheet(a, title, (model, pick) -> run(a, chunks(a, rest, model), model, pick));
        });
        d.setNegativeButton("إلغاء", null);
        d.show();
    }

    /**
     * One part of a batch: lines [L0, L1] are saved; lines [L0, A1] are aligned (A1 > L1: the next selected verses go with it as
     * context, so a verse is never squeezed against an old — maybe wrong — start of the verse after it). gaps inside kept.
     */
    static final class Chunk { int L0, L1, A1; JSONArray nl; boolean edited; }

    /** Verses per part: consecutive selected verses are aligned TOGETHER (17.2), so a run of wrong verses can move as one. */
    static final int PART_VERSES = 12, CTX_VERSES = 2;

    static ArrayList<Chunk> chunks(MainActivity a, java.util.List<Integer> lines, String model) {
        java.util.TreeSet<Integer> set = new java.util.TreeSet<>(lines);
        // runs of consecutive verses
        ArrayList<ArrayList<Integer>> runs = new ArrayList<>();
        ArrayList<Integer> cur = null; int lastOrd = -9;
        for (int l : set) {
            if (a.p.words[l] == null) continue;
            int o = a.ordOf[l];
            if (cur == null || o != lastOrd + 1) { cur = new ArrayList<>(); runs.add(cur); }
            cur.add(l); lastOrd = o;
        }
        ArrayList<Chunk> out = new ArrayList<>();
        for (ArrayList<Integer> run : runs) {
            int n = run.size(), parts = (n + PART_VERSES - 1) / PART_VERSES, per = (n + parts - 1) / parts; // even parts
            for (int i = 0; i < n; i += per) {
                int j = Math.min(n, i + per) - 1;
                Chunk c = new Chunk(); c.L0 = run.get(i); c.L1 = run.get(j);
                c.A1 = j + 1 < n ? run.get(Math.min(n - 1, j + CTX_VERSES)) : c.L1;
                out.add(c);
            }
        }
        for (Chunk x : out) x.nl = linesJson(a, x.L0, x.A1);
        return out;
    }

    static JSONArray linesJson(MainActivity a, int L0, int L1) {
        JSONArray nl = new JSONArray();
        for (int i = L0; i <= L1; i++) {
            if (a.p.words[i] == null) { nl.put(JSONObject.NULL); continue; }
            JSONArray w = new JSONArray(); for (String y : a.p.words[i]) w.put(y); nl.put(w);
        }
        return nl;
    }

    // ================================================================== the batch engine

    /** Result of one part (filled on the UI thread, read by the worker). stl = per line [ok, un, fb]. */
    static final class Res { JSONArray lines, stl; JSONObject st; String err; }

    interface Logger { void line(String s); }

    /** [ok, un, fb] of lines [from, to) of a result. */
    private static int[] ownStat(Res r, int from, int to) {
        int[] c = new int[3];
        if (r.stl == null) return null;
        for (int i = from; i < to && i < r.stl.length(); i++) { JSONArray x = r.stl.optJSONArray(i); if (x != null) for (int k = 0; k < 3; k++) c[k] += x.optInt(k); }
        return c;
    }

    private static JSONArray slice(JSONArray x, int from, int to) { JSONArray o = new JSONArray(); for (int i = from; i < to; i++) o.put(x.opt(i)); return o; }

    /** One alignment of lines (JSON) over audio [r0, r1] seconds, words kept in [lo, hi]. Worker thread. */
    private static Res alignOnce(MainActivity a, Run R, String model, String pick, JSONArray nl, double r0, double r1, double lo, Double hi,
                                 boolean keep, int threads, String lab, double base, double span1, boolean verbose) throws Exception {
        upd(a, R, lab + ": تجهيز الصوت…", base);
        final String audioUri = a.audioUri;
        Pcm.Info pcm = Pcm.decodeRegion(a, audioUri, r0, r1, null, R.stop);
        if (R.stop.get()) throw new InterruptedException("__STOP__");
        if ("samsung".equals(model)) {
            upd(a, R, lab + ": نموذج سامسونج يسمع…", base + span1 * 0.1);
            if (R.samsungLang == null) {
                R.samsungLang = SamsungAlign.check(a);
                String en = SamsungAlign.engineName(a);
                logLine(a, R, "✅ نموذج سامسونج جاهز" + (en.isEmpty() ? "" : " (" + en + ")") + " — اللغة " + R.samsungLang);
            }
            byte[] raw = Pcm.read(pcm.raw, 0, (int) pcm.n);
            Res r = SamsungAlign.align(a, R.samsungLang, raw, pcm.base / 16000.0, nl, lo, hi != null ? hi : r1, R.stop, verbose ? s -> logLine(a, R, s) : null);
            upd(a, R, null, base + span1);
            return r;
        }
        JSONObject job = new JSONObject();
        job.put("model", "ar").put("pick", "safe").put("lines", nl).put("r0", pcm.base).put("r1", pcm.base + pcm.n).put("prevS", lo).put("keep", keep);
        if (hi != null) job.put("nextS", hi.doubleValue());
        final Res res = new Res();
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        a.ui.post(() -> {
            if (R.stop.get()) { res.err = "__STOP__"; latch.countDown(); return; }
            R.al = new Aligner(a);
            R.al.start(pcm, job, threads, new Aligner.Cb() {
                @Override public void log(String s) { if (verbose || s.startsWith("⚠️") || s.startsWith("✅ النموذج")) { R.log.add(s); showLog(R); } }
                @Override public void progress(String what, double f) { upd(a, R, lab + ": " + what, base + span1 * Math.max(0, Math.min(1, f))); }
                @Override public void done(JSONArray lines, JSONObject st) { res.lines = lines; res.st = st == null ? null : st.optJSONObject("st"); res.stl = st == null ? null : st.optJSONArray("stl"); latch.countDown(); }
                @Override public void failed(String why) { res.err = why == null ? "?" : why; latch.countDown(); }
            });
        });
        // wait for this part (stopping is checked every second; a part that never answers is given up after 30 minutes)
        long waited = 0;
        while (!latch.await(1, java.util.concurrent.TimeUnit.SECONDS)) {
            if (R.stop.get() && R.al != null) R.al.cancel();
            if (++waited > 1800) { a.ui.post(() -> { if (R.al != null) R.al.cancel(); }); throw new IllegalStateException("هذا الجزء لم يردّ"); }
        }
        if ("__STOP__".equals(res.err)) throw new InterruptedException("__STOP__");
        if (res.err != null) throw new IllegalStateException(res.err.length() > 300 ? res.err.substring(0, 300) : res.err);
        return res;
    }

    /** First and last line with words in [L0, L1], or null. */
    private static int prevVerseLine(MainActivity a, int L) { for (int i = L - 1; i >= 0; i--) if (a.p.words[i] != null) return i; return -1; }
    private static int nextVerseLine(MainActivity a, int L) { for (int i = L + 1; i < a.p.n; i++) if (a.p.words[i] != null) return i; return -1; }

    /**
     * Runs the parts one after the other. Every finished part is SAVED right away (so if the app closes, what was done stays done),
     * and its verses go to the registry. One undo step for the whole batch. At the end the reader reopens with the new timings.
     * 17.2: consecutive verses are aligned together (up to 12 per part, with the next 2 as context, a part is clamped only by verses
     * that were NOT chosen); a part whose words were mostly not heard is tried once more with the verses around it, and the better
     * result is kept.
     */
    static void run(MainActivity a, ArrayList<Chunk> parts, String model, String pick) {
        final Run R = new Run();
        runUi(a, R);
        final String audioUri = a.audioUri;
        final int nParts = parts.size();
        int nv0 = 0; for (Chunk c : parts) for (int i = c.L0; i <= c.L1; i++) if (a.p.words[i] != null) nv0++;
        final int nVerses = nv0;
        final java.util.HashSet<Integer> chosen = new java.util.HashSet<>();
        for (Chunk c : parts) for (int i = c.L0; i <= c.A1; i++) chosen.add(i);
        new Thread(() -> {
            int saved = 0, savedVerses = 0, fails = 0, inRow = 0;
            boolean stopped = false;
            try {
                if (!"samsung".equals(model)) {
                    ModelStore.M m = ModelStore.AR;
                    if (!ModelStore.ready(a, m)) {
                        logLine(a, R, "📥 تنزيل النموذج " + m.name + " (مرة واحدة)…");
                        ModelStore.download(a, m, (w, f) -> upd(a, R, w, f), R.stop);
                        logLine(a, R, "✅ النموذج " + m.name + " نُزِّل وتم التحقق من سلامته");
                    }
                }
                double total = Pcm.duration(a, audioUri);
                if (!(total > 0)) total = Double.MAX_VALUE;
                int threads = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors()));
                boolean keep = true; // the model stays loaded between parts; unloaded once at the end
                for (int pi = 0; pi < nParts; pi++) {
                    if (R.stop.get()) { stopped = true; break; }
                    Chunk c = parts.get(pi);
                    final int o0 = a.ordOf[c.L0], o1 = a.ordOf[c.L1];
                    final String lab = nParts > 1 ? "(" + (pi + 1) + "/" + nParts + ") " + (o0 == o1 ? "البيت " + o0 : "الأبيات " + o0 + "–" + o1) : (o0 == o1 ? "البيت " + o0 : "الأبيات " + o0 + "–" + o1);
                    final double base = pi / (double) nParts, span1 = 1.0 / nParts;
                    try {
                        int own = c.A1 > c.L1 ? c.L1 - c.L0 + 1 : c.nl.length();
                        Res res;
                        {
                            double[] sp = span(a, c.L0, c.A1), pw = prevWord(a, c.L0);
                            Double nx = nextStart(a, c.A1);
                            boolean ctxAfter = c.A1 > c.L1;
                            double lo = pw != null ? pw[0] : 0;
                            double r0 = Math.max(0, Math.min(pw != null ? pw[1] - 0.2 : 0, (Double.isNaN(sp[0]) ? lo : sp[0]) - 0.5));
                            double end = nx != null ? nx : (Double.isNaN(sp[1]) ? r0 + 30 : sp[1] + 3);
                            if (!Double.isNaN(sp[1])) end = Math.max(end, sp[1]);
                            // the verses after the part are context (their old times may be wrong): more audio, no clamp at them
                            double r1 = Math.min(total, end + (ctxAfter ? 4 : 0.2));
                            if (r1 - r0 < 0.5) throw new IllegalStateException("هذا الجزء من الصوت قصير جداً");
                            res = alignOnce(a, R, model, pick, c.nl, r0, r1, lo, ctxAfter ? null : nx, keep, threads, lab, base, span1 * (c.edited ? 1 : 0.85), nParts == 1);
                            if (res.lines.length() != c.nl.length() || countWords(res.lines) != countWords(c.nl)) throw new IllegalStateException("عدد الكلمات اختلف");
                        }
                        // mostly not heard ⇒ once more with the verses around the part as context; keep the better one
                        int[] st0 = ownStat(res, 0, own);
                        int tot0 = st0 == null ? 0 : st0[0] + st0[1] + st0[2];
                        if (!c.edited && st0 != null && tot0 >= 4 && (st0[1] + st0[2]) > 0.35 * tot0) {
                            int pL = prevVerseLine(a, c.L0), nL = nextVerseLine(a, c.A1);
                            int B0 = pL >= 0 && !chosen.contains(pL) ? pL : c.L0, B1 = nL >= 0 && !chosen.contains(nL) ? nL : c.A1;
                            if (B0 != c.L0 || B1 != c.A1 || c.A1 == c.L1) {
                                logLine(a, R, "↻ " + lab + ": كلمات كثيرة لم تُسمع (" + (st0[1] + st0[2]) + " من " + tot0 + ") — إعادة بسياق أوسع");
                                JSONArray nl2 = linesJson(a, B0, B1);
                                double[] sp = span(a, B0, B1), pw = prevWord(a, B0);
                                Double nx = nextStart(a, B1);
                                double lo = pw != null ? pw[0] : 0;
                                double r0 = Math.max(0, Math.min(pw != null ? pw[1] - 0.2 : 0, (Double.isNaN(sp[0]) ? lo : sp[0]) - 1.5));
                                double end = nx != null ? nx : (Double.isNaN(sp[1]) ? r0 + 30 : sp[1] + 3);
                                if (!Double.isNaN(sp[1])) end = Math.max(end, sp[1]);
                                double r1 = Math.min(total, end + 1.5);
                                try {
                                    Res r2 = alignOnce(a, R, model, pick, nl2, r0, r1, lo, nx, keep, threads, lab + " ↻", base + span1 * 0.85, span1 * 0.15, false);
                                    int off = c.L0 - B0;
                                    int[] st1 = ownStat(r2, off, off + own);
                                    if (st1 != null && r2.lines.length() == nl2.length() && (st1[1] + st1[2]) < (st0[1] + st0[2])) {
                                        // keep the part's own lines from the wider try (the context verses before it are not touched)
                                        Res k = new Res(); k.lines = slice(r2.lines, off, off + (c.A1 - c.L0 + 1)); k.stl = slice(r2.stl, off, off + (c.A1 - c.L0 + 1));
                                        k.st = new JSONObject().put("ok", st1[0]).put("un", st1[1]).put("fb", st1[2]);
                                        if (k.lines.length() == c.nl.length() && countWords(k.lines) == countWords(c.nl)) { res = k; logLine(a, R, "✓ " + lab + ": السياق الأوسع أفضل (" + (st1[1] + st1[2]) + " بدلاً من " + (st0[1] + st0[2]) + ")"); }
                                    } else logLine(a, R, "• " + lab + ": النتيجة الأولى أفضل وبقيت");
                                } catch (InterruptedException ie) { throw ie; }
                                catch (Exception e2) { logLine(a, R, "• " + lab + ": إعادة السياق الأوسع لم تكتمل (" + e2.getMessage() + ") — بقيت النتيجة الأولى"); }
                            }
                        }
                        // save this part NOW (its own verses only; the context verses after it are aligned again with the next part)
                        int[] stOwn = ownStat(res, 0, own);
                        final JSONArray ownLines = c.A1 > c.L1 ? slice(res.lines, 0, own) : res.lines;
                        final Chunk fc = c; final boolean first = saved == 0;
                        final Exception[] se = {null};
                        final java.util.concurrent.CountDownLatch sl = new java.util.concurrent.CountDownLatch(1);
                        a.ui.post(() -> { try { applyPart(a, fc, ownLines, first, model); } catch (Exception e) { se[0] = e; } sl.countDown(); });
                        sl.await();
                        if (se[0] != null) throw se[0];
                        saved++; inRow = 0;
                        int vv = 0; for (int i = c.L0; i <= c.L1; i++) if (a.p.words[i] != null) vv++;
                        savedVerses += vv;
                        int ok = stOwn != null ? stOwn[0] : res.st != null ? res.st.optInt("ok") : 0, un = stOwn != null ? stOwn[1] : res.st != null ? res.st.optInt("un") : 0, fb = stOwn != null ? stOwn[2] : res.st != null ? res.st.optInt("fb") : 0;
                        logLine(a, R, "✅ " + lab + " — " + ok + " كلمة" + (un > 0 ? "، " + un + " غير مقروءة" : "") + (fb > 0 ? "، " + fb + " احتياطي" : "") + " — حُفظ");
                    } catch (InterruptedException ie) {
                        stopped = true; break;
                    } catch (Exception e) {
                        fails++; inRow++;
                        logLine(a, R, "⚠️ " + lab + ": " + e.getMessage() + " — لم يتغيّر");
                        // نموذج سامسونج صارم: أي خطأ في المحرك نفسه يوقف الكل بسببه
                        if (e instanceof SamsungAlign.Err && !String.valueOf(e.getMessage()).startsWith("الكلام الذي سمعه")) { logLine(a, R, "⛔ توقف: " + e.getMessage()); break; }
                        if (inRow >= 2 && pi < nParts - 1) { logLine(a, R, "⚠️ توقف بعد خطأين متتاليين — ما حُفظ بقي محفوظاً"); break; }
                    }
                }
            } catch (Throwable e) {
                boolean st = R.stop.get() || (e.getMessage() != null && e.getMessage().contains("__STOP__"));
                if (!st) logLine(a, R, "⚠️ " + e.getMessage());
                stopped = stopped || st;
            } finally {
                ModelStore.unload();
            }
            final int sv = saved, svv = savedVerses, fl = fails; final boolean stp = stopped;
            a.ui.post(() -> {
                R.running = false;
                String m = sv == 0 ? (stp ? "توقف — لم يتغيّر شيء" : "لم يكتمل — لم يتغيّر شيء")
                        : "حُفظ " + svv + " من " + nVerses + " بيتاً" + (stp ? " (توقف قبل الباقي)" : fl > 0 ? " (" + fl + " جزء لم يكتمل)" : "");
                R.what = m;
                if (R.sheet != null) R.sheet.rebuild();
                if (sv > 0) {
                    a.toast(m);
                    if (!stp && fl == 0 && R.sheet != null) R.sheet.close();
                    reopen(a);
                }
            });
        }, "h2a-align").start();
    }

    /** Save one finished part into the poem right away (UI thread). The reader is refreshed once at the end. */
    static void applyPart(MainActivity a, Chunk c, JSONArray res, boolean first, String model) throws Exception {
        JSONArray L = a.D.getJSONArray("lines"), N = new JSONArray();
        for (int i = 0; i < c.L0; i++) N.put(L.opt(i));
        for (int i = 0; i < res.length(); i++) N.put(res.opt(i));
        for (int i = c.L1 + 1; i < L.length(); i++) N.put(L.opt(i));
        JSONObject nd = new JSONObject(a.D.toString());
        nd.put("lines", N);
        int n = 0;
        for (int i = 0; i < N.length(); i++) { JSONArray x = N.optJSONArray(i); if (x != null) n += x.length(); }
        if (nd.has("n")) nd.put("n", n);
        save(a, nd, first);
        a.D = nd;
        int delta = res.length() - (c.L1 - c.L0 + 1);
        if (c.edited) {
            clearDraft(a);
            boolean ch = false;
            for (Features.Bm b : a.bms) {
                if (b.l > c.L1) { b.l += delta; ch = true; }
                else if (b.l >= c.L0) { b.l = Math.min(c.L0 + Math.max(0, res.length() - 1), b.l); ch = true; }
            }
            if (ch) Features.saveBms(a);
        }
        // registry: keys of the verses as they are now (an edited part may change words/lines)
        if (delta == 0) {
            ArrayList<Integer> ls = new ArrayList<>();
            for (int i = c.L0; i <= c.L1; i++) ls.add(i);
            if (c.edited) {
                // the words changed: keys from the new text
                String[] k = new String[a.p.n];
                java.util.HashMap<String, Integer> seen = new java.util.HashMap<>();
                for (int i = 0; i < N.length() && i < k.length; i++) {
                    JSONArray x = N.optJSONArray(i);
                    if (x == null || x.length() == 0) continue;
                    StringBuilder t = new StringBuilder(); for (int q = 0; q < x.length(); q++) { if (q > 0) t.append(' '); t.append(x.getJSONArray(q).optString(0, "")); }
                    String nk = Text.nk(t.toString());
                    int cc = seen.merge(nk, 1, Integer::sum);
                    k[i] = Integer.toHexString(nk.hashCode()) + "." + nk.length() + "." + cc;
                }
                regAdd(a, ls, k, model);
            } else regAdd(a, ls, verseKeys(a), model);
        }
    }

    // ================================================================== picked files + export

    static void onResult(MainActivity a, int req, int res, Intent data) {
        if (res != android.app.Activity.RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        if (req == 82) { writeHtml(a, u); return; }
        if (req != 81) return;
        final ModelStore.M m = ModelStore.AR;
        final Run R = new Run();
        runUi(a, R);
        new Thread(() -> {
            try {
                ModelStore.adopt(a, m, u, (w, f) -> upd(a, R, w, f), R.stop);
                finish(a, R, "✅ موديل " + m.name + " جاهز — ارجع لتعديل النص واضغط «احفظ وحاذي»");
            } catch (Throwable e) {
                finish(a, R, "⚠️ " + e.getMessage());
            }
        }, "h2a-adopt").start();
    }

    static boolean canExport(Context c) {
        try (InputStream in = c.getAssets().open("page.html")) { return in.read() >= 0; } catch (Exception e) { return false; }
    }

    static void exportHtml(MainActivity a) {
        if (a.D == null || !canExport(a)) { a.toast("النسخة دي من التطبيق مش فيها قالب الصفحة — اعمل التطبيق تاني بالمحوّل الجديد"); return; }
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/html");
            String t = a.D.optString("title", "poem").replaceAll("[\\\\/:*?\"<>|]+", "_").trim();
            i.putExtra(Intent.EXTRA_TITLE, (t.isEmpty() ? "poem" : t) + ".html");
            a.startActivityForResult(i, 82);
        } catch (Exception e) { a.toast("مش قادر أحفظ: " + e.getMessage()); }
    }

    static final String AUDIO_MARK = "<!--__AUDIO_BLOCKS__-->", D_MARK = "__POEM_D_JSON__";

    /** Same JSON text as JSON.stringify(D).replace(/</g, '\\u003c') in AudioStory. */
    static String dJson(JSONObject d) { return d.toString().replace("\\/", "/").replace("<", "\\u003c"); }

    private static void writeHtml(MainActivity a, Uri u) {
        final JSONObject d = a.D;
        final String audioUri = a.audioUri;
        a.toast("بيحفظ الملف…");
        new Thread(() -> {
            String err = null;
            try (OutputStream os0 = a.getContentResolver().openOutputStream(u, "w")) {
                if (os0 == null) throw new IllegalStateException("مش قادر أكتب الملف");
                java.io.BufferedOutputStream os = new java.io.BufferedOutputStream(os0, 1 << 20);
                String page;
                try (InputStream in = a.getAssets().open("page.html")) { page = readAll(in); }
                String mime = "audio/mpeg";
                try (InputStream in = a.getAssets().open("audio.mime")) { String m = readAll(in).trim(); if (!m.isEmpty()) mime = m; } catch (Exception ignored) { }
                int di = page.indexOf(D_MARK);
                if (di < 0) throw new IllegalStateException("قالب الصفحة ناقص");
                page = page.substring(0, di) + dJson(d) + page.substring(di + D_MARK.length());
                int ai = page.indexOf(AUDIO_MARK);
                String head = ai >= 0 ? page.substring(0, ai) : page, tail = ai >= 0 ? page.substring(ai + AUDIO_MARK.length()) : "";
                os.write(head.getBytes("UTF-8"));
                if (ai >= 0) {
                    Pcm.Src src = Pcm.open(a, audioUri);
                    try (InputStream in = new java.io.FileInputStream(src.fd)) {
                        if (src.off > 0) { long sk = src.off; while (sk > 0) { long k = in.skip(sk); if (k <= 0) break; sk -= k; } }
                        // نفس AudioStory بالظبط: حتت 12MB، كل حتة <script type="text/plain" class="ad" data-m="…">base64</script>\n
                        final int SL = 12 * 1024 * 1024;
                        byte[] buf = new byte[SL];
                        long left = src.len;
                        while (left > 0) {
                            int want = (int) Math.min(SL, left), got = 0;
                            while (got < want) { int n = in.read(buf, got, want - got); if (n <= 0) break; got += n; }
                            if (got <= 0) break;
                            os.write(("<script type=\"text/plain\" class=\"ad\" data-m=\"" + mime + "\">").getBytes("UTF-8"));
                            final int CH = 3 * 262144;
                            for (int o = 0; o < got; o += CH) { int n = Math.min(CH, got - o); os.write(android.util.Base64.encodeToString(buf, o, n, android.util.Base64.NO_WRAP).getBytes("US-ASCII")); }
                            os.write("</script>\n".getBytes("UTF-8"));
                            left -= got;
                        }
                    } finally { src.close(); }
                }
                os.write(tail.getBytes("UTF-8"));
                os.flush();
            } catch (Throwable e) { err = e.getMessage(); }
            final String e2 = err;
            a.ui.post(() -> a.toast(e2 == null ? "اتحفظ ملف HTML (نفس صيغة AudioStory)" : "ماتحفظش: " + e2));
        }, "h2a-export").start();
    }

    // ================================================================== settings section

    static void settingsSection(MainActivity a, LinearLayout b) {
        b.addView(Kit.hint(a, "لتعديل كلام سطر: اسحب على السطر يمين/شمال ⇒ «تعديل النص». " + (edited(a) ? "النص الحالي متعدّل." : "النص الحالي هو الأصلي.")));
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        if (canUndo(a)) { TextView u = Kit.smallBtn(a, "تراجع عن آخر تعديل"); u.setOnClickListener(v -> undo(a)); row.addView(u, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); }
        if (edited(a)) { TextView o = Kit.smallBtn(a, "رجوع للنص الأصلي"); o.setOnClickListener(v -> resetOriginal(a)); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); lp.setMarginStart(a.dp(8)); row.addView(o, lp); }
        if (row.getChildCount() > 0) b.addView(row, Kit.margins(Kit.mw(), a, 6, 0, 4));
        TextView sc = Kit.addBtn(a, "مسح شامل لمناطق الخلل بين الصوت والكلام", "search");
        sc.setOnClickListener(v -> Scan.scanSheet(a));
        b.addView(sc);
        JSONObject sv = Scan.saved(a);
        JSONArray si = sv != null ? sv.optJSONArray("items") : null;
        TextView sl = Kit.addBtn(a, "مناطق الخلل" + (sv == null ? " (لم يُجرَ مسح بعد)" : " (" + (si == null ? 0 : si.length()) + ") — " + Scan.when(sv.optLong("date", 0))), "approx");
        sl.setOnClickListener(v -> Scan.listSheet(a));
        b.addView(sl);
        int nreg = reg(a).length();
        if (nreg > 0) {
            TextView cr = Kit.smallBtn(a, "سجل الأبيات اللي اتحاذت (" + nreg + ") — امسحه");
            cr.setOnClickListener(v -> { a.put(REG, "{}"); a.toast("اتمسح السجل"); });
            b.addView(cr, Kit.margins(Kit.mw(), a, 6, 0, 4));
        }
        TextView ex = Kit.addBtn(a, "تصدير ملف HTML (نفس صيغة AudioStory)", "download");
        ex.setOnClickListener(v -> exportHtml(a));
        b.addView(ex);
        b.addView(Kit.label(a, "دقة كرت الشاشة في المحاذاة", null));
        final int[] pr = {"16".equals(ModelStore.gpuPrec(a)) ? 1 : 0};
        b.addView(Kit.seg(a, new String[]{"32 (الأدق)", "16 (أسرع)"}, pr[0], false, k -> { pr[0] = k; a.put("gpuPrec", k == 1 ? "16" : "32"); }));
        String blk = GpuFa.crashBlock(a);
        if (!blk.isEmpty()) {
            TextView ub = Kit.smallBtn(a, "إعادة تجربة كرت الشاشة (موقوف: " + blk + ")");
            ub.setOnClickListener(v -> { GpuFa.unblock(a); a.toast("سيُجرَّب كرت الشاشة في المحاذاة القادمة"); });
            b.addView(ub, Kit.margins(Kit.mw(), a, 6, 0, 4));
        }
        long mb = ModelStore.downloadedBytes(a, ModelStore.AR) >> 20;
        // files of the old MMS model (versions before 17.2) are removed too
        java.io.File old = new java.io.File(a.getFilesDir(), "models/mms");
        long oldB = 0; java.io.File[] of = old.listFiles(); if (of != null) for (java.io.File f : of) oldB += f.length();
        mb += oldB >> 20;
        if (mb > 0) {
            TextView dm = Kit.addBtn(a, "حذف النموذج المنزّل ونسخة كرت الشاشة (" + mb + "MB)", "trash");
            dm.setOnClickListener(v -> {
                ModelStore.delete(a, ModelStore.AR);
                java.io.File[] f2 = old.listFiles(); if (f2 != null) for (java.io.File f : f2) //noinspection ResultOfMethodCallIgnored
                    f.delete();
                a.toast("حُذف");
            });
            b.addView(dm);
        }
    }
}
