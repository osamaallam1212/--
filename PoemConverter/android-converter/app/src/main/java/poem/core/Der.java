package poem.core;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;

/** Minimal DER writer/reader: enough for an RSA key (PKCS#8), SubjectPublicKeyInfo and a self-signed X.509 certificate. */
public final class Der {
    private Der() {}

    public static byte[] tlv(int tag, byte[]... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int n = 0; for (byte[] p : parts) n += p.length;
        b.write(tag);
        if (n < 0x80) b.write(n);
        else if (n < 0x100) { b.write(0x81); b.write(n); }
        else if (n < 0x10000) { b.write(0x82); b.write(n >> 8); b.write(n); }
        else if (n < 0x1000000) { b.write(0x83); b.write(n >> 16); b.write(n >> 8); b.write(n); }
        else { b.write(0x84); b.write(n >>> 24); b.write(n >> 16); b.write(n >> 8); b.write(n); }
        for (byte[] p : parts) b.write(p, 0, p.length);
        return b.toByteArray();
    }
    public static byte[] seq(byte[]... p) { return tlv(0x30, p); }
    public static byte[] set(byte[]... p) { return tlv(0x31, p); }
    public static byte[] integer(BigInteger v) { return tlv(0x02, v.toByteArray()); }
    public static byte[] integer(long v) { return integer(BigInteger.valueOf(v)); }
    public static byte[] nul() { return new byte[]{0x05, 0x00}; }
    public static byte[] octets(byte[] v) { return tlv(0x04, v); }
    public static byte[] bits(byte[] v) { byte[] x = new byte[v.length + 1]; System.arraycopy(v, 0, x, 1, v.length); return tlv(0x03, x); }
    public static byte[] utf8(String s) { try { return tlv(0x0c, s.getBytes("UTF-8")); } catch (Exception e) { throw new RuntimeException(e); } }
    public static byte[] utcTime(String yymmddhhmmssZ) { return tlv(0x17, yymmddhhmmssZ.getBytes()); }
    public static byte[] genTime(String yyyymmddhhmmssZ) { return tlv(0x18, yyyymmddhhmmssZ.getBytes()); }
    public static byte[] ctx(int n, byte[] inner) { return tlv(0xa0 | n, inner); }
    public static byte[] oid(String dotted) {
        String[] p = dotted.split("\\.");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(Integer.parseInt(p[0]) * 40 + Integer.parseInt(p[1]));
        for (int i = 2; i < p.length; i++) {
            long v = Long.parseLong(p[i]);
            int n = 0; long t = v; do { n++; t >>= 7; } while (t > 0);
            for (int k = n - 1; k >= 0; k--) b.write((int) ((v >> (7 * k)) & 0x7f) | (k > 0 ? 0x80 : 0));
        }
        return tlv(0x06, b.toByteArray());
    }

    static final String RSA = "1.2.840.113549.1.1.1", SHA256RSA = "1.2.840.113549.1.1.11", CN = "2.5.4.3";

    public static byte[] rsaAlg() { return seq(oid(RSA), nul()); }
    public static byte[] spki(BigInteger n, BigInteger e) { return seq(rsaAlg(), bits(seq(integer(n), integer(e)))); }

    /** PKCS#8 PrivateKeyInfo for an RSA key. */
    public static byte[] pkcs8(BigInteger n, BigInteger e, BigInteger d, BigInteger p, BigInteger q, BigInteger dp, BigInteger dq, BigInteger qi) {
        byte[] rsa = seq(integer(0), integer(n), integer(e), integer(d), integer(p), integer(q), integer(dp), integer(dq), integer(qi));
        return seq(integer(0), rsaAlg(), octets(rsa));
    }

    /** TBSCertificate of a self-signed certificate (CN=name, valid 100 years). */
    public static byte[] tbs(BigInteger serial, String cn, BigInteger n, BigInteger e) {
        byte[] name = seq(set(seq(oid(CN), utf8(cn))));
        byte[] alg = seq(oid(SHA256RSA), nul());
        byte[] validity = seq(utcTime("240101000000Z"), genTime("21231231000000Z"));
        return seq(ctx(0, integer(2)), integer(serial), alg, name, validity, name, spki(n, e));
    }
    public static byte[] cert(byte[] tbs, byte[] sig) { return seq(tbs, seq(oid(SHA256RSA), nul()), bits(sig)); }

    // ---------------------------------------------------------------- reader
    public static final class R {
        final byte[] b; int p;
        public R(byte[] b) { this.b = b; }
        public int tag() { return b[p] & 0xff; }
        public byte[] next() { // returns the content of the next TLV and moves past it
            p++; int n = b[p++] & 0xff;
            if (n >= 0x80) { int k = n & 0x7f; n = 0; for (int i = 0; i < k; i++) n = (n << 8) | (b[p++] & 0xff); }
            byte[] v = new byte[n]; System.arraycopy(b, p, v, 0, n); p += n; return v;
        }
        public BigInteger bigint() { return new BigInteger(next()); }
        public boolean more() { return p < b.length; }
    }

    /** RSA numbers from PKCS#8: {n, e, d, p, q, dp, dq, qi}. */
    public static BigInteger[] readPkcs8(byte[] der) {
        R top = new R(new R(der).next());
        top.next(); top.next(); // version, algorithm
        R k = new R(new R(top.next()).next()); // octet string ⇒ RSAPrivateKey sequence
        k.next(); // version
        BigInteger[] r = new BigInteger[8];
        for (int i = 0; i < 8; i++) r[i] = k.bigint();
        return r;
    }
}
