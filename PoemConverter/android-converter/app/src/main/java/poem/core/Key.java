package poem.core;

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/**
 * The signing key shared by the phone and the computer converters: poem-signing-key.json
 * {"app":"poem-converter","v":1,"pkcs8":b64,"cert":b64,"spki":b64}. Same key ⇒ converting the same poem again updates the installed app.
 */
public final class Key {
    public final byte[] pkcs8, cert, spki;
    public final PrivateKey priv;

    Key(byte[] pkcs8, byte[] cert, byte[] spki) throws Exception {
        this.pkcs8 = pkcs8; this.cert = cert; this.spki = spki;
        this.priv = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
    }

    public static Key generate(String cn) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048, new SecureRandom());
        KeyPair kp = g.generateKeyPair();
        RSAPrivateCrtKey k = (RSAPrivateCrtKey) kp.getPrivate();
        BigInteger n = k.getModulus(), e = k.getPublicExponent();
        byte[] p8 = Der.pkcs8(n, e, k.getPrivateExponent(), k.getPrimeP(), k.getPrimeQ(), k.getPrimeExponentP(), k.getPrimeExponentQ(), k.getCrtCoefficient());
        byte[] tbs = Der.tbs(new BigInteger(63, new SecureRandom()).add(BigInteger.ONE), cn, n, e);
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(tbs);
        return new Key(p8, Der.cert(tbs, s.sign()), Der.spki(n, e));
    }

    /** A key from an RSA private key (PKCS#8) and its certificate (DER) — used when importing a keystore. */
    public static Key fromParts(byte[] pkcs8, byte[] cert) throws Exception {
        java.security.cert.X509Certificate x = (java.security.cert.X509Certificate) java.security.cert.CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(cert));
        Key k;
        try { k = new Key(pkcs8, cert, x.getPublicKey().getEncoded()); }
        catch (java.security.GeneralSecurityException e) { throw new IllegalArgumentException("المفتاح ده مش RSA — التوقيع بيشتغل بمفاتيح RSA بس"); }
        byte[] test = {1, 2, 3};
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(x.getPublicKey());
        s.update(test);
        if (!s.verify(k.sign(test))) throw new IllegalArgumentException("المفتاح والشهادة مش لبعض");
        return k;
    }

    /** Full SHA-256 of a certificate, as hex. */
    public static String fingerprint(byte[] cert) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(cert);
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02X", x));
            return b.toString();
        } catch (Exception e) { return "?"; }
    }

    public byte[] sign(byte[] data) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(priv);
        s.update(data);
        return s.sign();
    }

    public String toJson() {
        Base64.Encoder b = Base64.getEncoder();
        return "{\"app\":\"poem-converter\",\"v\":1,\"pkcs8\":\"" + b.encodeToString(pkcs8) + "\",\"cert\":\"" + b.encodeToString(cert) + "\",\"spki\":\"" + b.encodeToString(spki) + "\"}";
    }

    static String field(String json, String k) {
        int i = json.indexOf("\"" + k + "\"");
        if (i < 0) return null;
        int a = json.indexOf('"', json.indexOf(':', i) + 1), b = json.indexOf('"', a + 1);
        return a < 0 || b < 0 ? null : json.substring(a + 1, b);
    }

    public static Key fromJson(String json) throws Exception {
        if (!"poem-converter".equals(field(json, "app"))) throw new IllegalArgumentException("الملف ده مش مفتاح المحوّل");
        Base64.Decoder d = Base64.getDecoder();
        byte[] p8 = d.decode(field(json, "pkcs8")), c = d.decode(field(json, "cert"));
        String sp = field(json, "spki");
        byte[] spki;
        if (sp != null) spki = d.decode(sp);
        else { BigInteger[] r = Der.readPkcs8(p8); spki = Der.spki(r[0], r[1]); }
        Key k = new Key(p8, c, spki);
        k.sign(new byte[]{1}); // usable?
        return k;
    }
}
