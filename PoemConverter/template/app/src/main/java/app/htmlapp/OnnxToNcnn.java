package app.htmlapp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * 17.2: builds the GPU (ncnn) copy of the Arabic alignment model from the same ONNX int8 file the app already downloaded, on the
 * phone, with no extra download. The same code as AudioStory's OnnxToNcnn.kt. The recipe (assets/asgpu/ar.json) says where every
 * weight of the ncnn file comes from in the ONNX file:
 *  • plain float tensors are written as they are (float32)
 *  • 8-bit packed weights are unpacked with exactly ONNX Runtime's formula and written transposed [N×K]
 * At the end the SHA-256 of the result is compared with the expected one: a different file is deleted and never used.
 * Pure Java (no Android classes) so it can be checked on a computer against the real model.
 */
final class OnnxToNcnn {
    private OnnxToNcnn() {}

    private static final int FP16_TAG = 0x01306B47;

    interface Progress { void at(double f); }

    static final class T {
        final int type; final long[] dims; final long off, len; final int enc; // enc: 0 raw, 1 float_data packed, 2 int32_data packed
        T(int type, long[] dims, long off, long len, int enc) { this.type = type; this.dims = dims; this.off = off; this.len = len; this.enc = enc; }
        long count() { long n = 1; for (long d : dims) n *= d; return n; }
    }

    // ─── a small protobuf reader (enough for ModelProto / GraphProto / TensorProto / NodeProto) ───
    private static final class PB {
        final MappedByteBuffer b; long p; final long end;
        PB(MappedByteBuffer b, long p, long end) { this.b = b; this.p = p; this.end = end; }
        boolean more() { return p < end; }
        int byteAt(long i) { return b.get((int) i) & 0xff; }
        long varint() {
            long r = 0; int s = 0;
            while (true) { int c = byteAt(p++); r |= ((long) (c & 0x7f)) << s; if ((c & 0x80) == 0) break; s += 7; }
            return r;
        }
        void skip(int wt) {
            switch (wt) {
                case 0: varint(); break;
                case 1: p += 8; break;
                case 2: { long l = varint(); p += l; break; }
                case 5: p += 4; break;
                default: throw new IllegalStateException("protobuf wire type " + wt);
            }
        }
        String str(long len) { byte[] a = new byte[(int) len]; for (int i = 0; i < (int) len; i++) a[i] = b.get((int) (p + i)); return new String(a, java.nio.charset.StandardCharsets.UTF_8); }
    }

    private static Object[] readTensor(MappedByteBuffer b, long start, long end) {
        PB r = new PB(b, start, end);
        String name = ""; int type = 0; ArrayList<Long> dims = new ArrayList<>(); long off = -1, len = 0; int enc = 0;
        while (r.more()) {
            long key = r.varint(); int f = (int) (key >> 3), wt = (int) (key & 7);
            if (f == 1 && wt == 0) dims.add(r.varint());
            else if (f == 1 && wt == 2) { long l = r.varint(); long e = r.p + l; while (r.p < e) dims.add(r.varint()); }
            else if (f == 2 && wt == 0) type = (int) r.varint();
            else if (f == 8 && wt == 2) { long l = r.varint(); name = r.str(l); r.p += l; }
            else if (f == 9 && wt == 2) { long l = r.varint(); off = r.p; len = l; enc = 0; r.p += l; }
            else if (f == 4 && wt == 2) { long l = r.varint(); off = r.p; len = l; enc = 1; r.p += l; }
            else if (f == 5 && wt == 2) { long l = r.varint(); off = r.p; len = l; enc = 2; r.p += l; }
            else if (f == 14 && wt == 0) { if (r.varint() == 1L) throw new IllegalStateException("external data not supported"); }
            else r.skip(wt);
        }
        long[] d = new long[dims.size()]; for (int i = 0; i < d.length; i++) d[i] = dims.get(i);
        return new Object[]{name, new T(type, d, off, len, enc)};
    }

