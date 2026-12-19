package app.htmlapp;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Realigns edited lines with EXACTLY AudioStory's code: assets/align.html holds AudioStory's alignment functions copied verbatim
 * (the Arabic XLSR pipeline, line-start snapping) and, since 17.2, the problem scan. It runs in an invisible WebView used only for
 * computing; the audio comes from the decoded PCM file and the model runs here on the GPU (ncnn + Vulkan) or, with a notice,
 * in ONNX Runtime on the CPU — the same path AudioStory takes on the phone. Nothing here touches the reader until the result is complete and valid.
 */
final class Aligner {
    interface Cb {
        void log(String s);
        void progress(String what, double frac);
        void done(JSONArray lines, JSONObject stat);
        void failed(String why);
    }

    final MainActivity a;
    final AtomicBoolean stop = new AtomicBoolean(false);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView wv;
    private Cb cb;
    private File raw;
    private long base; // index (in the whole audio) of the first sample of the decoded part
    private int threads;
    private boolean finished;

    Aligner(MainActivity a) { this.a = a; }

    void cancel() { stop.set(true); }

    /** Bridge used by align.html (called on the WebView's JavaBridge thread). */
    final class Bridge {
        String pendingJob;
        @JavascriptInterface public void ready() { String j = pendingJob; pendingJob = null; if (j != null) ui.post(() -> { if (wv != null) wv.evaluateJavascript("RUN(" + j + ")", null); }); }
        @JavascriptInterface public void log(String s) { ui.post(() -> { if (cb != null && !finished) cb.log(s); }); }
        @JavascriptInterface public void prog(double f) { ui.post(() -> { if (cb != null && !finished) cb.progress("المحاذاة", f); }); }
        @JavascriptInterface public boolean stopped() { return stop.get(); }
        @JavascriptInterface public String pcm(double start, double count) {
            try { return Base64.encodeToString(Pcm.read(raw, (long) start - base, (int) count), Base64.NO_WRAP); }
            catch (Exception e) { return ""; }
        }
        @JavascriptInterface public String load(String model) {
            try {
                ModelStore.M m = ModelStore.get(model);
                JSONObject r = ModelStore.load(a, m, threads, (w, f) -> ui.post(() -> { if (cb != null) cb.progress(w, f); }), stop);
                return r.put("vocab", ModelStore.vocab(a, m)).put("threads", threads).toString();
            } catch (Throwable e) {
                try { return new JSONObject().put("error", "تعذّر تحميل النموذج: " + e.getMessage()).toString(); } catch (Exception x) { return "{\"error\":\"load\"}"; }
            }
        }
        @JavascriptInterface public String run(String b64) {
            try { return ModelStore.run(a, Base64.decode(b64, Base64.DEFAULT)); }
            catch (Throwable e) { try { return new JSONObject().put("error", String.valueOf(e.getMessage())).toString(); } catch (Exception x) { return "{\"error\":\"run\"}"; } }
        }
        @JavascriptInterface public void unload() { ModelStore.unload(); }
        @JavascriptInterface public void done(String json) {
            ui.post(() -> {
                if (finished) return;
                finished = true;
                try {
                    JSONObject o = new JSONObject(json);
                    JSONArray lines = o.optJSONArray("lines");
                    if (lines == null && !o.has("scan")) throw new IllegalStateException("lines");
                    end();
                    cb.done(lines, o); // the whole answer: st, stl (alignment) or the scan
                } catch (Exception e) { end(); cb.failed("نتيجة المحاذاة مش سليمة: " + e.getMessage()); }
            });
        }
        @JavascriptInterface public void fail(String why) { ui.post(() -> { if (finished) return; finished = true; end(); cb.failed(why); }); }
    }

    private boolean keep; // the next part uses the same model: leave it loaded (the batch unloads at the end)

    private void end() {
        if (!keep) ModelStore.unload();
        if (wv != null) {
            try { a.root.removeView(wv); } catch (Throwable ignored) { }
            try { wv.removeJavascriptInterface("N"); wv.stopLoading(); wv.destroy(); } catch (Throwable ignored) { }
            wv = null;
        }
    }

    /**
     * job: model, pick, lines (array of arrays of words, null for a gap), prevS, nextS (seconds or null). Region is computed here.
     * Must be called on the UI thread after Pcm is ready.
     */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    void start(Pcm.Info pcm, JSONObject job, int threads, Cb cb) {
        this.cb = cb;
        this.raw = pcm.raw;
        this.base = pcm.base;
        this.threads = threads;
        this.keep = job.optBoolean("keep", false);
        try {
            job.put("mean", pcm.mean());
            job.put("gain", pcm.gain());
            wv = new WebView(a);
            WebSettings ws = wv.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setAllowFileAccess(true);
            Bridge br = new Bridge();
            br.pendingJob = job.toString();
            wv.addJavascriptInterface(br, "N");
            // attached (1px, invisible) so the page's timers keep running normally
            wv.setAlpha(0.01f);
            a.root.addView(wv, new android.widget.FrameLayout.LayoutParams(1, 1));
            wv.loadUrl("file:///android_asset/align.html");
        } catch (Throwable e) {
            finished = true;
            end();
            cb.failed("محرّك المحاذاة ماشتغلش: " + e.getMessage());
        }
    }
}
