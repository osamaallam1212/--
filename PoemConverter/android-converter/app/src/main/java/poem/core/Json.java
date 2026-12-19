package poem.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Tiny JSON reader (the poem data only needs reading). */
public final class Json {
    private Json() {}
    public static final class Obj extends LinkedHashMap<String, Object> { public Object getOr(String k, Object d) { Object v = get(k); return v == null ? d : v; } }

    public static Object parse(String s) { int[] p = {0}; Object v = val(s, p); return v; }

    static void ws(String s, int[] p) { while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++; }

    static Object val(String s, int[] p) {
        ws(s, p);
        char c = s.charAt(p[0]);
        if (c == '{') {
            Obj o = new Obj(); p[0]++; ws(s, p);
            if (s.charAt(p[0]) == '}') { p[0]++; return o; }
            while (true) { ws(s, p); String k = str(s, p); ws(s, p); p[0]++; o.put(k, val(s, p)); ws(s, p); char d = s.charAt(p[0]++); if (d == '}') return o; }
        }
        if (c == '[') {
            ArrayList<Object> a = new ArrayList<>(); p[0]++; ws(s, p);
            if (s.charAt(p[0]) == ']') { p[0]++; return a; }
            while (true) { a.add(val(s, p)); ws(s, p); char d = s.charAt(p[0]++); if (d == ']') return a; }
        }
        if (c == '"') return str(s, p);
        if (s.startsWith("true", p[0])) { p[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", p[0])) { p[0] += 5; return Boolean.FALSE; }
        if (s.startsWith("null", p[0])) { p[0] += 4; return null; }
        int a = p[0]; while (p[0] < s.length() && "+-0123456789.eE".indexOf(s.charAt(p[0])) >= 0) p[0]++;
        if (a == p[0]) throw new IllegalArgumentException("JSON غلط عند " + a);
        return Double.parseDouble(s.substring(a, p[0]));
    }

    static String str(String s, int[] p) {
        StringBuilder b = new StringBuilder(); p[0]++;
        while (true) {
            char c = s.charAt(p[0]++);
            if (c == '"') return b.toString();
            if (c == '\\') {
                char e = s.charAt(p[0]++);
                switch (e) { case 'n': b.append('\n'); break; case 't': b.append('\t'); break; case 'r': b.append('\r'); break; case 'b': b.append('\b'); break; case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16)); p[0] += 4; break; default: b.append(e); }
            } else b.append(c);
        }
    }

    /** Number as JavaScript prints it for these values (0.5, 12, 3.25). */
    public static String num(Object o) {
        double d = o instanceof Number ? ((Number) o).doubleValue() : 0;
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return String.valueOf((long) d);
        return String.valueOf(d);
    }
}
