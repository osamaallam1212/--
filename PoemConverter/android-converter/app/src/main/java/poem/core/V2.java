package poem.core;

import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;

/** APK Signature Scheme v2 (RSA PKCS#1 v1.5 + SHA-256). Input: an aligned unsigned zip; output: the signed APK. */
public final class V2 {
    private V2() {}

    static byte[] lp(byte[]... parts) { int n = 0; for (byte[] p : parts) n += p.length;
        ByteBuffer b = ByteBuffer.allocate(4 + n).order(ByteOrder.LITTLE_ENDIAN); b.putInt(n); for (byte[] p : parts) b.put(p); return b.array(); }
    static byte[] u32(int v) { return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array(); }

    interface Src { void read(long off, byte[] b, int n) throws IOException; }

    /** Chunked digest of the 3 sections (entries, central directory, end record with the CD offset = start of the signing block). */
    static byte[] digest(RandomAccessFile f, long cdOff, long cdSize, byte[] eocd) throws Exception {
        long[][] secs = {{0, cdOff}, {cdOff, cdSize}};
        int chunks = 0;
        for (long[] s : secs) chunks += (int) ((s[1] + 1048575) / 1048576);
        chunks += (eocd.length + 1048575) / 1048576;
        ByteBuffer all = ByteBuffer.allocate(5 + chunks * 32).order(ByteOrder.LITTLE_ENDIAN);
        all.put((byte) 0x5a); all.putInt(chunks);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[1048576];
        for (long[] s : secs) {
            for (long o = 0; o < s[1]; o += 1048576) {
                int n = (int) Math.min(1048576, s[1] - o);
                f.seek(s[0] + o); f.readFully(buf, 0, n);
                md.reset(); md.update((byte) 0xa5); md.update(u32(n)); md.update(buf, 0, n); all.put(md.digest());
            }
        }
        md.reset(); md.update((byte) 0xa5); md.update(u32(eocd.length)); md.update(eocd); all.put(md.digest());
        md.reset(); return md.digest(all.array());
    }

    /** f = unsigned aligned zip (as written by Zip.W) ⇒ signed APK into out. */
    public static void sign(RandomAccessFile f, long cdOff, long cdSize, Key key, OutputStream out) throws Exception {
        long len = f.length();
        byte[] eocd = new byte[(int) (len - cdOff - cdSize)];
        f.seek(cdOff + cdSize); f.readFully(eocd);
        byte[] dg = digest(f, cdOff, cdSize, eocd);
        final int ALG = 0x0103;
        byte[] signedData = concat(lp(lp(u32(ALG), lp(dg))), lp(lp(key.cert)), lp());
        byte[] sig = key.sign(signedData);
        byte[] signer = concat(lp(signedData), lp(lp(u32(ALG), lp(sig))), lp(key.spki));
        byte[] value = lp(lp(signer));
        long pairLen = 4 + value.length;
        long blockSize = 8 + pairLen + 8 + 16; // pairs + second size + magic
        ByteBuffer blk = ByteBuffer.allocate((int) (8 + blockSize)).order(ByteOrder.LITTLE_ENDIAN);
        blk.putLong(blockSize); blk.putLong(pairLen); blk.putInt(0x7109871a); blk.put(value); blk.putLong(blockSize);
        blk.put("APK Sig Block 42".getBytes("US-ASCII"));
        byte[] block = blk.array();
        // write: entries, block, central directory, end record (CD offset moved by the block)
        byte[] buf = new byte[1 << 20];
        f.seek(0);
        for (long o = 0; o < cdOff; ) { int n = (int) Math.min(buf.length, cdOff - o); f.readFully(buf, 0, n); out.write(buf, 0, n); o += n; }
        out.write(block);
        f.seek(cdOff);
        for (long o = 0; o < cdSize; ) { int n = (int) Math.min(buf.length, cdSize - o); f.readFully(buf, 0, n); out.write(buf, 0, n); o += n; }
        byte[] e2 = eocd.clone();
        long nc = cdOff + block.length;
        e2[16] = (byte) nc; e2[17] = (byte) (nc >> 8); e2[18] = (byte) (nc >> 16); e2[19] = (byte) (nc >> 24);
        out.write(e2);
        out.flush();
    }

    static byte[] concat(byte[]... p) { int n = 0; for (byte[] x : p) n += x.length; byte[] r = new byte[n]; int o = 0; for (byte[] x : p) { System.arraycopy(x, 0, r, o, x.length); o += x.length; } return r; }
}
