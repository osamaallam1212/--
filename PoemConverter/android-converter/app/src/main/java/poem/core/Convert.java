package poem.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;

/**
 * One poem ⇒ a full app, without building: the prebuilt reader template gets the poem's files, its own id, name and icon,
 * then it is signed with the shared key. Also the Windows reader: reader.exe + the poem appended.
 */
public final class Convert {
    private Convert() {}

    public static final String TEMPLATE_ID = "com.poemapp.template";
    public static final String LABEL_MARK = "POEM_APP_NAME_PLACEHOLDER";
    static final String[] OURS = {"assets/d.json", "assets/page.html", "assets/poem.txt", "assets/audio.bin", "assets/audio.mime"};

    /** Same poem (same title, or same file name if it has none) ⇒ same id ⇒ converting again updates the installed app. */
    public static String appId(HtmlPoem h, String fileName) throws Exception {
        String k = (h.title != null && !h.title.isEmpty() ? h.title : fileName).trim().toLowerCase();
        byte[] d = MessageDigest.getInstance("SHA-256").digest(k.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder("com.poem.p");
        for (int i = 0; i < 8; i++) b.append(String.format("%02x", d[i]));
        return b.toString();
    }

    public static int versionCode() { return versionCode(0); }

    /** Newer than the build time says AND newer than the installed version we are updating (atLeast). */
    public static int versionCode(int atLeast) { return (int) Math.max(Math.max(2, atLeast), System.currentTimeMillis() / 60000L - 28_000_000L); }

    /**
     * template = prebuilt reader apk (unsigned). icons = pairs {template placeholder png bytes, new bytes} — each template file
     * whose bytes equal a placeholder is replaced (found by content, so it works whatever path the build gave it).
     * Returns true if every given icon was placed. tmp = scratch file. The signed apk is written to out.
     */
    public static boolean apk(File template, java.util.List<byte[][]> icons, HtmlPoem h, String appName, String appId, Key key, File tmp, OutputStream out) throws Exception {
        return apk(template, icons, h, appName, appId, key, tmp, out, 0);
    }

    /** minVersion: the new app's versionCode is at least this (so it installs as an update over an installed app of that version). */
    public static boolean apk(File template, java.util.List<byte[][]> icons, HtmlPoem h, String appName, String appId, Key key, File tmp, OutputStream out, int minVersion) throws Exception {
        try (RandomAccessFile t = new RandomAccessFile(template, "r"); RandomAccessFile w = new RandomAccessFile(tmp, "rw")) {
            ArrayList<Zip.Entry> es = Zip.list(t);
            Zip.W z = new Zip.W(w);
            java.util.HashMap<String, byte[]> repl = new java.util.HashMap<>();
            int wanted = 0;
            if (icons != null) for (byte[][] pr : icons) {
                if (pr == null || pr[0] == null || pr[1] == null) continue;
                wanted++;
                boolean found = false;
                for (Zip.Entry e : es) if (e.size == pr[0].length && e.name.endsWith(".png") && java.util.Arrays.equals(Zip.read(t, e), pr[0])) { repl.put(e.name, pr[1]); found = true; }
                if (!found) wanted += 1000; // marks "not all placed"
            }
            boolean man = false;
            final String name = appName == null || appName.trim().isEmpty() ? (h.title.isEmpty() ? "قصيدة" : h.title) : appName.trim();
            for (Zip.Entry e : es) {
                String n = e.name;
                if (n.startsWith("META-INF/") && (n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".EC") || n.endsWith(".DSA") || n.equals("META-INF/MANIFEST.MF"))) continue;
                boolean ours = false; for (String o : OURS) if (o.equals(n)) ours = true;
                if (ours) continue;
                if (n.equals("AndroidManifest.xml")) {
                    byte[] m = Axml.patch(Zip.read(t, e), s -> s.equals(LABEL_MARK) ? name : s.contains(TEMPLATE_ID) ? s.replace(TEMPLATE_ID, appId) : s, versionCode(minVersion));
                    z.put(n, m, true); man = true; continue;
                }
                byte[] r = repl.get(n);
                if (r != null) { z.put(n, r, false); continue; }
                z.copyRaw(t, e);
            }
            if (!man) throw new IllegalStateException("القالب ناقص (مافيهوش AndroidManifest.xml)");
            z.put("assets/d.json", h.dJson.getBytes(StandardCharsets.UTF_8), true);
            z.put("assets/page.html", h.pageTemplate.getBytes(StandardCharsets.UTF_8), true);
            z.put("assets/poem.txt", h.poemTxt.getBytes(StandardCharsets.UTF_8), true);
            z.put("assets/audio.mime", h.mime.getBytes(StandardCharsets.UTF_8), false);
            z.putFile("assets/audio.bin", h.audio);
            long[] cd = z.finish();
            V2.sign(w, cd[0], cd[1], key, out);
            return wanted < 1000;
        }
    }

