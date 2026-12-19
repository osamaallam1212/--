package app.htmlapp;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The embedded audio decoded ONCE to a raw file: 16 kHz mono int16 little-endian (files/pcm16k.raw).
 * Same decoder and the same continuous sinc+Kaiser resampler as AudioStory's native PcmTools (so the samples are the same),
 * plus the same level numbers (sum/min/max) AudioStory uses for its lazyAudio normalisation.
 */
final class Pcm {
    private Pcm() {}
    static final int OUT_RATE = 16000;

    interface Progress { void at(double frac); }

    static final class Info { long n, base; double sum, mn, mx; File raw; double mean() { return n > 0 ? sum / n : 0; }
        double gain() { double m = mean(), pk = Math.max(mx - m, m - mn); return pk > 0.0001 ? Math.min(4, 0.92 / pk) : 1; } }

    static File rawFile(Context c) { return new File(c.getFilesDir(), "pcm16k.raw"); }
    private static File infoFile(Context c) { return new File(c.getFilesDir(), "pcm16k.json"); }

    /** Already decoded (and the audio is the same)? */
    static Info cached(Context c, String srcKey) {
        try {
            File f = infoFile(c), r = rawFile(c);
            if (!f.exists() || !r.exists()) return null;
            JSONObject o = new JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
            if (!srcKey.equals(o.optString("src", ""))) return null;
            Info i = new Info();
            i.n = o.optLong("n", 0); i.sum = o.optDouble("sum", 0); i.mn = o.optDouble("mn", 0); i.mx = o.optDouble("mx", 0); i.raw = r;
            if (i.n <= 0 || r.length() != i.n * 2) return null;
            return i;
        } catch (Exception e) { return null; }
    }

    /** Continuous resampler to 16 kHz (sinc + Kaiser, beta 7) — the same maths as PcmTools.Resampler (single thread). */
    private static final class Resampler {
        final int inRate, step, stepR, taps;
        final boolean pass;
        final double fc;
        final float[][] bank = new float[OUT_RATE][];
        long outCount = 0, i0 = 0, base;
        int rem = 0, bufLen;
        float[] buf;
        float[] ob = new float[16384];

        Resampler(int inRate) {
            this.inRate = inRate;
            pass = inRate == OUT_RATE;
            step = inRate / OUT_RATE;
            stepR = inRate % OUT_RATE;
            double ratio = (double) inRate / OUT_RATE;
            fc = Math.min(1.0, (double) OUT_RATE / inRate) * 0.92;
            taps = (int) Math.ceil(10.0 * Math.max(1.0, ratio));
            base = -(taps - 1);
            buf = new float[taps - 1];
            bufLen = taps - 1;
            if (!pass) { int g = gcd(inRate, OUT_RATE); for (int r = 0; r < OUT_RATE; r += g) filt(r); }
        }

        static int gcd(int a, int b) { while (b != 0) { int t = a % b; a = b; b = t; } return a; }
        static double i0f(double x) { double s = 1, t = 1; for (int k = 1; k < 30; k++) { double q = x / 2.0 / k; t *= q * q; s += t; } return s; }

        float[] filt(int r) {
            if (bank[r] != null) return bank[r];
            double beta = 7.0, ib = i0f(beta), frac = (double) r / OUT_RATE, sum = 0;
            float[] f = new float[2 * taps];
            for (int j = 0; j < 2 * taps; j++) {
                double t = j - taps + 1 - frac, x = t / taps;
                double w = Math.abs(x) >= 1.0 ? 0.0 : i0f(beta * Math.sqrt(1.0 - x * x)) / ib;
                double a = Math.PI * fc * t;
                double v = (t == 0.0 ? fc : fc * Math.sin(a) / a) * w;
                f[j] = (float) v; sum += v;
            }
            for (int j = 0; j < 2 * taps; j++) f[j] = (float) (f[j] / sum);
            bank[r] = f;
            return f;
        }