    /** Every constant tensor: initializers + outputs of Constant nodes. */
    private static HashMap<String, T> index(MappedByteBuffer b, long size) {
        HashMap<String, T> out = new HashMap<>();
        PB top = new PB(b, 0, size);
        while (top.more()) {
            long key = top.varint(); int f = (int) (key >> 3), wt = (int) (key & 7);
            if (f == 7 && wt == 2) {
                long gl = top.varint(); PB g = new PB(b, top.p, top.p + gl); top.p += gl;
                while (g.more()) {
                    long k2 = g.varint(); int f2 = (int) (k2 >> 3), w2 = (int) (k2 & 7);
                    if (f2 == 5 && w2 == 2) {
                        long l = g.varint(); Object[] nt = readTensor(b, g.p, g.p + l); g.p += l; out.put((String) nt[0], (T) nt[1]);
                    } else if (f2 == 1 && w2 == 2) {
                        long l = g.varint(); long nEnd = g.p + l;
                        PB nd = new PB(b, g.p, nEnd); g.p = nEnd;
                        ArrayList<String> outs = new ArrayList<>(); String op = ""; T tens = null;
                        while (nd.more()) {
                            long k3 = nd.varint(); int f3 = (int) (k3 >> 3), w3 = (int) (k3 & 7);
                            if (f3 == 2 && w3 == 2) { long sl = nd.varint(); outs.add(nd.str(sl)); nd.p += sl; }
                            else if (f3 == 4 && w3 == 2) { long sl = nd.varint(); op = nd.str(sl); nd.p += sl; }
                            else if (f3 == 5 && w3 == 2) {
                                long al = nd.varint(); PB at = new PB(b, nd.p, nd.p + al); nd.p += al;
                                String an = ""; T tt = null;
                                while (at.more()) {
                                    long k4 = at.varint(); int f4 = (int) (k4 >> 3), w4 = (int) (k4 & 7);
                                    if (f4 == 1 && w4 == 2) { long sl = at.varint(); an = at.str(sl); at.p += sl; }
                                    else if (f4 == 5 && w4 == 2) { long tl = at.varint(); tt = (T) readTensor(b, at.p, at.p + tl)[1]; at.p += tl; }
                                    else at.skip(w4);
                                }
                                if ("value".equals(an) && tt != null) tens = tt;
                            } else nd.skip(w3);
                        }
                        if ("Constant".equals(op) && tens != null && !outs.isEmpty()) out.put(outs.get(0), tens);
                    } else g.skip(w2);
                }
            } else top.skip(wt);
        }
        return out;
    }

    /** The values of a tensor as float (FLOAT / FLOAT16 / UINT8 / INT8). */
    private static float[] floats(MappedByteBuffer b, T t) {
        int n = (int) t.count();
        float[] a = new float[n];
        if (t.enc == 0) {
            ByteBuffer bb = b.duplicate().order(ByteOrder.LITTLE_ENDIAN); bb.position((int) t.off);
            switch (t.type) {
                case 1: bb.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(a); break;
                case 10: { java.nio.ShortBuffer sb = bb.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer(); for (int i = 0; i < n; i++) a[i] = halfToFloat(sb.get(i) & 0xffff); break; }
                case 2: for (int i = 0; i < n; i++) a[i] = (float) (b.get((int) (t.off + i)) & 0xff); break;
                case 3: for (int i = 0; i < n; i++) a[i] = (float) b.get((int) (t.off + i)); break;
                default: throw new IllegalStateException("tensor type " + t.type);
            }
        } else if (t.enc == 1) {
            ByteBuffer bb = b.duplicate(); bb.position((int) t.off);
            bb.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(a);
        } else {
            PB r = new PB(b, t.off, t.off + t.len); int i = 0;
            while (r.more() && i < n) { int v = (int) r.varint(); a[i++] = t.type == 3 ? (float) (byte) v : t.type == 10 ? halfToFloat(v & 0xffff) : (float) v; }
        }
        return a;
    }

    /** float32 ⇒ float16, round to nearest even (exactly numpy). */
    static int floatToHalf(float f) {
        int x = Float.floatToRawIntBits(f);
        int sign = (x >>> 16) & 0x8000;
        int e = (x >>> 23) & 0xff;
        int m = x & 0x7fffff;
        if (e == 0xff) return sign | 0x7c00 | (m != 0 ? 0x200 | (m >>> 13) : 0);
        int ue = e - 127 + 15;
        if (ue >= 0x1f) return sign | 0x7c00;
        if (ue <= 0) {
            if (ue < -10) return sign;
            m = m | 0x800000;
            int shift = 14 - ue;
            int h = m >>> shift;
            int rem = m & ((1 << shift) - 1);
            int half = 1 << (shift - 1);
            if (rem > half || (rem == half && (h & 1) == 1)) h++;
            return sign | h;
        }
        int h = (ue << 10) | (m >>> 13);
        int rem = m & 0x1fff;
        if (rem > 0x1000 || (rem == 0x1000 && (h & 1) == 1)) h++;
        return sign | h;
    }

    static float halfToFloat(int h) {
        int s = (h & 0x8000) << 16, e = (h >>> 10) & 0x1f, m = h & 0x3ff;
        if (e == 0) { if (m == 0) return Float.intBitsToFloat(s); return (s != 0 ? -1f : 1f) * m * (1f / 16777216f); }
        if (e == 31) return Float.intBitsToFloat(s | 0x7f800000 | (m << 13));
        return Float.intBitsToFloat(s | ((e - 15 + 127) << 23) | (m << 13));
    }

    private static final class Out {
        final BufferedOutputStream os; final MessageDigest md; final ByteBuffer buf = ByteBuffer.allocate(1 << 16).order(ByteOrder.LITTLE_ENDIAN);
        Out(File f) throws Exception { os = new BufferedOutputStream(new FileOutputStream(f), 1 << 20); md = MessageDigest.getInstance("SHA-256"); }
        void flush() throws Exception { if (buf.position() > 0) { os.write(buf.array(), 0, buf.position()); md.update(buf.array(), 0, buf.position()); buf.clear(); } }
        void i32(int v) throws Exception { if (buf.remaining() < 4) flush(); buf.putInt(v); }
        void f32(float v) throws Exception { if (buf.remaining() < 4) flush(); buf.putFloat(v); }
        void h16(float v) throws Exception { if (buf.remaining() < 2) flush(); buf.putShort((short) floatToHalf(v)); }
        void pad(int n) throws Exception { for (int i = 0; i < n; i++) { if (buf.remaining() < 1) flush(); buf.put((byte) 0); } }
        String close() throws Exception {
            flush(); os.flush(); os.close();
            StringBuilder b = new StringBuilder(); for (byte x : md.digest()) b.append(String.format(java.util.Locale.US, "%02x", x)); return b.toString();
        }
    }