    /** Adaptive icon colour: the most common colour of the picture's outer edge (its frame/background); white if the edge is transparent. */
    public static int edgeColor(int[] argb, int w, int h) {
        java.util.HashMap<Integer, Integer> cnt = new java.util.HashMap<>();
        int band = Math.max(1, Math.min(w, h) / 50), best = 0xffffffff, bn = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (x >= band && x < w - band && y >= band && y < h - band) continue;
            int c = argb[y * w + x];
            if ((c >>> 24) < 128) continue;
            int q = 0xff000000 | (((c >> 16) & 0xf8) << 16) | (((c >> 8) & 0xf8) << 8) | (c & 0xf8); // groups near-identical shades
            int k = cnt.merge(q, 1, Integer::sum);
            if (k > bn) { bn = k; best = q; }
        }
        if (bn == 0) return 0xffffffff;
        // average the real pixels of that group (exact colour, not the rounded one)
        long r = 0, g = 0, b = 0, n = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (x >= band && x < w - band && y >= band && y < h - band) continue;
            int c = argb[y * w + x];
            if ((c >>> 24) < 128) continue;
            int q = 0xff000000 | (((c >> 16) & 0xf8) << 16) | (((c >> 8) & 0xf8) << 8) | (c & 0xf8);
            if (q != best) continue;
            r += (c >> 16) & 0xff; g += (c >> 8) & 0xff; b += c & 0xff; n++;
        }
        return 0xff000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
    }

    /** Size of the adaptive canvas and of the picture inside it (the part every launcher shape shows fully). */
    public static final int AD_SIZE = 432, AD_INNER = 288;

    /** Windows reader: reader.exe (template) + payload + footer. */
    public static void exe(InputStream readerExe, HtmlPoem h, String appName, byte[] iconPng, OutputStream out) throws Exception {
        long pos = 0; byte[] b = new byte[1 << 20]; int k;
        while ((k = readerExe.read(b)) > 0) { out.write(b, 0, k); pos += k; }
        long start = pos;
        String name = appName == null || appName.trim().isEmpty() ? h.title : appName.trim();
        pos += entry(out, "name.txt", name.getBytes(StandardCharsets.UTF_8));
        pos += entry(out, "d.json", h.dJson.getBytes(StandardCharsets.UTF_8));
        pos += entry(out, "audio.mime", h.mime.getBytes(StandardCharsets.UTF_8));
        if (iconPng != null) pos += entry(out, "icon.png", iconPng);
        byte[] hd = header("audio.bin", h.audio.length()); out.write(hd);
        try (InputStream in = new FileInputStream(h.audio)) { while ((k = in.read(b)) > 0) out.write(b, 0, k); }
        byte[] f = new byte[16];
        for (int i = 0; i < 8; i++) f[i] = (byte) (start >> (8 * i));
        System.arraycopy("POEMEXE1".getBytes(StandardCharsets.US_ASCII), 0, f, 8, 8);
        out.write(f);
        out.flush();
    }

    static byte[] header(String n, long len) {
        byte[] nm = n.getBytes(StandardCharsets.UTF_8), h = new byte[4 + nm.length + 8];
        for (int i = 0; i < 4; i++) h[i] = (byte) (nm.length >> (8 * i));
        System.arraycopy(nm, 0, h, 4, nm.length);
        for (int i = 0; i < 8; i++) h[4 + nm.length + i] = (byte) (len >> (8 * i));
        return h;
    }

    static long entry(OutputStream o, String n, byte[] d) throws java.io.IOException { byte[] h = header(n, d.length); o.write(h); o.write(d); return h.length + d.length; }
}