        void append(float[] x, int n) {
            if (bufLen + n > buf.length) { float[] nb = new float[Math.max(buf.length * 2, bufLen + n)]; System.arraycopy(buf, 0, nb, 0, bufLen); buf = nb; }
            System.arraycopy(x, 0, buf, bufLen, n);
            bufLen += n;
        }

        void room(int k) { if (k > ob.length) { float[] nb = new float[Math.max(k, ob.length * 2)]; System.arraycopy(ob, 0, nb, 0, ob.length); ob = nb; } }

        int push(float[] x, int n, boolean fin) {
            if (pass) { room(n); System.arraycopy(x, 0, ob, 0, n); return n; }
            append(x, n);
            if (!fin && bufLen < inRate * 4) return 0;
            long end = base + bufLen;
            if (fin) append(new float[taps + 1], taps + 1);
            int m = 0; long ii = i0; int rr = rem;
            while (fin ? ii < end : ii + taps < end) { m++; ii += step; rr += stepR; if (rr >= OUT_RATE) { rr -= OUT_RATE; ii++; } }
            room(m + 16);
            long p = outCount * (long) inRate;
            long i = p / OUT_RATE; int r = (int) (p % OUT_RATE);
            for (int q = 0; q < m; q++) {
                float[] f = bank[r];
                int o = (int) (i - taps + 1 - base);
                double acc = 0;
                for (int j = 0; j < f.length; j++) acc += f[j] * buf[o + j];
                ob[q] = (float) acc;
                i += step; r += stepR; if (r >= OUT_RATE) { r -= OUT_RATE; i++; }
            }
            i0 = ii; rem = rr; outCount += m;
            long keep = i0 - taps + 1;
            if (keep > base) { int d = (int) (keep - base); if (d < bufLen) { System.arraycopy(buf, d, buf, 0, bufLen - d); bufLen -= d; } else bufLen = 0; base = keep; }
            return m;
        }
    }

    /** The audio the timings belong to: the embedded one (assets/audio.bin), or — if the app has none — the file the user chose. */
    static final class Src implements java.io.Closeable {
        AssetFileDescriptor afd; android.os.ParcelFileDescriptor pfd; java.io.FileDescriptor fd; long off, len; String key;
        public void close() { try { if (afd != null) afd.close(); } catch (Exception ignored) { } try { if (pfd != null) pfd.close(); } catch (Exception ignored) { } }
    }

    static Src open(Context c, String audioUri) throws Exception {
        Src s = new Src();
        try {
            AssetFileDescriptor afd = c.getAssets().openFd("audio.bin");
            if (afd.getLength() > 0) { s.afd = afd; s.fd = afd.getFileDescriptor(); s.off = afd.getStartOffset(); s.len = afd.getLength(); s.key = "emb:" + s.len; return s; }
            afd.close();
        } catch (Exception ignored) { }
        if (audioUri == null) throw new IllegalStateException("مافيش صوت في التطبيق");
        android.net.Uri u = android.net.Uri.parse(audioUri);
        s.pfd = c.getContentResolver().openFileDescriptor(u, "r");
        if (s.pfd == null) throw new IllegalStateException("مش قادر أفتح ملف الصوت");
        s.fd = s.pfd.getFileDescriptor(); s.off = 0; s.len = s.pfd.getStatSize(); s.key = "uri:" + audioUri + ":" + s.len;
        return s;
    }

