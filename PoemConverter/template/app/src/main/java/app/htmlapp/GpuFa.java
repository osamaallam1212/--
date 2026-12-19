package app.htmlapp;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.StatFs;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 17.2: the Arabic alignment model on the GPU (ncnn + Vulkan) — the same runner and the same protections as AudioStory:
 *  • precision 32 (default: identical to the original model) or 16 (lighter); 16 giving broken numbers ⇒ 32 on the same GPU
 *  • crash guard: a flag is written before every GPU call and removed after it; two sudden closes in a row while it was set
 *    ⇒ the GPU is switched off (CPU with a notice) until the user tries again from the settings
 *  • the GPU copy of the model is made on the phone from the ONNX file once (checked by its fingerprint)
 */
final class GpuFa {
    private GpuFa() {}

    static native String nInfo();
    static native long nLoad(String param, String bin, boolean gpu, int threads, boolean fp16);
    static native float[] nRun(long h, float[] x);
    static native void nFree(long h);

    private static Boolean libOk;
    static String libErr = "";
    static volatile long handle;
    static String loadedParam;
    static boolean loadedFp16;
    static volatile boolean fp16Bad; // 16 gave broken numbers once ⇒ 32 until the app closes

    static synchronized boolean lib() {
        if (libOk != null) return libOk;
        boolean ok;
        try { System.loadLibrary("asgpu"); ok = true; } catch (Throwable e) { libErr = String.valueOf(e.getMessage()); ok = false; }
        libOk = ok;
        return ok;
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("asgpu", Context.MODE_PRIVATE); }

    private static volatile boolean checked;

    /** Non-empty = the GPU is switched off, with the reason. */
    static String crashBlock(Context c) {
        SharedPreferences p = prefs(c);
        if (!checked) {
            checked = true;
            if (p.getBoolean("inflight", false)) {
                int n = p.getInt("crashes", 0) + 1;
                SharedPreferences.Editor e = p.edit().putBoolean("inflight", false).putInt("crashes", n);
                if (n >= 2) e.putString("blocked", "أُغلق التطبيق فجأة مرتين وهو يعمل على كرت الشاشة (" + p.getString("stage", "") + ")");
                e.commit();
            }
        }
        String b = p.getString("blocked", "");
        return b == null ? "" : b;
    }

    static void unblock(Context c) { prefs(c).edit().remove("blocked").putInt("crashes", 0).putBoolean("inflight", false).apply(); }

    interface Job<T> { T run() throws Exception; }

    private static <T> T guarded(Context c, String stage, Job<T> f) throws Exception {
        SharedPreferences p = prefs(c);
        crashBlock(c);
        p.edit().putBoolean("inflight", true).putString("stage", stage).commit();
        boolean ok = false;
        try { T r = f.run(); ok = true; return r; } finally {
            SharedPreferences.Editor e = p.edit().putBoolean("inflight", false);
            if (ok && "run".equals(stage)) e.putInt("crashes", 0);
            e.apply();
        }
    }

    /** {available, name, fp16storage, error...} */
    static JSONObject info(Context c) {
        JSONObject m = new JSONObject();
        try {
            if (!lib()) { m.put("available", false).put("error", "مكتبة كرت الشاشة غير موجودة في هذه النسخة (" + libErr + ")"); return m; }
            JSONObject j = new JSONObject(guarded(c, "info", GpuFa::nInfo));
            m = j;
            int count = j.optInt("count", 0), type = j.optInt("type", -1);
            String blocked = crashBlock(c);
            m.put("blocked", blocked);
            m.put("available", count > 0 && type != 3 && blocked.isEmpty());
            if (count <= 0) m.put("error", "لا يوجد كرت شاشة يدعم Vulkan في هذا الجهاز");
            else if (type == 3) m.put("error", "الـ Vulkan هنا يعمل على المعالج نفسه (ليس كرت شاشة حقيقياً)");
            else if (!blocked.isEmpty()) m.put("error", blocked);
        } catch (Throwable e) { try { m.put("available", false).put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) { } }
        return m;
    }

    static synchronized void free() {
        long h = handle;
        handle = 0; loadedParam = null;
        if (h != 0) try { nFree(h); } catch (Throwable ignored) { }
    }

