package poem.core;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Enumeration;

/** Reads a signing key out of a keystore file (.jks / .keystore / .p12 / .pfx / .bks), e.g. the one the old make-apk.bat used. */
public final class KeyImport {
    private KeyImport() {}

    public static Key load(byte[] data, String password, String alias) throws Exception {
        char[] pw = password == null ? new char[0] : password.toCharArray();
        if (data.length > 4 && (data[0] & 0xff) == 0xfe && (data[1] & 0xff) == 0xed && (data[2] & 0xff) == 0xfe && (data[3] & 0xff) == 0xed)
            return jks(data, pw, alias);                // Java KeyStore: parsed here (Android has no JKS provider)
        Exception last = null;
        boolean badPass = false;
        for (String type : new String[]{"PKCS12", "BKS"}) {
            try {
                KeyStore ks = KeyStore.getInstance(type);
                ks.load(new ByteArrayInputStream(data), pw);
                return fromStore(ks, pw, alias);
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage()).toLowerCase();
                if (m.contains("password") || m.contains("mac") || m.contains("tampered") || m.contains("pad block")) badPass = true;
                last = e;
            }
        }
        if (badPass) throw new IllegalArgumentException("الباسورد غلط");
        throw new IllegalArgumentException("مش قادر أفتح الملف ده كـ keystore" + (last == null ? "" : " (" + last.getMessage() + ")"));
    }

    static Key fromStore(KeyStore ks, char[] pw, String alias) throws Exception {
        String pick = null;
        for (Enumeration<String> en = ks.aliases(); en.hasMoreElements(); ) {
            String a = en.nextElement();
            if (!ks.isKeyEntry(a)) continue;
            if (pick == null) pick = a;
            if (alias != null && !alias.isEmpty() && a.equalsIgnoreCase(alias)) { pick = a; break; }
        }
        if (pick == null) throw new IllegalArgumentException("مفيش مفتاح جوه الملف ده");
        java.security.Key k = ks.getKey(pick, pw);
        java.security.cert.Certificate[] ch = ks.getCertificateChain(pick);
        if (k == null || ch == null || ch.length == 0) throw new IllegalArgumentException("المفتاح ناقص (مفيش شهادة)");
        byte[] p8 = k.getEncoded();
        if (p8 == null) throw new IllegalArgumentException("مش قادر أقرا المفتاح الخاص");
        return Key.fromParts(p8, ch[0].getEncoded());
    }

    // ---------------------------------------------------------------- Sun JKS

    static Key jks(byte[] d, char[] pw, String alias) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(d));
        in.readInt();
        int ver = in.readInt();
        if (ver != 1 && ver != 2) throw new IllegalArgumentException("نسخة keystore مش معروفة");
        int n = in.readInt();
        Key first = null;
        for (int i = 0; i < n; i++) {
            int tag = in.readInt();
            String al = in.readUTF();
            in.readLong();
            if (tag == 1) {
                byte[] enc = new byte[in.readInt()];
                in.readFully(enc);
                int cc = in.readInt();
                byte[] c0 = null;
                for (int k = 0; k < cc; k++) {
                    if (ver == 2) in.readUTF();
                    byte[] c = new byte[in.readInt()];
                    in.readFully(c);
                    if (k == 0) c0 = c;
                }
                boolean wanted = alias != null && !alias.isEmpty() && al.equalsIgnoreCase(alias);
                if (c0 != null && (first == null || wanted)) {
                    Key k = Key.fromParts(jksDecrypt(enc, pw), c0);
                    if (wanted) return k;
                    if (first == null) first = k;
                }
            } else if (tag == 2) {
                if (ver == 2) in.readUTF();
                in.skipBytes(in.readInt());
            } else throw new IllegalArgumentException("ملف keystore بايظ");
        }
        if (first == null) throw new IllegalArgumentException("مفيش مفتاح جوه الملف ده");
        return first;
    }

    /** EncryptedPrivateKeyInfo with Sun's own protection: data = salt(20) + (plain XOR sha1 stream) + sha1(password + plain). */
    static byte[] jksDecrypt(byte[] enc, char[] pw) throws Exception {
        Der.R top = new Der.R(new Der.R(enc).next());
        top.next();                                      // algorithm
        byte[] data = top.next();                        // encrypted data
        if (data.length < 41) throw new IllegalArgumentException("مفتاح JKS بايظ");
        byte[] salt = java.util.Arrays.copyOfRange(data, 0, 20), cipher = java.util.Arrays.copyOfRange(data, 20, data.length - 20),
                check = java.util.Arrays.copyOfRange(data, data.length - 20, data.length);
        byte[] pb = new byte[pw.length * 2];
        for (int i = 0; i < pw.length; i++) { pb[2 * i] = (byte) (pw[i] >> 8); pb[2 * i + 1] = (byte) pw[i]; }
        MessageDigest sha = MessageDigest.getInstance("SHA-1");
        byte[] plain = new byte[cipher.length], dg = salt;
        for (int pos = 0; pos < plain.length; ) {
            sha.reset(); sha.update(pb); sha.update(dg); dg = sha.digest();
            for (int i = 0; i < dg.length && pos < plain.length; i++, pos++) plain[pos] = (byte) (cipher[pos] ^ dg[i]);
        }
        sha.reset(); sha.update(pb); sha.update(plain);
        if (!MessageDigest.isEqual(sha.digest(), check)) throw new IllegalArgumentException("الباسورد غلط");
        return plain;
    }
}
