package app.htmlapp;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognitionPart;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 17.2 «نموذج سامسونج»: the phone's own on-device speech engine (SpeechRecognizer.createOnDeviceSpeechRecognizer), which runs on the
 * phone's AI chip (NPU) where the maker made it so, offline. It hears the audio of the part (PCM fed through a pipe, Android 13+) and
 * gives the time of every word it heard (Android 14+); the words of the text are then matched to the heard words.
 * Strict: anything missing (engine, Arabic language pack, word times, permission, too few words matched) stops with the reason —
 * it never falls back to another model on its own.
 */
final class SamsungAlign {
    private SamsungAlign() { }
    private static final int SR = 16000;
    private static final Handler main = new Handler(Looper.getMainLooper());

    static final class Err extends Exception { Err(String m) { super(m); } }

    static boolean micGranted(Context c) {
        return Build.VERSION.SDK_INT < 23 || c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    static String engineName(Context c) {
        try {
            int id = Resources.getSystem().getIdentifier("config_defaultOnDeviceSpeechRecognitionService", "string", "android");
            if (id == 0) return "";
            String comp = Resources.getSystem().getString(id);
            ComponentName cn = comp.isEmpty() ? null : ComponentName.unflattenFromString(comp);
            if (cn == null) return "";
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(cn.getPackageName(), 0)));
        } catch (Throwable e) { return ""; }
    }

    private static Intent baseIntent(String lang) {
        Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        if (lang != null && !lang.isEmpty()) it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        it.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        return it;
    }

    /** Checks the engine and finds the Arabic pack installed on the phone. Returns the language tag to use. */
    static String check(Context c) throws Exception {
        if (Build.VERSION.SDK_INT < 34) throw new Err("نموذج سامسونج يحتاج أندرويد 14 أو أحدث (ليعطي توقيت كل كلمة)، وهذا الهاتف بأندرويد " + Build.VERSION.RELEASE);
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) throw new Err("لا يوجد محرك كلام داخلي على هذا الهاتف");
        if (!micGranted(c)) throw new Err("يحتاج المحرك إذن الميكروفون (لا يُسجَّل شيء، المحرك فقط يشترطه) — اسمح به ثم أعد المحاولة");
        final String[] lang = {null}; final String[] err = {null};
        final List<String>[] inst = new List[]{null}, sup = new List[]{null};
        final CountDownLatch l = new CountDownLatch(1);
        final SpeechRecognizer[] rec = {null};
        main.post(() -> {
            try {
                rec[0] = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
                rec[0].checkRecognitionSupport(baseIntent("ar"), c.getMainExecutor(), new RecognitionSupportCallback() {
                    @Override public void onSupportResult(RecognitionSupport s) { inst[0] = s.getInstalledOnDeviceLanguages(); sup[0] = s.getSupportedOnDeviceLanguages(); l.countDown(); }
                    @Override public void onError(int e) { err[0] = errName(e); l.countDown(); }
                });
            } catch (Throwable e) { err[0] = String.valueOf(e.getMessage()); l.countDown(); }
        });
        boolean ok = l.await(10, TimeUnit.SECONDS);
        main.post(() -> { try { if (rec[0] != null) rec[0].destroy(); } catch (Throwable ignored) { } });
        if (!ok) throw new Err("محرك الكلام لم يردّ عند فحص اللغات");
        if (err[0] != null) throw new Err("تعذّر فحص لغات المحرك: " + err[0]);
        if (inst[0] != null) for (String x : inst[0]) if (x != null && x.toLowerCase().startsWith("ar")) { lang[0] = x; break; }
        if (lang[0] == null) {
            boolean can = false;
            if (sup[0] != null) for (String x : sup[0]) if (x != null && x.toLowerCase().startsWith("ar")) { can = true; break; }
            if (!can) throw new Err("محرك الكلام على هذا الهاتف لا يدعم العربية بدون إنترنت");
            main.post(() -> {
                try { SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(c); r.triggerModelDownload(baseIntent("ar"));
                    main.postDelayed(() -> { try { r.destroy(); } catch (Throwable ignored) { } }, 3000); } catch (Throwable ignored) { }
            });
            throw new Err("حزمة اللغة العربية غير منزّلة في محرك الكلام — بدأ النظام تنزيلها الآن؛ أعد المحاولة بعد انتهائه");
        }
        return lang[0];
    }

    // ── one session: the audio goes through a pipe ──
    private static final class Part { final String text; final long ms; final boolean ts; Part(String t, long m, boolean s) { text = t; ms = m; ts = s; } }
    private static final class Sess { volatile boolean done, accepted, segmented, timedOut; volatile int error; volatile String exc; final ArrayList<Part> parts = new ArrayList<>(); }

    private static void collect(Sess s, Bundle b) {
        if (b == null) return;
        boolean got = false;
        try {
            ArrayList<RecognitionPart> ps = b.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart.class);
            if (ps != null && !ps.isEmpty()) {
                synchronized (s) { for (RecognitionPart p : ps) { String t = p.getFormattedText() != null ? p.getFormattedText() : p.getRawText(); t = t == null ? "" : t.trim(); if (!t.isEmpty()) s.parts.add(new Part(t, p.getTimestampMillis(), true)); } }
                got = true;
            }
        } catch (Throwable ignored) { }
        ArrayList<String> rs = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        String txt = rs != null && !rs.isEmpty() && rs.get(0) != null ? rs.get(0).trim() : "";
        synchronized (s) { if (!got && !txt.isEmpty()) for (String w : txt.split("\\s+")) if (!w.isEmpty()) s.parts.add(new Part(w, 0, false)); }
    }

    private static Sess session(Context c, byte[] pcm, int off, int len, String lang, long timeoutMs, AtomicBoolean stop) throws Exception {
        final Sess s = new Sess();
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        final ParcelFileDescriptor readFd = pipe[0], writeFd = pipe[1];
        final CountDownLatch latch = new CountDownLatch(1);
        final SpeechRecognizer[] rec = {null};
        main.post(() -> {
            try {
                SpeechRecognizer r = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
                rec[0] = r;
                r.setRecognitionListener(new RecognitionListener() {
                    @Override public void onReadyForSpeech(Bundle p) { s.accepted = true; }
                    @Override public void onBeginningOfSpeech() { s.accepted = true; }
                    @Override public void onRmsChanged(float v) { }
                    @Override public void onBufferReceived(byte[] b) { }
                    @Override public void onEndOfSpeech() { }
                    @Override public void onError(int e) { s.error = e; latch.countDown(); }
                    @Override public void onResults(Bundle b) { s.accepted = true; collect(s, b); latch.countDown(); }
                    @Override public void onPartialResults(Bundle b) { }
                    @Override public void onEvent(int t, Bundle p) { }
                    @Override public void onSegmentResults(Bundle b) { s.accepted = true; s.segmented = true; collect(s, b); }
                    @Override public void onEndOfSegmentedSession() { s.segmented = true; latch.countDown(); }
                });
                Intent it = baseIntent(lang);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SR);
                it.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
                it.putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true);
                r.startListening(it);
            } catch (Throwable e) { s.exc = String.valueOf(e.getMessage()); latch.countDown(); }
        });
        Thread writer = new Thread(() -> {
            try (OutputStream o = new ParcelFileDescriptor.AutoCloseOutputStream(writeFd)) {
                int p = off, end = off + len;
                while (p < end && !s.done) { int n = Math.min(32000, end - p); o.write(pcm, p, n); p += n; }
            } catch (Exception ignored) { }
        });
        writer.start();
        boolean ok = false;
        long until = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < until) {
            if (latch.await(200, TimeUnit.MILLISECONDS)) { ok = true; break; }
            if (stop.get()) break;
        }
        s.done = true;
        if (!ok && !stop.get()) s.timedOut = true;
        CountDownLatch fin = new CountDownLatch(1);
        main.post(() -> { try { if (rec[0] != null) rec[0].cancel(); } catch (Throwable ignored) { } try { if (rec[0] != null) rec[0].destroy(); } catch (Throwable ignored) { } fin.countDown(); });
        fin.await(3, TimeUnit.SECONDS);
        try { readFd.close(); } catch (Exception ignored) { }
        try { writer.join(2000); } catch (Exception ignored) { }
        return s;
    }

    private static List<Integer> cuts(byte[] pcm, int n, int chunk) {
        ArrayList<Integer> out = new ArrayList<>();
        out.add(0);
        java.nio.ShortBuffer sb = ByteBuffer.wrap(pcm, 0, n * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int pos = 0;
        while (n - pos > chunk) {
            int hi = pos + chunk, lo = Math.max(pos + chunk / 2, hi - 4 * SR), best = hi; double bestE = Double.MAX_VALUE;
            for (int f = lo; f + 320 <= hi; f += 320) { double e = 0; for (int k = 0; k < 320; k += 4) { double v = sb.get(f + k); e += v * v; } if (e < bestE) { bestE = e; best = f + 160; } }
            out.add(best); pos = best;
        }
        out.add(n);
        return out;
    }

    private static double estDur(String w) { return 0.12 + 0.075 * w.length(); }

    static final class Heard { final String w; final double s, e; Heard(String w, double s, double e) { this.w = w; this.s = s; this.e = e; } }

    /** PCM (16 kHz mono int16) ⇒ the words heard, with times in seconds from the start of pcm. */
    static ArrayList<Heard> recognize(Context c, byte[] pcm, String lang, AtomicBoolean stop, Edits.Logger log) throws Exception {
        int n = pcm.length / 2;
        List<Integer> bounds = cuts(pcm, n, 50 * SR);
        ArrayList<Heard> words = new ArrayList<>();
        boolean accepted = false;
        for (int ci = 0; ci < bounds.size() - 1; ci++) {
            int a = bounds.get(ci); final int b = bounds.get(ci + 1); int loops = 0;
            while (b - a > SR / 4 && loops < 6) {
                loops++;
                if (stop.get()) throw new InterruptedException("__STOP__");
                double durS = (b - a) / (double) SR;
                Sess s = session(c, pcm, a * 2, (b - a) * 2, lang, (long) (durS * 2500 + 30000), stop);
                if (stop.get()) throw new InterruptedException("__STOP__");
                if (s.exc != null) throw new Err("توقف محرك الكلام: " + s.exc);
                if (s.accepted) accepted = true;
                ArrayList<Part> ps; synchronized (s) { ps = new ArrayList<>(s.parts); }
                if (s.error != 0 && s.error != SpeechRecognizer.ERROR_NO_MATCH && s.error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT && ps.isEmpty()) {
                    if (s.error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && loops < 4) { Thread.sleep(800); continue; }
                    throw new Err("محرك الكلام: " + errName(s.error));
                }
                if (s.timedOut && ps.isEmpty()) throw new Err("محرك الكلام لم يردّ في الوقت المحدد");
                if (!ps.isEmpty() && !ps.get(0).ts) throw new Err("محرك الكلام لم يُعطِ توقيت الكلمات على هذا الهاتف — لا يمكن المحاذاة به");
                double base = a / (double) SR, dur = (b - a) / (double) SR;
                // times: a segment that restarts from zero is pushed after the one before it
                ArrayList<String> lw = new ArrayList<>(); ArrayList<Double> lt = new ArrayList<>();
                double last = -1, shift = 0;
                for (Part p : ps) {
                    double t = p.ms / 1000.0 + shift;
                    if (last >= 0 && t < last - 0.3) { shift += last + 0.2 - t; t = last + 0.2; }
                    last = t;
                    String[] ws = p.text.split("\\s+"); boolean first = true;
                    for (String w : ws) { if (w.isEmpty()) continue; lw.add(w); lt.add(first ? t : Double.NaN); first = false; }
                }
                double[] ts = new double[lw.size()];
                for (int i = 0; i < ts.length; i++) ts[i] = lt.get(i);
                for (int i = 0; i < ts.length; ) {
                    if (!Double.isNaN(ts[i])) { i++; continue; }
                    int j = i; while (j < ts.length && Double.isNaN(ts[j])) j++;
                    double left = i > 0 ? ts[i - 1] + estDur(lw.get(i - 1)) * 0.5 : 0, right = j < ts.length ? ts[j] : Math.max(left + 0.2 * (j - i), dur);
                    double sp = Math.max(0, right - left);
                    for (int k = i; k < j; k++) ts[k] = left + sp * (k - i) / (j - i);
                    i = j;
                }
                double lastEnd = 0;
                for (int k = 0; k < ts.length; k++) {
                    double st = Math.max(0, Math.min(ts[k], dur)), nx = k + 1 < ts.length ? Math.min(ts[k + 1], dur) : dur;
                    double en = Math.min(st + estDur(lw.get(k)), Math.max(st + 0.08, nx));
                    if (en > dur) en = Math.max(st + 0.05, dur);
                    words.add(new Heard(lw.get(k), base + st, base + en)); lastEnd = en;
                }
                if (!s.segmented && !lw.isEmpty() && dur - lastEnd > 3.0) { a += Math.max(SR / 2, (int) (lastEnd * SR)); continue; }
                break;
            }
        }
        if (!accepted && words.isEmpty()) throw new Err("محرك الكلام رفض الصوت");
        return words;
    }

    private static double sim(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        if (a.equals(b)) return 1;
        // «و/ف/ب/ل/ك + ال» may be heard joined or apart
        int d = Text.lev(a, b);
        return 1 - d / (double) Math.max(a.length(), b.length());
    }

    /**
     * Text words (job lines) ⇒ times. Every text word that matches a heard word takes its time; the words between two matched words
     * share the time between them by their letters. Fewer than 40% matched ⇒ stop with the reason.
     */
    static Edits.Res align(Context c, String lang, byte[] pcm, double off, JSONArray lines, double lo, double hi, AtomicBoolean stop, Edits.Logger log) throws Exception {
        ArrayList<Heard> H = recognize(c, pcm, lang, stop, log);
        ArrayList<String> T = new ArrayList<>();
        for (int i = 0; i < lines.length(); i++) { JSONArray l = lines.optJSONArray(i); if (l == null) continue; for (int k = 0; k < l.length(); k++) T.add(l.getString(k)); }
        int n = T.size(), m = H.size();
        if (n == 0) throw new Err("لا توجد كلمات");
        if (m == 0) throw new Err("محرك الكلام لم يسمع أي كلام في هذا الجزء");
        String[] tk = new String[n], hk = new String[m];
        for (int i = 0; i < n; i++) tk[i] = Text.nk(T.get(i));
        for (int j = 0; j < m; j++) hk[j] = Text.nk(H.get(j).w);
        // global alignment (match ≥ 0.5 similar; skips cost a little), then back-trace
        double[][] D = new double[n + 1][m + 1]; byte[][] B = new byte[n + 1][m + 1];
        final double SKIP = -0.15;
        for (int i = 1; i <= n; i++) { D[i][0] = D[i - 1][0] + SKIP; B[i][0] = 1; }
        for (int j = 1; j <= m; j++) { D[0][j] = D[0][j - 1] + SKIP; B[0][j] = 2; }
        for (int i = 1; i <= n; i++) for (int j = 1; j <= m; j++) {
            double sm = sim(tk[i - 1], hk[j - 1]), best = D[i - 1][j] + SKIP; byte bb = 1;
            if (D[i][j - 1] + SKIP > best) { best = D[i][j - 1] + SKIP; bb = 2; }
            if (sm >= 0.5 && D[i - 1][j - 1] + sm > best) { best = D[i - 1][j - 1] + sm; bb = 3; }
            D[i][j] = best; B[i][j] = bb;
        }
        int[] match = new int[n]; java.util.Arrays.fill(match, -1);
        for (int i = n, j = m; i > 0 || j > 0; ) {
            byte bb = B[i][j];
            if (bb == 3) { match[i - 1] = j - 1; i--; j--; } else if (bb == 1) i--; else j--;
        }
        int ok = 0; for (int x : match) if (x >= 0) ok++;
        if (ok < Math.max(1, Math.ceil(n * 0.4)))
            throw new Err("الكلام الذي سمعه نموذج سامسونج لا يطابق النص (" + ok + " من " + n + " كلمة فقط) — ربما الإلقاء لا يُفهم للمحرك");
        double[] s = new double[n], e = new double[n];
        for (int i = 0; i < n; i++) if (match[i] >= 0) { Heard h = H.get(match[i]); s[i] = off + h.s; e[i] = off + h.e; } else { s[i] = Double.NaN; }
        double total = pcm.length / 2.0 / SR;
        for (int i = 0; i < n; ) {
            if (!Double.isNaN(s[i])) { i++; continue; }
            int j = i; while (j < n && Double.isNaN(s[j])) j++;
            double L = i > 0 ? e[i - 1] : Math.max(lo, off), R = j < n ? s[j] : Math.min(hi, off + total);
            int letters = 0; for (int k = i; k < j; k++) letters += Math.max(1, tk[k].length());
            if (i == 0 && j < n) L = Math.max(L, R - letters * 0.09 - 0.3 * (j - i));     // leading words: just before the first matched one
            if (j == n && i > 0) R = Math.min(R, L + letters * 0.09 + 0.3 * (j - i));     // trailing words: just after the last matched one
            if (R < L) R = L;
            double t = L;
            for (int k = i; k < j; k++) { double d = (R - L) * Math.max(1, tk[k].length()) / letters; s[k] = t; e[k] = t + d; t += d; }
            i = j;
        }
        // in order, inside [lo, hi]
        double prev = lo;
        for (int i = 0; i < n; i++) { s[i] = Math.min(hi, Math.max(prev, s[i])); e[i] = Math.min(hi, Math.max(s[i], e[i])); if (i + 1 < n && e[i] > s[i + 1] && match[i + 1] >= 0) e[i] = Math.max(s[i], s[i + 1]); prev = s[i]; }
        Edits.Res r = new Edits.Res();
        r.lines = new JSONArray(); r.stl = new JSONArray();
        int q = 0;
        for (int i = 0; i < lines.length(); i++) {
            JSONArray l = lines.optJSONArray(i);
            if (l == null) { r.lines.put(JSONObject.NULL); r.stl.put(JSONObject.NULL); continue; }
            JSONArray o = new JSONArray(); int a0 = 0, f0 = 0;
            for (int k = 0; k < l.length(); k++, q++) {
                o.put(new JSONArray().put(l.getString(k)).put(Math.round(s[q] * 1000) / 1000.0).put(Math.round(e[q] * 1000) / 1000.0));
                if (match[q] >= 0) a0++; else f0++;
            }
            r.lines.put(o); r.stl.put(new JSONArray().put(a0).put(0).put(f0));
        }
        r.st = new JSONObject().put("ok", ok).put("un", 0).put("fb", n - ok);
        if (log != null) log.line("🎙️ سمع نموذج سامسونج " + m + " كلمة، وطابق " + ok + " من " + n + " كلمة من النص");
        return r;
    }

    static String errName(int e) {
        switch (e) {
            case 1: return "الشبكة (1)"; case 2: return "مهلة الشبكة (2)"; case 3: return "رفض ملف الصوت (3)"; case 4: return "خطأ في الخادم (4)";
            case 5: return "خطأ في الطلب — المحرك لا يقبل ملف صوت (5)"; case 6: return "لا يوجد كلام (6)"; case 7: return "لا تطابق (7)";
            case 8: return "المحرك مشغول (8)"; case 9: return "لا يوجد إذن الميكروفون (9)"; case 10: return "طلبات كثيرة (10)"; case 11: return "الخدمة أُغلقت (11)";
            case 12: return "اللغة غير مدعومة (12)"; case 13: return "حزمة اللغة غير منزّلة على الهاتف (13)"; case 14: case 15: return "تعذّرت متابعة تنزيل اللغة (" + e + ")";
            default: return "خطأ " + e;
        }
    }
}
