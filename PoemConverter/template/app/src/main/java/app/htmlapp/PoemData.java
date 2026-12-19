package app.htmlapp;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;

/**
 * The poem, read from assets/poem.txt (written by tools/prepare-native.mjs).
 * Format: line 1 = title, line 2 = "1" if right-to-left, then one text line per poem line:
 * an empty line is a gap, otherwise "word TAB startSeconds TAB word TAB startSeconds ...".
 */
final class PoemData {
    String title = "";
    boolean rtl = true;
    int n;                      // lines including gaps
    String[][] words;           // words[i] == null for a gap
    double[] lineT;             // start time of the line, NaN for a gap
    int[] firstFlat;            // index of the first word of the line in the flat arrays, -1 for a gap
    int[] verses;               // line indexes that are not gaps, ascending
    double[] wStart;            // flat: start time of every word, in order
    int[] wLine;                // flat: line of every word
    int[] wIdx;                 // flat: position of the word inside its line

    static PoemData parse(BufferedReader r) throws IOException {
        PoemData p = new PoemData();
        String t = r.readLine();
        p.title = t == null ? "" : t;
        String f = r.readLine();
        p.rtl = f == null || !f.trim().equals("0");
        ArrayList<String[]> ws = new ArrayList<>();
        ArrayList<double[]> ts = new ArrayList<>();
        String s;
        int total = 0;
        while ((s = r.readLine()) != null) {
            if (s.isEmpty()) { ws.add(null); ts.add(null); continue; }
            String[] a = s.split("\t", -1);
            int k = a.length / 2;
            if (k == 0) { ws.add(null); ts.add(null); continue; }
            String[] w = new String[k];
            double[] d = new double[k];
            for (int i = 0; i < k; i++) {
                w[i] = a[2 * i];
                try { d[i] = Double.parseDouble(a[2 * i + 1]); } catch (NumberFormatException e) { d[i] = 0; }
            }
            ws.add(w); ts.add(d);
            total += k;
        }
        p.n = ws.size();
        p.words = new String[p.n][];
        p.lineT = new double[p.n];
        p.firstFlat = new int[p.n];
        p.wStart = new double[total];
        p.wLine = new int[total];
        p.wIdx = new int[total];
        int vc = 0, pos = 0;
        for (int i = 0; i < p.n; i++) {
            String[] w = ws.get(i);
            if (w == null) { p.lineT[i] = Double.NaN; p.firstFlat[i] = -1; continue; }
            p.words[i] = w;
            double[] d = ts.get(i);
            p.lineT[i] = d[0];
            p.firstFlat[i] = pos;
            vc++;
            for (int k = 0; k < w.length; k++) {
                p.wStart[pos] = d[k];
                p.wLine[pos] = i;
                p.wIdx[pos] = k;
                pos++;
            }
        }
        p.verses = new int[vc];
        int q = 0;
        for (int i = 0; i < p.n; i++) if (p.words[i] != null) p.verses[q++] = i;
        return p;
    }

    /** From the reader's data object D ({title, rtl, lines:[[word, start, end, ...] | null]}) — the AudioStory format. */
    static PoemData fromD(org.json.JSONObject d) throws Exception {
        StringBuilder sb = new StringBuilder();
        String t = d.optString("title", "");
        sb.append(t.replaceAll("[\\t\\r\\n]+", " ").trim()).append('\n');
        sb.append(d.optBoolean("rtl", true) ? "1" : "0").append('\n');
        org.json.JSONArray L = d.getJSONArray("lines");
        for (int i = 0; i < L.length(); i++) {
            org.json.JSONArray l = L.optJSONArray(i);
            if (l == null || l.length() == 0) { sb.append('\n'); continue; }
            for (int k = 0; k < l.length(); k++) {
                org.json.JSONArray w = l.getJSONArray(k);
                if (k > 0) sb.append('\t');
                sb.append(w.optString(0, "").replaceAll("[\\t\\r\\n]+", " ").trim()).append('\t').append(w.optDouble(1, 0));
            }
            sb.append('\n');
        }
        return parse(new BufferedReader(new java.io.StringReader(sb.toString())));
    }

    /** Index of the word being read at time t: the last word that started at or before t (0 before the first). */
    int wordAt(double t) {
        int lo = 0, hi = wStart.length - 1;
        if (hi < 0) return -1;
        while (lo < hi) {
            int m = (lo + hi + 1) >> 1;
            if (wStart[m] <= t) lo = m; else hi = m - 1;
        }
        return lo;
    }

    String lineText(int i) {
        String[] w = words[i];
        if (w == null) return "";
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < w.length; k++) { if (k > 0) b.append(' '); b.append(w[k]); }
        return b.toString();
    }
}
