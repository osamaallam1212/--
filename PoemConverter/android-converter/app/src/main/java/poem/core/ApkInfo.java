package poem.core;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;

/**
 * What an old APK tells us: its package id, version, name and the certificate it was signed with.
 * (An APK holds only the PUBLIC certificate, never the private key — so we can recognise which key signed it
 * and check it against the keys we have, but the key itself has to come from the key file / keystore.)
 */
public final class ApkInfo {
    public String pkg = "", label = "";
    public int versionCode = -1;
    public byte[] cert;                 // DER of the first signer certificate (null = unsigned / not readable)

    public static ApkInfo read(RandomAccessFile f) throws Exception {
        ApkInfo r = new ApkInfo();
        ArrayList<Zip.Entry> es = Zip.list(f);
        Zip.Entry man = null;
        for (Zip.Entry e : es) if (e.name.equals("AndroidManifest.xml")) man = e;
        if (man == null) throw new IOException("الملف ده مش تطبيق (مفيش AndroidManifest.xml)");
        manifest(Zip.read(f, man), r);
        if (r.pkg.isEmpty()) throw new IOException("مش قادر أقرا اسم الحزمة من التطبيق");
        try { r.cert = v2cert(f); } catch (Exception ignored) { }
        if (r.cert == null) {            // old style signature (v1): META-INF/*.RSA|DSA|EC (PKCS#7 with the certificate)
            for (Zip.Entry e : es) {
                String n = e.name.toUpperCase();
                if (n.startsWith("META-INF/") && (n.endsWith(".RSA") || n.endsWith(".DSA") || n.endsWith(".EC"))) {
                    try {
                        java.util.Collection<? extends java.security.cert.Certificate> cs = java.security.cert.CertificateFactory.getInstance("X.509")
                                .generateCertificates(new ByteArrayInputStream(Zip.read(f, e)));
                        if (!cs.isEmpty()) { r.cert = cs.iterator().next().getEncoded(); break; }
                    } catch (Exception ignored) { }
                }
            }
        }
        return r;
    }

    public String fingerprint() { return cert == null ? "" : Key.fingerprint(cert); }

    public boolean signedBy(Key k) { return cert != null && k != null && java.util.Arrays.equals(cert, k.cert); }

    // ---------------------------------------------------------------- binary manifest

    static void manifest(byte[] x, ApkInfo r) {
        ArrayList<String> ss = Axml.strings(x);
        int p = 8;
        p += Axml.i32(x, p + 4);                       // skip the string pool
        while (p + 8 <= x.length) {
            int type = Axml.u16(x, p), sz = Axml.i32(x, p + 4);
            if (sz <= 0) break;
            if (type == 0x0102) {                      // start of an element
                int nm = Axml.i32(x, p + 20);
                String en = nm >= 0 && nm < ss.size() ? ss.get(nm) : "";
                int ext = p + 16, aStart = Axml.u16(x, ext + 8), aSize = Axml.u16(x, ext + 10), aCount = Axml.u16(x, ext + 12);
                for (int i = 0; i < aCount; i++) {
                    int at = ext + aStart + i * aSize;
                    int an = Axml.i32(x, at + 4), raw = Axml.i32(x, at + 8), dt = x[at + 15] & 0xff, data = Axml.i32(x, at + 16);
                    String n = an >= 0 && an < ss.size() ? ss.get(an) : "";
                    if (en.equals("manifest")) {
                        if (n.equals("package") && raw >= 0 && raw < ss.size()) r.pkg = ss.get(raw);
                        else if (n.equals("versionCode")) r.versionCode = data;
                    } else if (en.equals("application") && n.equals("label")) {
                        if (raw >= 0 && raw < ss.size()) r.label = ss.get(raw);
                        else if (dt == 0x03 && data >= 0 && data < ss.size()) r.label = ss.get(data);
                    }
                }
                if (en.equals("application")) return;  // everything we need is before/inside <application>
            }
            p += sz;
        }
    }

    // ---------------------------------------------------------------- APK Signature Scheme v2 / v3: the first certificate

    static byte[] v2cert(RandomAccessFile f) throws IOException {
        long len = f.length();
        int tail = (int) Math.min(len, 65557);
        byte[] t = new byte[tail];
        f.seek(len - tail); f.readFully(t);
        int e = -1;
        for (int i = tail - 22; i >= 0; i--) if (Zip.u32(t, i) == 0x06054b50L) { e = i; break; }
        if (e < 0) return null;
        long cdOff = Zip.u32(t, e + 16);
        if (cdOff < 32) return null;
        byte[] m = new byte[24];
        f.seek(cdOff - 24); f.readFully(m);
        if (!"APK Sig Block 42".equals(new String(m, 8, 16, StandardCharsets.US_ASCII))) return null;
        long size = ByteBuffer.wrap(m, 0, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
        long start = cdOff - size - 8;
        if (size < 24 || start < 0 || size > (64L << 20)) return null;
        byte[] blk = new byte[(int) (size - 24)];
        f.seek(start + 8); f.readFully(blk);
        ByteBuffer b = ByteBuffer.wrap(blk).order(ByteOrder.LITTLE_ENDIAN);
        while (b.remaining() >= 12) {
            long l = b.getLong();
            int id = b.getInt(), vl = (int) l - 4;
            if (vl < 0 || vl > b.remaining()) break;
            byte[] v = new byte[vl];
            b.get(v);
            if (id == 0x7109871a || id == 0xf05368c0) { byte[] c = firstCert(v); if (c != null) return c; }
        }
        return null;
    }

    /** signers ⇒ signer ⇒ signed data ⇒ (digests, certificates ⇒ first certificate). */
    static byte[] firstCert(byte[] v) {
        try {
            ByteBuffer b = ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN);
            b.getInt();                                 // signers
            b.getInt();                                 // first signer
            b.getInt();                                 // signed data
            int dg = b.getInt(); b.position(b.position() + dg);   // digests
            b.getInt();                                 // certificates
            int cl = b.getInt();
            byte[] c = new byte[cl];
            b.get(c);
            return c;
        } catch (Exception e) { return null; }
    }
}