    /** Loads the GPU copy. fp16=false ⇒ precision 32. Returns the precision that really runs ("fp32" / "fp16"). */
    static synchronized String load(Context c, String param, String bin, int threads, boolean fp16) throws Exception {
        if (!lib()) throw new IllegalStateException("مكتبة كرت الشاشة غير موجودة (" + libErr + ")");
        String blocked = crashBlock(c);
        if (!blocked.isEmpty()) throw new IllegalStateException(blocked);
        boolean want16 = fp16 && !fp16Bad;
        if (handle != 0 && param.equals(loadedParam) && loadedFp16 == want16) return want16 ? "fp16" : "fp32";
        free();
        if (!new File(param).exists() || !new File(bin).exists()) throw new IllegalStateException("ملفات نموذج كرت الشاشة غير موجودة");
        JSONObject inf = new JSONObject(guarded(c, "info", GpuFa::nInfo));
        if (inf.optInt("count", 0) <= 0) throw new IllegalStateException("لا يوجد كرت شاشة يدعم Vulkan في هذا الجهاز");
        if (inf.optInt("type", -1) == 3) throw new IllegalStateException("الـ Vulkan هنا يعمل على المعالج نفسه (ليس كرت شاشة حقيقياً)");
        boolean f16 = want16 && inf.optBoolean("fp16storage", false);
        long h = guarded(c, "load", () -> nLoad(param, bin, true, threads, f16));
        handle = h; loadedParam = param; loadedFp16 = f16;
        return f16 ? "fp16" : "fp32";
    }

    /** x = normalised audio ⇒ {T, K, logits...} */
    static float[] run(Context c, float[] x) throws Exception {
        long h = handle;
        if (h == 0) throw new IllegalStateException("نموذج كرت الشاشة غير محمّل");
        float[] r = guarded(c, "run", () -> nRun(h, x));
        int T = (int) r[0], K = (int) r[1];
        if (T <= 0 || K <= 0 || r.length != 2 + T * K) throw new IllegalStateException("مخرجات كرت الشاشة بشكل غير متوقع");
        if (loadedFp16) for (int i = 2; i < r.length; i += 7) { float v = r[i]; if (Float.isNaN(v) || Float.isInfinite(v)) throw new IllegalStateException("دقة 16 أخرجت أرقاماً تالفة على هذا الكارت"); }
        return r;
    }

    /** The GPU copy next to the ONNX model (made once). Returns {param, bin}. */
    static String[] prepare(Context c, File onnx, File dir, OnnxToNcnn.Progress pr, AtomicBoolean stop) throws Exception {
        JSONObject R;
        try (InputStream in = c.getAssets().open("asgpu/ar.json")) { R = new JSONObject(new String(readAll(in), "UTF-8")); }
        File param = new File(dir, "gpu.param"), bin = new File(dir, "gpu.bin"), ok = new File(dir, "gpu.ok");
        String want = R.getString("binSha256");
        if (param.exists() && bin.exists() && ok.exists() && want.equals(readText(ok)) && bin.length() == R.getLong("binSize"))
            return new String[]{param.getAbsolutePath(), bin.getAbsolutePath()};
        //noinspection ResultOfMethodCallIgnored
        ok.delete();
        //noinspection ResultOfMethodCallIgnored
        bin.delete();
        long need = R.getLong("binSize") + (50L << 20), free;
        try { free = new StatFs(dir.getAbsolutePath()).getAvailableBytes(); } catch (Throwable e) { free = Long.MAX_VALUE; }
        if (free < need) throw new IllegalStateException("المساحة الفارغة لا تكفي لنسخة كرت الشاشة (تحتاج نحو " + (need >> 20) + "MB، والمتاح " + (free >> 20) + "MB)");
        try (InputStream in = c.getAssets().open("asgpu/ar.param"); OutputStream os = new FileOutputStream(param)) { os.write(readAll(in)); }
        File tmp = new File(dir, "gpu.bin.part");
        String sha = OnnxToNcnn.convert(onnx, R, tmp, pr, stop);
        if (!want.equals(sha)) { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); throw new IllegalStateException("نسخة كرت الشاشة خرجت مختلفة عن المتوقع"); }
        if (!tmp.renameTo(bin)) { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); throw new IllegalStateException("تعذّر حفظ نسخة كرت الشاشة"); }
        try (OutputStream os = new FileOutputStream(ok)) { os.write(want.getBytes("UTF-8")); }
        return new String[]{param.getAbsolutePath(), bin.getAbsolutePath()};
    }

    static void deletePrepared(File dir) {
        for (String n : new String[]{"gpu.param", "gpu.bin", "gpu.ok", "gpu.bin.part"}) //noinspection ResultOfMethodCallIgnored
            new File(dir, n).delete();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream(); byte[] x = new byte[1 << 16]; int n;
        while ((n = in.read(x)) > 0) b.write(x, 0, n);
        return b.toByteArray();
    }

    private static String readText(File f) { try { return new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8").trim(); } catch (Exception e) { return ""; } }
}
