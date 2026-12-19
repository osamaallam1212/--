package poem.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A poem-reader HTML (AudioStory / poem tools) read in one pass, any size:
 * the audio blocks (<script class="ad">, base64) are decoded straight to a file; the rest of the page is kept small.
 * Gives: the reader data D (exact text), the page template (audio ⇒ marker, D ⇒ marker), title, direction, poem.txt.
 */
public final class HtmlPoem {
    public String dJson, pageTemplate, title = "", mime = "audio/mpeg", poemTxt;
    public boolean rtl = true;
    public File audio; public long audioBytes; public int blocks, lines, words;

    static final String AUDIO_MARK = "<!--__AUDIO_BLOCKS__-->", D_MARK = "__POEM_D_JSON__";
    static final byte[] B64 = new byte[256];
    static { java.util.Arrays.fill(B64, (byte) -1); String a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"; for (int i = 0; i < 64; i++) B64[a.charAt(i)] = (byte) i; }

    public static HtmlPoem read(InputStream in0, File audioOut) throws Exception {
        HtmlPoem h = new HtmlPoem();
        h.audio = audioOut;
        BufferedInputStream in = new BufferedInputStream(in0, 1 << 20);
        // لازم يكون ملف صفحة (HTML) — مش صوت ولا صورة: أول حاجة في الملف لازم تبقى '<' (بعد مسافات/BOM)
        in.mark(4096);
        byte[] head = new byte[4096];
        int hn = 0, hk;
        while (hn < head.length && (hk = in.read(head, hn, head.length - hn)) > 0) hn += hk;
        in.reset();
        int fi = 0;
        if (hn >= 3 && (head[0] & 0xff) == 0xEF && (head[1] & 0xff) == 0xBB && (head[2] & 0xff) == 0xBF) fi = 3;
        while (fi < hn && (head[fi] == ' ' || head[fi] == '\t' || head[fi] == '\r' || head[fi] == '\n')) fi++;
        if (fi >= hn || head[fi] != '<') throw new IllegalArgumentException("الملف ده مش ملف قصيدة HTML (ممكن يكون صوت أو صورة). اختار ملف الـ .html اللي طالع من AudioStory أو أداة الشعر");
        ByteArrayOutputStream page = new ByteArrayOutputStream();
        final long PAGE_MAX = 64L << 20; // الصفحة من غير الصوت صغيرة؛ أكبر من كده ⇒ مش ملف قارئ (وعشان الذاكرة ماتخلصش)
        OutputStream au = null;
        try {
            int c;
            while ((c = in.read()) >= 0) {
                if (page.size() > PAGE_MAX) throw new IllegalArgumentException("الملف ده مش بصيغة قارئ القصيدة (الصوت مش محطوط في <script class=\"ad\">). افتحه في AudioStory أو أداة الشعر واحفظه تاني");
                if (c != '<') { page.write(c); continue; }
                ByteArrayOutputStream tag = new ByteArrayOutputStream();
                tag.write('<');
                int d;
                while ((d = in.read()) >= 0) { tag.write(d); if (d == '>' || tag.size() > 600) break; }
                String t = new String(tag.toByteArray(), StandardCharsets.ISO_8859_1);
                if (t.length() > 7 && t.regionMatches(true, 0, "<script", 0, 7) && t.endsWith(">") && Pattern.compile("class\\s*=\\s*[\"']ad[\"']").matcher(t).find()) {
                    Matcher mm = Pattern.compile("data-m\\s*=\\s*[\"']([^\"']+)[\"']").matcher(t);
                    if (mm.find() && h.blocks == 0) h.mime = mm.group(1);
                    if (h.blocks == 0) page.write(AUDIO_MARK.getBytes(StandardCharsets.US_ASCII));
                    if (au == null) au = new java.io.BufferedOutputStream(new FileOutputStream(audioOut), 1 << 20);
                    int q = 0, acc = 0, pad = 0;
                    while ((d = in.read()) >= 0 && d != '<') {
                        if (d == '=') { pad++; continue; }
                        int v = B64[d & 0xff]; if (v < 0) continue;
                        acc = (acc << 6) | v; q++;
                        if (q == 4) { au.write(acc >> 16); au.write(acc >> 8); au.write(acc); h.audioBytes += 3; q = 0; acc = 0; }
                    }
                    if (q == 2) { au.write(acc >> 4); h.audioBytes += 1; } else if (q == 3) { au.write(acc >> 10); au.write(acc >> 2); h.audioBytes += 2; }
                    while (d >= 0 && d != '>') d = in.read(); // </script>
                    in.mark(1); int nl = in.read(); if (nl != '\n') { if (nl >= 0) in.reset(); }
                    h.blocks++;
                    continue;
                }
                page.write(tag.toByteArray());
            }
        } finally { if (au != null) au.close(); }
        String pg = page.toString("UTF-8");
        if (h.blocks == 0) { // older files: data:audio URI in the page
            Matcher m = Pattern.compile("data:(audio/[^;,]+);base64,([A-Za-z0-9+/=\\s]+)").matcher(pg);
            if (m.find()) {
                h.mime = m.group(1);
                byte[] bin = java.util.Base64.getMimeDecoder().decode(m.group(2));
                try (OutputStream o = new FileOutputStream(audioOut)) { o.write(bin); }
                h.audioBytes = bin.length; h.blocks = 1;
            } else { try (OutputStream o = new FileOutputStream(audioOut)) { } }
        }
        // the D object
        Matcher dm = Pattern.compile("\\bD\\s*=\\s*\\{").matcher(pg);
        if (!dm.find()) throw new IllegalArgumentException("الملف ده مش فيه بيانات قصيدة (مفيش D={...}). لازم يكون ملف من القارئ.");
        int i = pg.indexOf('{', dm.start()), depth = 0, j = i; boolean inStr = false, esc = false;
        for (; j < pg.length(); j++) {
            char ch = pg.charAt(j);
            if (inStr) { if (esc) esc = false; else if (ch == '\\') esc = true; else if (ch == '"') inStr = false; continue; }
            if (ch == '"') inStr = true; else if (ch == '{') depth++; else if (ch == '}') { depth--; if (depth == 0) { j++; break; } }
        }
        h.dJson = pg.substring(i, j);
        h.pageTemplate = pg.substring(0, i) + D_MARK + pg.substring(j);
        Json.Obj D = (Json.Obj) Json.parse(h.dJson);
        Object L = D.get("lines");
        if (!(L instanceof java.util.List)) throw new IllegalArgumentException("بيانات القصيدة مافيهاش سطور");
        h.title = clean(String.valueOf(D.getOr("title", "")));
        h.rtl = !Boolean.FALSE.equals(D.get("rtl"));
        StringBuilder sb = new StringBuilder();
        sb.append(h.title).append('\n').append(h.rtl ? "1" : "0").append('\n');
        for (Object l : (java.util.List<?>) L) {
            if (!(l instanceof java.util.List) || ((java.util.List<?>) l).isEmpty()) { sb.append('\n'); continue; }
            h.lines++;
            boolean first = true;
            for (Object w : (java.util.List<?>) l) {
                java.util.List<?> wl = (java.util.List<?>) w;
                if (!first) sb.append('\t'); first = false;
                sb.append(clean(String.valueOf(wl.get(0)))).append('\t').append(Json.num(wl.size() > 1 ? wl.get(1) : 0));
                h.words++;
            }
            sb.append('\n');
        }
        h.poemTxt = sb.toString();
        if (h.title.isEmpty()) { Matcher tm = Pattern.compile("<title[^>]*>([\\s\\S]*?)</title>", Pattern.CASE_INSENSITIVE).matcher(pg); if (tm.find()) h.title = clean(tm.group(1)); }
        return h;
    }

    static String clean(String s) { return s.replaceAll("[\\t\\r\\n]+", " ").trim(); }
}
