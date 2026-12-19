package app.htmlapp;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 17.2: one alignment model only — the large Arabic XLSR-53 int8 (parseh/aligner-ar, from jonatasgrosman/wav2vec2-large-xlsr-53-arabic,
 * Apache-2.0), the same file and fingerprint AudioStory uses. Downloaded once (resumes if the connection drops, checked by SHA-256),
 * or taken from a file the user already has.
 * It runs on the GPU (a GPU copy made on the phone once, precision 32 or 16 from the settings); if the GPU cannot run it, on the CPU
 * with a notification, a toast and a log line that give the reason (never silently).
 */
final class ModelStore {
    private ModelStore() {}

    static final class M {
        final String id, name, url, file, sha; final long approxMB;
        M(String id, String name, String url, String file, String sha, long mb) { this.id = id; this.name = name; this.url = url; this.file = file; this.sha = sha; this.approxMB = mb; }
    }

    static final M AR = new M("ar", "العربي الكبير", "https://huggingface.co/parseh/aligner-ar/resolve/main/", "model.int8.onnx",
            "b9829586625dca46c28eaf6654c7e4d6956738eb3b128c77fcb3ef9df31e5b75", 356);

    static M get(String id) { return AR; }

    interface Progress { void at(String what, double frac); }

    static File dir(Context c, M m) { File d = new File(c.getFilesDir(), "models/" + m.id); //noinspection ResultOfMethodCallIgnored
        d.mkdirs(); return d; }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("h2a_models", Context.MODE_PRIVATE); }

    /** Ready to load (model file checked + vocab present)? */
    static boolean ready(Context c, M m) {
        File d = dir(c, m);
        if (!new File(d, "vocab.json").exists()) return false;
        if (new File(d, m.file + ".ok").exists() && new File(d, m.file).exists()) return true;
        return pickedOk(c, m) != null;
    }

    private static Uri pickedOk(Context c, M m) {
        String u = sp(c).getString("pick_" + m.id, null), ok = sp(c).getString("pickok_" + m.id, null);
        if (u == null || ok == null) return null;
        try {
            Uri uri = Uri.parse(u);
            try (ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "r")) {
                if (pfd == null || !ok.equals(String.valueOf(pfd.getStatSize()))) return null;
            }
            return uri;
        } catch (Exception e) { return null; }
    }

    static String sha256(InputStream in, long total, Progress pr, String what, AtomicBoolean stop) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[1 << 20];
        long got = 0, last = 0;
        while (true) {
            if (stop != null && stop.get()) throw new InterruptedException("__STOP__");
            int n = in.read(buf);
            if (n <= 0) break;
            md.update(buf, 0, n);
            got += n;
            long now = System.currentTimeMillis();
            if (pr != null && total > 0 && now - last > 300) { last = now; pr.at(what, Math.min(1, got / (double) total)); }
        }
        StringBuilder b = new StringBuilder();
        for (byte x : md.digest()) b.append(String.format(java.util.Locale.US, "%02x", x));
        return b.toString();
    }

    /** Small file (vocab.json). */
    private static void fetchSmall(String url, File out) throws Exception {
        File part = new File(out.getPath() + ".part");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(20000); h.setReadTimeout(30000); h.setInstanceFollowRedirects(true);
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new IllegalStateException("فشل تنزيل قاموس الموديل (" + code + ")");
            try (InputStream in = h.getInputStream(); OutputStream os = new FileOutputStream(part)) {
                byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) os.write(b, 0, n);
            }
        } finally { h.disconnect(); }
        if (out.exists()) //noinspection ResultOfMethodCallIgnored
            out.delete();
        if (!part.renameTo(out)) throw new IllegalStateException("مش قادر أحفظ قاموس الموديل");
    }

    /** Download the model (resumable) and check it. */
    static void download(Context c, M m, Progress pr, AtomicBoolean stop) throws Exception {
        File d = dir(c, m), vocab = new File(d, "vocab.json"), f = new File(d, m.file), ok = new File(d, m.file + ".ok"), part = new File(d, m.file + ".part");
        if (!vocab.exists()) fetchSmall(m.url + "vocab.json", vocab);
        if (f.exists() && ok.exists()) return;
        Exception lastErr = null;
        boolean done = false;
        for (int attempt = 0; attempt < 8 && !done; attempt++) {
            if (stop.get()) throw new InterruptedException("__STOP__");
            HttpURLConnection h = null;
            try {
                long have = part.exists() ? part.length() : 0;
                h = (HttpURLConnection) new URL(m.url + m.file).openConnection();
                h.setConnectTimeout(20000); h.setReadTimeout(60000); h.setInstanceFollowRedirects(true);
                if (have > 0) h.setRequestProperty("Range", "bytes=" + have + "-");
                int code = h.getResponseCode();
                if (code == 416) { done = true; break; } // already complete
                if (code != 200 && code != 206) throw new IllegalStateException("HTTP " + code);
                boolean append = code == 206;
                if (!append) have = 0;
                long len = h.getContentLengthLong(), total = len > 0 ? have + len : m.approxMB * 1048576L;
                try (InputStream in = h.getInputStream(); OutputStream os = new FileOutputStream(part, append)) {
                    byte[] b = new byte[1 << 16]; int n; long got = have, last = 0;
                    while ((n = in.read(b)) > 0) {
                        if (stop.get()) throw new InterruptedException("__STOP__");
                        os.write(b, 0, n); got += n;
                        long now = System.currentTimeMillis();
                        if (now - last > 300) { last = now; pr.at("تنزيل الموديل " + m.name + " (" + (got >> 20) + " / " + (total >> 20) + " MB)", Math.min(1, got / (double) total)); }
                    }
                }
                done = true;
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                lastErr = e;
                try { Thread.sleep(3000); } catch (InterruptedException ie) { throw new InterruptedException("__STOP__"); }
            } finally { if (h != null) h.disconnect(); }
        }
        if (!done) throw new IllegalStateException("فشل تنزيل الموديل" + (lastErr != null ? ": " + lastErr.getMessage() : ""));
        String hsh;
        try (InputStream in = new FileInputStream(part)) { hsh = sha256(in, part.length(), pr, "التأكد من سلامة الملف", stop); }
        if (!m.sha.equals(hsh)) { //noinspection ResultOfMethodCallIgnored
            part.delete(); throw new IllegalStateException("ملف الموديل اتنزل ناقص أو بايظ — جرّب تاني"); }
        if (f.exists()) //noinspection ResultOfMethodCallIgnored
            f.delete();
        if (!part.renameTo(f)) throw new IllegalStateException("مش قادر أحفظ الموديل");
        try (OutputStream os = new FileOutputStream(ok)) { os.write(m.sha.getBytes("UTF-8")); }
    }

    /** A model file the user picked (e.g. downloaded before, or copied from another app). Checked once by its fingerprint. */
    static void adopt(Context c, M m, Uri uri, Progress pr, AtomicBoolean stop) throws Exception {
        long size;
        try (ParcelFileDescriptor pfd = c.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) throw new IllegalStateException("مش قادر أفتح الملف");
            size = pfd.getStatSize();
        }
        String h;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("مش قادر أقرا الملف");
            h = sha256(in, size, pr, "التأكد إن الملف هو موديل " + m.name, stop);
        }
        if (!m.sha.equals(h)) throw new IllegalStateException("الملف ده مش موديل " + m.name + " (البصمة مختلفة). اختار الملف " + m.file + " الصحيح");
        try { c.getContentResolver().takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
        sp(c).edit().putString("pick_" + m.id, uri.toString()).putString("pickok_" + m.id, String.valueOf(size)).apply();
        File vocab = new File(dir(c, m), "vocab.json");
        if (!vocab.exists()) fetchSmall(m.url + "vocab.json", vocab);
    }

    static String vocab(Context c, M m) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(new File(dir(c, m), "vocab.json").toPath()), "UTF-8");
    }

    private static ParcelFileDescriptor openPfd;
    private static String loadedId, loadedPath, loadedPrec;
    private static int loadedThreads;
    static volatile String ep = "", precision = "", epError = "";

    /** "32" (default) or "16": the GPU precision from the settings. */
    static String gpuPrec(Context c) { return "16".equals(c.getSharedPreferences("h2a", Context.MODE_PRIVATE).getString("gpuPrec", "32")) ? "16" : "32"; }

    /** A path ONNX Runtime and the GPU converter can read: the downloaded file, the picked file in place (/proc/self/fd), or a private copy of it. */
    private static String localPath(Context c, M m, Progress pr, AtomicBoolean stop) throws Exception {
        File d = dir(c, m), f = new File(d, m.file);
        if (f.exists() && new File(d, m.file + ".ok").exists()) return f.getAbsolutePath();
        Uri u = pickedOk(c, m);
        if (u == null) throw new IllegalStateException("النموذج غير منزَّل");
        closePfd();
        try {
            openPfd = c.getContentResolver().openFileDescriptor(u, "r");
            String p = "/proc/self/fd/" + openPfd.getFd();
            try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(p, "r")) { if (r.length() <= 0) throw new IllegalStateException("empty"); }
            return p;
        } catch (Throwable e) { closePfd(); }
        File part = new File(d, m.file + ".part");
        try (InputStream in = c.getContentResolver().openInputStream(u); OutputStream os = new FileOutputStream(part)) {
            if (in == null) throw new IllegalStateException("تعذّرت قراءة ملف النموذج");
            byte[] b = new byte[1 << 20]; int n; long got = 0, total = m.approxMB * 1048576L, last = 0;
            while ((n = in.read(b)) > 0) { if (stop.get()) throw new InterruptedException("__STOP__"); os.write(b, 0, n); got += n;
                long now = System.currentTimeMillis(); if (now - last > 300) { last = now; pr.at("نسخ النموذج إلى التطبيق", Math.min(1, got / (double) total)); } }
        }
        if (f.exists()) //noinspection ResultOfMethodCallIgnored
            f.delete();
        if (!part.renameTo(f)) throw new IllegalStateException("تعذّر حفظ النموذج");
        try (OutputStream os = new FileOutputStream(new File(d, m.file + ".ok"))) { os.write(m.sha.getBytes("UTF-8")); }
        return f.getAbsolutePath();
    }

    private static String gpuParam, gpuBin;

    /** Load: GPU first (precision from the settings); on any GPU failure ⇒ CPU with a notice giving the reason. Returns what runs. */
    static synchronized org.json.JSONObject load(Context c, M m, int threads, Progress pr, AtomicBoolean stop) throws Exception {
        String prec = gpuPrec(c);
        if (m.id.equals(loadedId) && loadedThreads == threads && prec.equals(loadedPrec) && (("gpu".equals(ep) && GpuFa.handle != 0) || ("cpu".equals(ep) && Onnx.loaded())))
            return info(true);
        unload();
        String path = localPath(c, m, pr, stop);
        epError = ""; String note = "";
        try {
            String[] pb = GpuFa.prepare(c, new File(path), dir(c, m), f -> pr.at("تجهيز نسخة كرت الشاشة (مرة واحدة فقط)", f), stop);
            gpuParam = pb[0]; gpuBin = pb[1];
            float[] probe = new float[32000];
            for (int i = 0; i < probe.length; i++) probe[i] = (float) (Math.sin(i * 0.05) * 0.5 + Math.sin(i * 0.013) * 0.3);
            try {
                precision = GpuFa.load(c, gpuParam, gpuBin, threads, "16".equals(prec));
                GpuFa.run(c, probe);
            } catch (Throwable e16) {
                if (!"16".equals(prec) || !GpuFa.crashBlock(c).isEmpty()) throw e16;
                // دقة 16 فشلت ⇒ كرت الشاشة نفسه بدقة 32 (وليس المعالج المركزي)
                GpuFa.fp16Bad = true; GpuFa.free();
                note = "دقة 16 لم تعمل على هذا الكارت (" + e16.getMessage() + ") — تعمل المحاذاة بدقة 32 على كرت الشاشة نفسه";
                precision = GpuFa.load(c, gpuParam, gpuBin, threads, false);
                GpuFa.run(c, probe);
            }
            ep = "gpu";
        } catch (InterruptedException ie) {
            GpuFa.free(); throw ie;
        } catch (Throwable e) {
            if (stop != null && stop.get()) { GpuFa.free(); throw new InterruptedException("__STOP__"); }
            GpuFa.free();
            epError = String.valueOf(e.getMessage());
            Onnx.load(path, threads);
            ep = "cpu"; precision = "int8";
            Notif.cpuFallback(c, epError);
        }
        loadedId = m.id; loadedPath = path; loadedThreads = threads; loadedPrec = prec;
        org.json.JSONObject r = info(false);
        if (!note.isEmpty()) r.put("note", note);
        return r;
    }

    private static org.json.JSONObject info(boolean reused) throws Exception {
        return new org.json.JSONObject().put("ep", ep).put("precision", precision).put("epError", epError).put("reused", reused);
    }

    /** One window of audio (16 kHz int16) ⇒ JSON {T, K, b64}. A GPU failure in the middle: 16 ⇒ 32 on the GPU, else ⇒ CPU (with a notice). */
    static String run(Context c, byte[] raw) throws Exception {
        if ("gpu".equals(ep)) {
            float[] x = Onnx.normalized(raw);
            try { return Onnx.json(GpuFa.run(c, x)); }
            catch (Throwable e) {
                synchronized (ModelStore.class) {
                    if (GpuFa.loadedFp16) {
                        GpuFa.fp16Bad = true; GpuFa.free();
                        precision = GpuFa.load(c, gpuParam, gpuBin, loadedThreads, false);
                        String out = Onnx.json(GpuFa.run(c, x));
                        return out.substring(0, out.length() - 1) + ",\"note\":" + org.json.JSONObject.quote("دقة 16 أخرجت أرقاماً تالفة — أُكمل بدقة 32 على كرت الشاشة") + "}";
                    }
                    GpuFa.free();
                    epError = String.valueOf(e.getMessage());
                    Onnx.load(loadedPath, loadedThreads);
                    ep = "cpu"; precision = "int8";
                    Notif.cpuFallback(c, epError);
                    String out = Onnx.run(raw);
                    return out.substring(0, out.length() - 1) + ",\"note\":" + org.json.JSONObject.quote("cpu:" + epError) + "}";
                }
            }
        }
        return Onnx.run(raw);
    }

    static void closePfd() { try { if (openPfd != null) openPfd.close(); } catch (Exception ignored) { } openPfd = null; }

    static synchronized void unload() { GpuFa.free(); Onnx.unload(); closePfd(); loadedId = null; ep = ""; }

    static boolean has(Context c, M m) { return ready(c, m); }

    static long downloadedBytes(Context c, M m) {
        File f = new File(dir(c, m), m.file), g = new File(dir(c, m), "gpu.bin");
        return (f.exists() ? f.length() : 0) + (g.exists() ? g.length() : 0);
    }

    static void delete(Context c, M m) {
        unload();
        File d = dir(c, m);
        File[] fs = d.listFiles();
        if (fs != null) for (File x : fs) if (!x.getName().equals("vocab.json")) //noinspection ResultOfMethodCallIgnored
            x.delete();
        sp(c).edit().remove("pick_" + m.id).remove("pickok_" + m.id).apply();
    }
}
