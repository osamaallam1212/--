package app.htmlapp;

import android.app.ActivityManager;
import android.content.Context;
import android.util.Base64;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/** ONNX Runtime session for the alignment model — the same load/run as AudioStory's OnnxFaModule (Kotlin). One model at a time. */
final class Onnx {
    private Onnx() {}
    private static OrtSession session;
    private static String loadedPath;
    private static int loadedThreads;
    private static final Object lock = new Object();

    static double availMB(Context c) {
        try {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) am.getMemoryInfo(mi);
            return mi.availMem / 1048576.0;
        } catch (Throwable e) { return -1; }
    }

    static void load(String path, int threads) throws Exception {
        synchronized (lock) {
            if (session != null && path.equals(loadedPath) && loadedThreads == threads) return;
            unloadLocked();
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(threads);
            opts.setInterOpNumThreads(1);
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            try { opts.addConfigEntry("session.intra_op.allow_spinning", "0"); } catch (Exception ignored) { }
            session = env.createSession(path, opts);
            loadedPath = path;
            loadedThreads = threads;
        }
    }

    /** raw = 16 kHz mono int16 LE ⇒ zero mean, unit variance (the same normalisation as the Kotlin module; also the GPU input). */
    static float[] normalized(byte[] raw) {
        java.nio.ShortBuffer sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int n = sb.remaining();
        if (n < 400) throw new IllegalArgumentException("audio too short");
        float[] x = new float[n];
        double mean = 0;
        for (int i = 0; i < n; i++) { float v = sb.get(i) / 32768f; x[i] = v; mean += v; }
        mean /= n;
        double vr = 0;
        for (int i = 0; i < n; i++) { double d = x[i] - mean; vr += d * d; }
        double sd = Math.sqrt(vr / n + 1e-7);
        for (int i = 0; i < n; i++) x[i] = (float) ((x[i] - mean) / sd);
        return x;
    }

    /** GPU result {T, K, logits...} ⇒ the same JSON as run(). */
    static String json(float[] r) {
        int T = (int) r[0], K = (int) r[1];
        ByteBuffer bb = ByteBuffer.allocate(T * K * 4).order(ByteOrder.LITTLE_ENDIAN);
        bb.asFloatBuffer().put(r, 2, T * K);
        return "{\"T\":" + T + ",\"K\":" + K + ",\"b64\":\"" + Base64.encodeToString(bb.array(), Base64.NO_WRAP) + "\"}";
    }

    /** raw = 16 kHz mono int16 LE ⇒ JSON {T, K, b64 (float32 LE)} on the CPU (ONNX Runtime). */
    static String run(byte[] raw) throws Exception {
        synchronized (lock) {
            OrtSession s = session;
            if (s == null) throw new IllegalStateException("model not loaded");
            float[] x = normalized(raw);
            int n = x.length;
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            long[] shape = new long[]{1L, n};
            String inName = s.getInputNames().contains("input_values") ? "input_values" : null;
            if (inName == null) for (String k : s.getInputNames()) if (!"attention_mask".equals(k)) { inName = k; break; }
            OnnxTensor tIn = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), shape);
            OnnxTensor tMask = null;
            HashMap<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put(inName, tIn);
            if (s.getInputNames().contains("attention_mask")) {
                long[] ones = new long[n];
                java.util.Arrays.fill(ones, 1L);
                tMask = OnnxTensor.createTensor(env, LongBuffer.wrap(ones), shape);
                inputs.put("attention_mask", tMask);
            }
            try (OrtSession.Result res = s.run(inputs)) {
                OnnxTensor out = (OnnxTensor) res.get(0);
                long[] shp = out.getInfo().getShape();
                FloatBuffer fb = out.getFloatBuffer();
                ByteBuffer bb = ByteBuffer.allocate(fb.remaining() * 4).order(ByteOrder.LITTLE_ENDIAN);
                bb.asFloatBuffer().put(fb);
                return "{\"T\":" + shp[shp.length - 2] + ",\"K\":" + shp[shp.length - 1] + ",\"b64\":\"" + Base64.encodeToString(bb.array(), Base64.NO_WRAP) + "\"}";
            } finally {
                tIn.close();
                if (tMask != null) tMask.close();
            }
        }
    }

    static void unload() { synchronized (lock) { unloadLocked(); } }

    static boolean loaded() { synchronized (lock) { return session != null; } }

    private static void unloadLocked() {
        try { if (session != null) session.close(); } catch (Exception ignored) { }
        session = null;
        loadedPath = null;
    }
}
