package poem.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** Reads a template APK (raw entries) and writes a new aligned zip (stored data 4-byte aligned, native libs 16 KB aligned). */
public final class Zip {
    private Zip() {}

    public static final class Entry {
        public String name; public int method, flags, time, date; public long crc, csize, size, lho;
        public byte[] data; // replacement uncompressed content (null = copy raw from the template)
        public File file;   // replacement content from a file (stored)
    }

    static int u16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
    static long u32(byte[] b, int o) { return (u16(b, o) | (long) u16(b, o + 2) << 16) & 0xffffffffL; }

    /** Central directory of a zip file. */
    public static ArrayList<Entry> list(RandomAccessFile f) throws IOException {
        long len = f.length();
        int tail = (int) Math.min(len, 65557);
        byte[] t = new byte[tail];
        f.seek(len - tail); f.readFully(t);
        int e = -1;
        for (int i = tail - 22; i >= 0; i--) if (u32(t, i) == 0x06054b50L) { e = i; break; }
        if (e < 0) throw new IOException("مش ملف zip/apk سليم");
        int n = u16(t, e + 10);
        long cdSize = u32(t, e + 12), cdOff = u32(t, e + 16);
        byte[] cd = new byte[(int) cdSize];
        f.seek(cdOff); f.readFully(cd);
        ArrayList<Entry> r = new ArrayList<>();
        int p = 0;
        for (int i = 0; i < n; i++) {
            if (u32(cd, p) != 0x02014b50L) throw new IOException("الفهرس بتاع الـapk بايظ");
            Entry x = new Entry();
            x.flags = u16(cd, p + 8); x.method = u16(cd, p + 10); x.time = u16(cd, p + 12); x.date = u16(cd, p + 14);
            x.crc = u32(cd, p + 16); x.csize = u32(cd, p + 20); x.size = u32(cd, p + 24);
            int nl = u16(cd, p + 28), el = u16(cd, p + 30), cl = u16(cd, p + 32);
            x.lho = u32(cd, p + 42);
            x.name = new String(cd, p + 46, nl, StandardCharsets.UTF_8);
            p += 46 + nl + el + cl;
            r.add(x);
        }
        return r;
    }

    /** Uncompressed content of an entry of the template. */
    public static byte[] read(RandomAccessFile f, Entry x) throws Exception {
        byte[] raw = raw(f, x);
        if (x.method == 0) return raw;
        java.util.zip.Inflater inf = new java.util.zip.Inflater(true);
        inf.setInput(raw);
        byte[] out = new byte[(int) x.size];
        int o = 0;
        while (o < out.length) { int k = inf.inflate(out, o, out.length - o); if (k == 0 && (inf.finished() || inf.needsInput())) break; o += k; }
        inf.end();
        if (o != out.length) throw new IOException("ماقدرتش أفك " + x.name);
        return out;
    }

    static byte[] raw(RandomAccessFile f, Entry x) throws IOException {
        byte[] h = new byte[30];
        f.seek(x.lho); f.readFully(h);
        if (u32(h, 0) != 0x04034b50L) throw new IOException("بيانات " + x.name + " بايظة");
        long off = x.lho + 30 + u16(h, 26) + u16(h, 28);
        byte[] d = new byte[(int) x.csize];
        f.seek(off); f.readFully(d);
        return d;
    }

    // ---------------------------------------------------------------- writer

    public static final class W {
        final RandomAccessFile o; final ArrayList<byte[]> cd = new ArrayList<>(); int count; long pos;
        public W(RandomAccessFile o) throws IOException { this.o = o; o.setLength(0); o.seek(0); }

        static void le16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
        static void le32(byte[] b, int o, long v) { le16(b, o, (int) v); le16(b, o + 2, (int) (v >> 16)); }

        private void header(String name, int method, long crc, long csize, long size, int time, int date, int align) throws IOException {
            byte[] nm = name.getBytes(StandardCharsets.UTF_8);
            int extra = 0;
            if (align > 1) { long dataAt = pos + 30 + nm.length + 6; int pad = (int) ((align - dataAt % align) % align); extra = 6 + pad; }
            byte[] h = new byte[30 + nm.length + extra];
            le32(h, 0, 0x04034b50L); le16(h, 4, 20); le16(h, 6, 0x0800); le16(h, 8, method); le16(h, 10, time); le16(h, 12, date);
            le32(h, 14, crc); le32(h, 18, csize); le32(h, 22, size); le16(h, 26, nm.length); le16(h, 28, extra);
            System.arraycopy(nm, 0, h, 30, nm.length);
            if (extra > 0) { int q = 30 + nm.length; le16(h, q, 0xd935); le16(h, q + 2, extra - 4); le16(h, q + 4, align); }
            byte[] c = new byte[46 + nm.length];
            le32(c, 0, 0x02014b50L); le16(c, 4, 20); le16(c, 6, 20); le16(c, 8, 0x0800); le16(c, 10, method); le16(c, 12, time); le16(c, 14, date);
            le32(c, 16, crc); le32(c, 20, csize); le32(c, 24, size); le16(c, 28, nm.length); le32(c, 42, pos);
            System.arraycopy(nm, 0, c, 46, nm.length);
            cd.add(c); count++;
            o.write(h); pos += h.length;
        }

        static int alignFor(String name, int method) { if (method != 0) return 0; return name.endsWith(".so") ? 16384 : 4; }

        public void copyRaw(RandomAccessFile src, Entry x) throws IOException {
            byte[] d = raw(src, x);
            header(x.name, x.method, x.crc, x.csize, x.size, x.time, x.date, alignFor(x.name, x.method));
            o.write(d); pos += d.length;
        }

        public void put(String name, byte[] data, boolean deflate) throws IOException {
            CRC32 crc = new CRC32(); crc.update(data);
            byte[] body = data; int method = 0;
            if (deflate) {
                Deflater df = new Deflater(9, true); df.setInput(data); df.finish();
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); byte[] b = new byte[65536];
                while (!df.finished()) { int k = df.deflate(b); bo.write(b, 0, k); }
                df.end();
                if (bo.size() < data.length) { body = bo.toByteArray(); method = 8; }
            }
            header(name, method, crc.getValue(), body.length, data.length, 0, 0x5821, alignFor(name, method));
            o.write(body); pos += body.length;
        }

        /** Large file, stored (no compression), streamed twice (crc, then copy). */
        public void putFile(String name, File f) throws IOException {
            CRC32 crc = new CRC32(); byte[] b = new byte[1 << 20];
            try (InputStream in = new java.io.FileInputStream(f)) { int k; while ((k = in.read(b)) > 0) crc.update(b, 0, k); }
            header(name, 0, crc.getValue(), f.length(), f.length(), 0, 0x5821, 4);
            try (InputStream in = new java.io.FileInputStream(f)) { int k; while ((k = in.read(b)) > 0) { o.write(b, 0, k); pos += k; } }
        }

        /** Central directory + end record; returns {cdOffset, cdSize}. */
        public long[] finish() throws IOException {
            long cdOff = pos;
            for (byte[] c : cd) { o.write(c); pos += c.length; }
            long cdSize = pos - cdOff;
            byte[] e = new byte[22];
            le32(e, 0, 0x06054b50L); le16(e, 8, count); le16(e, 10, count); le32(e, 12, cdSize); le32(e, 16, cdOff);
            o.write(e); pos += 22;
            return new long[]{cdOff, cdSize};
        }
    }
}