    /** Decode the audio ⇒ files/pcm16k.raw (once; reused while the audio is the same). Runs on a background thread. */
    static Info decode(Context c, String audioUri, Progress pr, java.util.concurrent.atomic.AtomicBoolean stop) throws Exception {
        Src afd = open(c, audioUri);
        String srcKey = afd.key;
        Info have = cached(c, srcKey);
        if (have != null) { afd.close(); return have; }
        File tmp = new File(c.getFilesDir(), "pcm16k.part");
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        BufferedOutputStream os = null;
        Info inf = new Info();
        try {
            ex.setDataSource(afd.fd, afd.off, afd.len);
            int track = -1; MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) throw new IllegalStateException("مافيش صوت في الملف");
            ex.selectTrack(track);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0L;
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int ch = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            boolean isFloat = false;
            Resampler rs = null;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            os = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 20);
            byte[] wb = new byte[32768];
            float[] mono = new float[8192];
            boolean inDone = false, outDone = false;
            long lastP = 0;
            while (!outDone) {
                if (stop != null && stop.get()) throw new InterruptedException("__STOP__");
                while (!inDone) {
                    int ii = codec.dequeueInputBuffer(0);
                    if (ii < 0) break;
                    ByteBuffer ib = codec.getInputBuffer(ii);
                    int sz = ib != null ? ex.readSampleData(ib, 0) : -1;
                    if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                    else { codec.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0); ex.advance(); }
                }
                int oi = codec.dequeueOutputBuffer(info, 2000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    isFloat = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                } else if (oi >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        if (rs == null) rs = new Resampler(rate);
                        ob.position(info.offset); ob.limit(info.offset + info.size);
                        ByteBuffer bb = ob.slice().order(ByteOrder.nativeOrder());
                        int cc = Math.max(1, ch);
                        int frames = isFloat ? info.size / 4 / cc : info.size / 2 / cc;
                        if (mono.length < frames) mono = new float[frames];
                        if (isFloat) { java.nio.FloatBuffer fb = bb.asFloatBuffer(); for (int i = 0; i < frames; i++) { float s = 0; for (int k = 0; k < cc; k++) s += fb.get(i * cc + k); mono[i] = s / cc; } }
                        else { java.nio.ShortBuffer sb = bb.asShortBuffer(); for (int i = 0; i < frames; i++) { float s = 0; for (int k = 0; k < cc; k++) s += sb.get(i * cc + k) / 32768f; mono[i] = s / cc; } }
                        wb = flush(rs, rs.push(mono, frames, false), os, wb, inf);
                    }
                    codec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
                long now = System.currentTimeMillis();
                if (pr != null && now - lastP > 400 && durUs > 0) { lastP = now; pr.at(Math.min(0.999, info.presentationTimeUs / (double) durUs)); }
            }
            if (rs != null) wb = flush(rs, rs.push(new float[0], 0, true), os, wb, inf);
            os.close(); os = null;
            File raw = rawFile(c);
            if (raw.exists() && !raw.delete()) throw new IllegalStateException("مش قادر أمسح الملف القديم");
            if (!tmp.renameTo(raw)) throw new IllegalStateException("مش قادر أحفظ الصوت المفكوك");
            inf.raw = raw;
            JSONObject o = new JSONObject();
            o.put("n", inf.n); o.put("sum", inf.sum); o.put("mn", inf.mn); o.put("mx", inf.mx); o.put("src", srcKey);
            try (FileOutputStream fo = new FileOutputStream(infoFile(c))) { fo.write(o.toString().getBytes("UTF-8")); }
            if (pr != null) pr.at(1);
            return inf;
        } finally {
            try { if (os != null) os.close(); } catch (Exception ignored) { }
            try { if (codec != null) codec.stop(); } catch (Exception ignored) { }
            try { if (codec != null) codec.release(); } catch (Exception ignored) { }
            try { ex.release(); } catch (Exception ignored) { }
            try { afd.close(); } catch (Exception ignored) { }
            if (tmp.exists()) //noinspection ResultOfMethodCallIgnored
                tmp.delete();
        }
    }

    /** Length of the audio in seconds (from the file header; no decoding). */
    static double duration(Context c, String audioUri) throws Exception {
        Src a = open(c, audioUri);
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(a.fd, a.off, a.len);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/") && f.containsKey(MediaFormat.KEY_DURATION)) return f.getLong(MediaFormat.KEY_DURATION) / 1e6;
            }
            return -1;
        } finally { try { ex.release(); } catch (Exception ignored) { } a.close(); }
    }

    /**
     * ONLY the part [fromSec, toSec) of the audio ⇒ files/pcm-region.raw (16 kHz mono int16), same decoder and resampler.
     * Starts decoding a little earlier (the decoder and the filter settle) and keeps only the samples of the part,
     * placed on the file's own 16 kHz grid (Info.base = index of the first sample in the whole audio).
     */
    static Info decodeRegion(Context c, String audioUri, double fromSec, double toSec, Progress pr, java.util.concurrent.atomic.AtomicBoolean stop) throws Exception {
        // the older version decoded the whole audio: free that space
        try { //noinspection ResultOfMethodCallIgnored
            rawFile(c).delete(); //noinspection ResultOfMethodCallIgnored
            infoFile(c).delete(); //noinspection ResultOfMethodCallIgnored
            new File(c.getFilesDir(), "pcm16k.part").delete(); } catch (Exception ignored) { }
        Src afd = open(c, audioUri);
        File out = new File(c.getFilesDir(), "pcm-region.raw");
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        BufferedOutputStream os = null;
        Info inf = new Info();
        long startAbs = (long) Math.floor(Math.max(0, fromSec) * OUT_RATE), endAbs = (long) Math.ceil(toSec * OUT_RATE);
        try {
            ex.setDataSource(afd.fd, afd.off, afd.len);
            int track = -1; MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) throw new IllegalStateException("مافيش صوت في الملف");
            ex.selectTrack(track);
            long seekUs = (long) (Math.max(0, fromSec - 2.0) * 1e6);
            if (seekUs > 0) ex.seekTo(seekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int ch = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            boolean isFloat = false;
            Resampler rs = null;
            long gridStart = 0; // absolute 16 kHz index of the resampler's output sample 0
            long outDone = 0;   // resampler output samples seen so far
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            os = new BufferedOutputStream(new FileOutputStream(out), 1 << 20);
            byte[] wb = new byte[32768];
            float[] mono = new float[8192];
            boolean inDone = false, done = false;
            long lastP = 0, endUs = (long) (toSec * 1e6) + 400_000;
            while (!done) {
                if (stop != null && stop.get()) throw new InterruptedException("__STOP__");
                while (!inDone) {
                    int ii = codec.dequeueInputBuffer(0);
                    if (ii < 0) break;
                    ByteBuffer ib = codec.getInputBuffer(ii);
                    int sz = ib != null ? ex.readSampleData(ib, 0) : -1;
                    if (sz < 0 || ex.getSampleTime() > endUs + 500_000) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true; }
                    else { codec.queueInputBuffer(ii, 0, sz, ex.getSampleTime(), 0); ex.advance(); }
                }
                int oi = codec.dequeueOutputBuffer(info, 2000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    isFloat = Build.VERSION.SDK_INT >= 24 && of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
                } else if (oi >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        if (rs == null) { rs = new Resampler(rate); gridStart = Math.round(info.presentationTimeUs / 1e6 * OUT_RATE); }
                        ob.position(info.offset); ob.limit(info.offset + info.size);
                        ByteBuffer bb = ob.slice().order(ByteOrder.nativeOrder());
                        int cc = Math.max(1, ch);
                        int frames = isFloat ? info.size / 4 / cc : info.size / 2 / cc;
                        if (mono.length < frames) mono = new float[frames];
                        if (isFloat) { java.nio.FloatBuffer fb = bb.asFloatBuffer(); for (int i = 0; i < frames; i++) { float s = 0; for (int k = 0; k < cc; k++) s += fb.get(i * cc + k); mono[i] = s / cc; } }
                        else { java.nio.ShortBuffer sb = bb.asShortBuffer(); for (int i = 0; i < frames; i++) { float s = 0; for (int k = 0; k < cc; k++) s += sb.get(i * cc + k) / 32768f; mono[i] = s / cc; } }
                        int m = rs.push(mono, frames, false);
                        wb = keep(rs, m, gridStart + outDone, startAbs, endAbs, os, wb, inf);
                        outDone += m;
                    }
                    codec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) done = true;
                    if (gridStart + outDone >= endAbs) done = true;
                }
                long now = System.currentTimeMillis();
                if (pr != null && now - lastP > 300) { lastP = now; pr.at(Math.max(0, Math.min(0.999, (info.presentationTimeUs / 1e6 - fromSec + 2) / Math.max(0.1, toSec - fromSec + 2)))); }
            }
            if (rs != null && gridStart + outDone < endAbs) { int m = rs.push(new float[0], 0, true); wb = keep(rs, m, gridStart + outDone, startAbs, endAbs, os, wb, inf); }
            os.close(); os = null;
            if (inf.n <= 0) throw new IllegalStateException("الجزء ده من الصوت مااتفكّش");
            inf.raw = out;
            if (pr != null) pr.at(1);
            return inf;
        } finally {
            try { if (os != null) os.close(); } catch (Exception ignored) { }
            try { if (codec != null) codec.stop(); } catch (Exception ignored) { }
            try { if (codec != null) codec.release(); } catch (Exception ignored) { }
            try { ex.release(); } catch (Exception ignored) { }
            afd.close();
        }
    }

    /** Write the resampler output [abs0, abs0+m) that falls inside [startAbs, endAbs). */
    private static byte[] keep(Resampler r, int m, long abs0, long startAbs, long endAbs, BufferedOutputStream os, byte[] wb, Info inf) throws java.io.IOException {
        if (m <= 0) return wb;
        int a = (int) Math.max(0, startAbs - abs0), b = (int) Math.min(m, endAbs - abs0);
        if (b <= a) return wb;
        if (inf.n == 0) inf.base = abs0 + a;
        int c = b - a;
        if (wb.length < c * 2) wb = new byte[c * 2];
        float[] o = r.ob;
        for (int i = 0; i < c; i++) {
            float v = o[a + i], cl = v > 1f ? 1f : v < -1f ? -1f : v;
            int q = Math.round(cl * 32767f);
            wb[2 * i] = (byte) (q & 0xFF); wb[2 * i + 1] = (byte) ((q >> 8) & 0xFF);
            double d = q / 32768.0;
            inf.sum += d; if (d < inf.mn) inf.mn = d; if (d > inf.mx) inf.mx = d;
        }
        os.write(wb, 0, c * 2);
        inf.n += c;
        return wb;
    }

    private static byte[] flush(Resampler r, int c, BufferedOutputStream os, byte[] wb, Info inf) throws java.io.IOException {
        if (c <= 0) return wb;
        if (wb.length < c * 2) wb = new byte[c * 2];
        float[] o = r.ob;
        for (int i = 0; i < c; i++) {
            float v = o[i], cl = v > 1f ? 1f : v < -1f ? -1f : v;
            int q = Math.round(cl * 32767f);
            wb[2 * i] = (byte) (q & 0xFF); wb[2 * i + 1] = (byte) ((q >> 8) & 0xFF);
            double d = q / 32768.0;
            inf.sum += d; if (d < inf.mn) inf.mn = d; if (d > inf.mx) inf.mx = d;
        }
        os.write(wb, 0, c * 2);
        inf.n += c;
        return wb;
    }

    /** Samples [start, start+count) as raw int16 LE bytes. */
    static byte[] read(File raw, long start, int count) throws java.io.IOException {
        try (RandomAccessFile f = new RandomAccessFile(raw, "r")) {
            long total = f.length() / 2;
            long s = Math.max(0, Math.min(total, start));
            int c = (int) Math.max(0, Math.min(total - s, count));
            byte[] b = new byte[c * 2];
            f.seek(s * 2);
            f.readFully(b);
            return b;
        }
    }
}
