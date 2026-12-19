package app.htmlapp;

import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/** Text helpers ported 1:1 from the web reader (normalisation, fuzzy match, time format). */
final class Text {
    private Text() {}

    private static final Pattern DIA = Pattern.compile("[ً-ٰـ]");
    private static final Pattern ALEF = Pattern.compile("[أإآٱ]");
    private static final Pattern NONW = Pattern.compile("[^\\p{L}\\p{N}]");

    /** Same as the web nk(): drop harakat/tatweel, unify alef/ya/ta-marbuta, lower case, keep letters and digits. */
    static String nk(String w) {
        String s = DIA.matcher(w).replaceAll("");
        s = ALEF.matcher(s).replaceAll("ا");
        s = s.replace('ى', 'ي').replace('ة', 'ه').toLowerCase(Locale.ROOT);
        return NONW.matcher(s).replaceAll("");
    }

    static int lev(String a, String b) {
        int m = a.length(), n = b.length();
        if (m == 0 || n == 0) return Math.max(m, n);
        int[] p = new int[n + 1], c = new int[n + 1];
        for (int j = 0; j <= n; j++) p[j] = j;
        for (int i = 1; i <= m; i++) {
            c[0] = i;
            for (int j = 1; j <= n; j++) {
                c[j] = Math.min(Math.min(p[j] + 1, c[j - 1] + 1), p[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            int[] t = p; p = c; c = t;
        }
        return p[n];
    }

    /** The patched wordMatches() of the web tool. */
    static boolean matches(String w, String t, boolean fuzzy, int pct) {
        if (w.contains(t)) return true;
        if (!fuzzy) return false;
        if (t.contains(w) && w.length() > 2) return true;
        int d = t.length() < 3 ? 0 : (int) Math.round(t.length() * pct / 100.0 * .4);
        if (d <= 0 || Math.abs(w.length() - t.length()) > d) return false;
        return lev(w, t) <= d;
    }

    /** Result of a search: matching lines in order, and the matching word indexes of each. */
    static final class Hits {
        final int[] lines;
        final int[][] words;   // parallel to lines

        Hits(int[] l, int[][] w) { lines = l; words = w; }
    }

    static Hits search(String[][] nkw, String query, boolean fuzzy, int pct) {
        String[] raw = query.trim().split("\\s+");
        ArrayList<String> qt = new ArrayList<>();
        for (String r : raw) { String x = nk(r); if (!x.isEmpty()) qt.add(x); }
        if (qt.isEmpty()) return new Hits(new int[0], new int[0][]);
        int need = (int) Math.ceil(qt.size() * .7);
        ArrayList<Integer> lines = new ArrayList<>();
        ArrayList<int[]> words = new ArrayList<>();
        for (int i = 0; i < nkw.length; i++) {
            String[] lt = nkw[i];
            if (lt == null) continue;
            int ok = 0;
            int[] mw = new int[lt.length];
            int mc = 0;
            for (String t : qt) {
                boolean f = false;
                for (int k = 0; k < lt.length; k++) {
                    String w = lt[k];
                    if (!w.isEmpty() && matches(w, t, fuzzy, pct)) {
                        f = true;
                        boolean seen = false;
                        for (int z = 0; z < mc; z++) if (mw[z] == k) { seen = true; break; }
                        if (!seen) mw[mc++] = k;
                    }
                }
                if (f) ok++;
            }
            if (ok >= need) {
                lines.add(i);
                int[] r = new int[mc];
                System.arraycopy(mw, 0, r, 0, mc);
                words.add(r);
            }
        }
        int[] l = new int[lines.size()];
        for (int i = 0; i < l.length; i++) l[i] = lines.get(i);
        return new Hits(l, words.toArray(new int[0][]));
    }

    /** Web fm(): h:mm:ss or m:ss. */
    static String fm(double sec) {
        long x = Math.max(0, (long) sec);
        long h = x / 3600, m = (x % 3600) / 60, s = x % 60;
        return (h > 0 ? h + ":" + (m < 10 ? "0" : "") : "") + m + ":" + (s < 10 ? "0" : "") + s;
    }

    static String num(float v) {
        if (Math.abs(v - Math.round(v)) < 0.001f) return String.valueOf(Math.round(v));
        String s = String.format(Locale.US, "%.2f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
