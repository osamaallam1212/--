package poem.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Binary AndroidManifest.xml: rewrite strings of the string pool (package id, app name) and set android:versionCode. */
public final class Axml {
    private Axml() {}

    static int u16(byte[] b, int o) { return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8; }
    static int i32(byte[] b, int o) { return u16(b, o) | u16(b, o + 2) << 16; }
    static void w32(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24); }

    public interface Fn { String map(String s); }

    /** All strings of the pool. */
    public static ArrayList<String> strings(byte[] x) {
        int sp = 8;
        if (u16(x, sp) != 1) throw new IllegalArgumentException("المانيفست مش بالصيغة المتوقعة");
        int count = i32(x, sp + 8), flags = i32(x, sp + 16), strStart = i32(x, sp + 20), hs = u16(x, sp + 2);
        boolean utf8 = (flags & 0x100) != 0;
        ArrayList<String> r = new ArrayList<>();
        for (int i = 0; i < count; i++) r.add(readStr(x, sp + strStart + i32(x, sp + hs + 4 * i), utf8));
        return r;
    }

    static String readStr(byte[] b, int p, boolean utf8) {
        if (utf8) {
            int n = b[p] & 0xff; p++; if ((n & 0x80) != 0) p++;          // chars
            int m = b[p] & 0xff; p++; if ((m & 0x80) != 0) { m = ((m & 0x7f) << 8) | (b[p] & 0xff); p++; } // bytes
            return new String(b, p, m, StandardCharsets.UTF_8);
        }
        int n = u16(b, p); p += 2;
        if ((n & 0x8000) != 0) { n = ((n & 0x7fff) << 16) | u16(b, p); p += 2; }
        return new String(b, p, n * 2, StandardCharsets.UTF_16LE);
    }

    static void len8(ByteArrayOutputStream o, int n) { if (n > 0x7f) { o.write(0x80 | (n >> 8)); o.write(n & 0xff); } else o.write(n); }

    /** New manifest with every string passed through fn, and versionCode set (if >= 0). */
    public static byte[] patch(byte[] x, Fn fn, int versionCode) {
        int sp = 8;
        if (u16(x, 0) != 3 || u16(x, sp) != 1) throw new IllegalArgumentException("المانيفست مش بالصيغة المتوقعة");
        int hs = u16(x, sp + 2), size = i32(x, sp + 4), count = i32(x, sp + 8), styles = i32(x, sp + 12), flags = i32(x, sp + 16),
                strStart = i32(x, sp + 20), styStart = i32(x, sp + 24);
        boolean utf8 = (flags & 0x100) != 0;
        ArrayList<String> ss = strings(x);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int[] offs = new int[count];
        for (int i = 0; i < count; i++) {
            String s = fn.map(ss.get(i));
            offs[i] = data.size();
            if (utf8) {
                byte[] u = s.getBytes(StandardCharsets.UTF_8);
                if (s.length() > 0x7fff || u.length > 0x7fff) throw new IllegalArgumentException("نص طويل جداً");
                len8(data, s.length()); len8(data, u.length); data.write(u, 0, u.length); data.write(0);
            } else {
                int n = s.length();
                if (n > 0x7fff) throw new IllegalArgumentException("نص طويل جداً");
                data.write(n & 0xff); data.write((n >> 8) & 0xff);
                byte[] u = s.getBytes(StandardCharsets.UTF_16LE); data.write(u, 0, u.length); data.write(0); data.write(0);
            }
        }
        while (data.size() % 4 != 0) data.write(0);
        byte[] styleOffs = new byte[styles * 4];
        System.arraycopy(x, sp + hs + 4 * count, styleOffs, 0, styleOffs.length);
        byte[] styleData = new byte[0];
        if (styles > 0) { int a = sp + styStart, e = sp + size; styleData = new byte[e - a]; System.arraycopy(x, a, styleData, 0, styleData.length); }
        int newStrStart = hs + 4 * count + 4 * styles;
        int newSize = newStrStart + data.size() + styleData.length;
        byte[] pool = new byte[newSize];
        System.arraycopy(x, sp, pool, 0, hs);
        w32(pool, 4, newSize); w32(pool, 20, newStrStart); w32(pool, 24, styles > 0 ? newStrStart + data.size() : 0);
        for (int i = 0; i < count; i++) w32(pool, hs + 4 * i, offs[i]);
        System.arraycopy(styleOffs, 0, pool, hs + 4 * count, styleOffs.length);
        byte[] d = data.toByteArray();
        System.arraycopy(d, 0, pool, newStrStart, d.length);
        System.arraycopy(styleData, 0, pool, newStrStart + d.length, styleData.length);
        int restAt = sp + size, restLen = x.length - restAt;
        byte[] out = new byte[8 + newSize + restLen];
        System.arraycopy(x, 0, out, 0, 8);
        System.arraycopy(pool, 0, out, 8, newSize);
        System.arraycopy(x, restAt, out, 8 + newSize, restLen);
        w32(out, 4, out.length);
        if (versionCode >= 0) setVersionCode(out, versionCode);
        return out;
    }

    /** android:versionCode (0x0101021b) on the <manifest> element. */
    static void setVersionCode(byte[] x, int v) {
        int p = 8, resMap = -1, resN = 0;
        while (p + 8 <= x.length) {
            int type = u16(x, p), hs = u16(x, p + 2), sz = i32(x, p + 4);
            if (sz <= 0) break;
            if (type == 0x0180) { resMap = p + hs; resN = (sz - hs) / 4; }
            if (type == 0x0102) {
                int ext = p + hs, aStart = u16(x, ext + 8), aSize = u16(x, ext + 10), aCount = u16(x, ext + 12);
                for (int i = 0; i < aCount; i++) {
                    int at = ext + aStart + i * aSize, name = i32(x, at + 4);
                    if (resMap >= 0 && name >= 0 && name < resN && i32(x, resMap + 4 * name) == 0x0101021b) { w32(x, at + 16, v); return; }
                }
                return; // only the first element (<manifest>)
            }
            p += sz;
        }
    }
}