    /**
     * Writes the ncnn weights (bin) for the ONNX file following the recipe; returns its SHA-256 (the caller compares it).
     * A wrong file is deleted here.
     */
    static String convert(File onnx, JSONObject R, File out, Progress progress, java.util.concurrent.atomic.AtomicBoolean stop) throws Exception {
        try (RandomAccessFile raf = new RandomAccessFile(onnx, "r")) {
            FileChannel ch = raf.getChannel();
            long size = ch.size();
            if (size > Integer.MAX_VALUE) throw new IllegalStateException("ملف النموذج أكبر من اللازم");
            MappedByteBuffer mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, size);
            HashMap<String, T> idx = index(mb, size);
            JSONObject spec = R.getJSONObject("spec");
            boolean f32 = "fp32".equals(R.optString("precision", "fp16"));
            JSONArray ents = R.getJSONArray("entries");
            Out o = new Out(out);
            try {
                for (int i = 0; i < ents.length(); i++) {
                    if (stop != null && stop.get()) throw new InterruptedException("__STOP__");
                    JSONArray e = ents.getJSONArray(i);
                    String src = e.getString(0), dt = e.getString(1); long n = e.getLong(2);
                    if (spec.has(src)) {
                        JSONObject sp = spec.getJSONObject(src);
                        int K = sp.getInt("K"), N = sp.getInt("N");
                        if (n != (long) K * N) throw new IllegalStateException("size mismatch " + src);
                        o.i32(f32 ? 0 : FP16_TAG);
                        if ("nbits".equals(sp.getString("op"))) {
                            int bs = sp.getInt("bs"), nb = (K + bs - 1) / bs;
                            T qt = idx.get(sp.getString("q")); if (qt == null) throw new IllegalStateException("missing " + sp.getString("q"));
                            T st = idx.get(sp.getString("s")); if (st == null) throw new IllegalStateException("missing scales");
                            float[] sc = floats(mb, st);
                            String zpName = sp.optString("zp", "");
                            float[] zp = null;
                            if (!zpName.isEmpty()) { T zt = idx.get(zpName); if (zt == null) throw new IllegalStateException("missing zp"); zp = floats(mb, zt); }
                            if (qt.enc != 0 || qt.type != 2) throw new IllegalStateException("unexpected q tensor");
                            byte[] row = new byte[nb * bs];
                            ByteBuffer qb = mb.duplicate();
                            for (int r = 0; r < N; r++) {
                                qb.position((int) (qt.off + (long) r * nb * bs)); qb.get(row);
                                for (int k = 0; k < K; k++) {
                                    int blk = k / bs;
                                    float z = zp != null ? zp[r * nb + blk] : 128f;
                                    float v = ((row[k] & 0xff) - z) * sc[r * nb + blk];
                                    if (f32) o.f32(v); else o.h16(v);
                                }
                            }
                        } else {
                            T qt = idx.get(sp.getString("q")); if (qt == null) throw new IllegalStateException("missing q");
                            T zt = idx.get(sp.getString("zp")); if (zt == null) throw new IllegalStateException("missing zp");
                            T stt = idx.get(sp.getString("s")); if (stt == null) throw new IllegalStateException("missing scale");
                            float[] z = floats(mb, zt), s = floats(mb, stt), q = floats(mb, qt); // q: [K×N]
                            for (int r = 0; r < N; r++) for (int k = 0; k < K; k++) { float v = (q[k * N + r] - z[r]) * s[r]; if (f32) o.f32(v); else o.h16(v); }
                        }
                        if (!f32 && (n * 2) % 4 != 0L) o.pad(2);
                    } else {
                        T t = idx.get(src); if (t == null) throw new IllegalStateException("missing " + src);
                        float[] a = floats(mb, t);
                        if (a.length != n) throw new IllegalStateException("size mismatch " + src);
                        if ("fp16".equals(dt) && f32) { o.i32(0); for (float v : a) o.f32(v); }
                        else if ("fp16".equals(dt)) { o.i32(FP16_TAG); for (float v : a) o.h16(v); if ((n * 2) % 4 != 0L) o.pad(2); }
                        else for (float v : a) o.f32(v);
                    }
                    if (progress != null) progress.at((i + 1) / (double) ents.length());
                }
            } catch (Throwable e) {
                try { o.close(); } catch (Throwable ignored) { }
                //noinspection ResultOfMethodCallIgnored
                out.delete();
                throw e;
            }
            return o.close();
        }
    }
}
