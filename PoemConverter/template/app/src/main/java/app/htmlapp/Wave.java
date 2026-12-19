package app.htmlapp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;

/** Line waving (right / left alternation) - the web tool's "Z" state and its plan, ported 1:1. */
final class Wave {
    static final class Seg { int a = 1, b = 0; char s = 'r'; }
    static final class Ex { String t; Integer u, d; String q; }
    static final class Ov { String m; Character s; Integer u, d; }   // m: "ex" | "in" | null

    boolean on = false;
    ArrayList<Seg> segs = new ArrayList<>();
    ArrayList<Ex> ex = new ArrayList<>();
    int off = 80;
    double gap = 0;
    int gu = 0, gd = 0;
    HashMap<Integer, Ov> ln = new HashMap<>();

    // plan, per poem line
    char[] side;
    int[] pu, pd;

    Wave() { segs.add(new Seg()); }

    static Wave load(String json) {
        Wave z = new Wave();
        if (json == null) return z;
        try {
            JSONObject o = new JSONObject(json);
            z.on = o.optInt("on", 0) != 0;
            z.off = o.optInt("off", 80);
            z.gap = o.optDouble("gap", 0);
            JSONObject gx = o.optJSONObject("gx");
            if (gx != null) { z.gu = gx.optInt("u", 0); z.gd = gx.optInt("d", 0); }
            JSONArray sa = o.optJSONArray("segs");
            if (sa != null && sa.length() > 0) {
                z.segs.clear();
                for (int i = 0; i < sa.length(); i++) {
                    JSONObject s = sa.getJSONObject(i);
                    Seg g = new Seg();
                    g.a = s.optInt("a", 1); g.b = s.optInt("b", 0);
                    g.s = "l".equals(s.optString("s", "r")) ? 'l' : 'r';
                    z.segs.add(g);
                }
            }
            JSONArray ea = o.optJSONArray("ex");
            if (ea != null) for (int i = 0; i < ea.length(); i++) {
                JSONObject e = ea.getJSONObject(i);
                Ex x = new Ex();
                x.t = e.optString("t", "");
                x.u = e.isNull("u") || !e.has("u") ? null : e.optInt("u");
                x.d = e.isNull("d") || !e.has("d") ? null : e.optInt("d");
                if (!x.t.isEmpty()) z.ex.add(x);
            }
            JSONObject lo = o.optJSONObject("ln");
            if (lo != null) {
                Iterator<String> it = lo.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject v = lo.getJSONObject(k);
                    Ov ov = new Ov();
                    if (v.has("m") && !v.isNull("m")) ov.m = v.optString("m");
                    if (v.has("s") && !v.isNull("s")) ov.s = "l".equals(v.optString("s")) ? 'l' : 'r';
                    if (v.has("u") && !v.isNull("u")) ov.u = v.optInt("u");
                    if (v.has("d") && !v.isNull("d")) ov.d = v.optInt("d");
                    z.ln.put(Integer.parseInt(k), ov);
                }
            }
        } catch (Exception ignored) { }
        return z;
    }

    String save() {
        try {
            JSONObject o = new JSONObject();
            o.put("on", on ? 1 : 0);
            o.put("off", off);
            o.put("gap", gap);
            o.put("gx", new JSONObject().put("u", gu).put("d", gd));
            JSONArray sa = new JSONArray();
            for (Seg g : segs) sa.put(new JSONObject().put("a", g.a).put("b", g.b).put("s", String.valueOf(g.s)));
            o.put("segs", sa);
            JSONArray ea = new JSONArray();
            for (Ex x : ex) {
                JSONObject e = new JSONObject().put("t", x.t);
                e.put("u", x.u == null ? JSONObject.NULL : x.u);
                e.put("d", x.d == null ? JSONObject.NULL : x.d);
                ea.put(e);
            }
            o.put("ex", ea);
            JSONObject lo = new JSONObject();
            for (java.util.Map.Entry<Integer, Ov> en : ln.entrySet()) {
                Ov v = en.getValue();
                JSONObject j = new JSONObject();
                if (v.m != null) j.put("m", v.m);
                if (v.s != null) j.put("s", String.valueOf(v.s));
                if (v.u != null) j.put("u", v.u);
                if (v.d != null) j.put("d", v.d);
                lo.put(String.valueOf(en.getKey()), j);
            }
            o.put("ln", lo);
            return o.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Exclusion words that match poem line i. */
    ArrayList<Ex> exMatch(PoemData p, String[][] nkw, int i) {
        ArrayList<Ex> r = new ArrayList<>();
        if (p.words[i] == null || ex.isEmpty()) return r;
        String raw = p.lineText(i);
        for (Ex o : ex) {
            if (o.t == null || o.t.isEmpty()) continue;
            if (raw.contains(o.t)) { r.add(o); continue; }
            if (o.q == null) o.q = Text.nk(o.t);
            if (o.q.isEmpty() || nkw == null || nkw[i] == null) continue;
            for (String w : nkw[i]) if (w.contains(o.q)) { r.add(o); break; }
        }
        return r;
    }

    void build(PoemData p, String[][] nkw) {
        int n = p.n;
        side = new char[n];
        pu = new int[n];
        pd = new int[n];
        if (!on) return;
        int nv = p.verses.length;
        for (Seg sg : segs) {
            int a = Math.max(1, sg.a);
            int b = sg.b > 0 ? Math.min(sg.b, nv) : nv;
            char s = sg.s == 'l' ? 'l' : 'r';
            for (int o = a; o <= b; o++) {
                int i = p.verses[o - 1];
                Ov ov = ln.get(i);
                String m = ov == null ? null : ov.m;
                ArrayList<Ex> mt = null;
                boolean isEx = false;
                if (!"in".equals(m) && !"ex".equals(m)) { mt = exMatch(p, nkw, i); isEx = !mt.isEmpty(); }
                if ("ex".equals(m) || (!"in".equals(m) && isEx)) {
                    if (mt == null) mt = exMatch(p, nkw, i);
                    int u = gu, d = gd;
                    if (!mt.isEmpty()) {
                        u = 0; d = 0;
                        for (Ex x : mt) {
                            u = Math.max(u, x.u == null ? gu : x.u);
                            d = Math.max(d, x.d == null ? gd : x.d);
                        }
                    }
                    side[i] = 0; pu[i] = u; pd[i] = d;
                    continue;
                }
                side[i] = (ov != null && ov.s != null) ? ov.s : s;
                pu[i] = 0; pd[i] = 0;
                s = s == 'r' ? 'l' : 'r';
            }
        }
        for (java.util.Map.Entry<Integer, Ov> en : ln.entrySet()) {
            int k = en.getKey();
            if (k < 0 || k >= n) continue;
            Ov o = en.getValue();
            if (o.u != null) pu[k] = o.u;
            if (o.d != null) pd[k] = o.d;
        }
    }

    /** Spacing above line i in em (web: top = gap + u*2.1 when waving is on). */
    double topEm(int i) {
        if (!on || side == null) return 0;
        return Math.round((gap + pu[i] * 2.1) * 100) / 100.0;
    }

    double bottomEm(int i) {
        if (!on || pd == null) return 0;
        return pd[i] * 2.1;
    }
}
