package app.htmlapp;

import android.graphics.Color;

/** The same colour themes as the web tool. */
final class Themes {
    private Themes() {}

    static final class T {
        final String id, name;
        final boolean dark;
        String group = "";
        final int bg, card, tx, mu, ac, mk, ln, hl, on;
        /** The big tracking band on the whole line: its own colour (bd), strength (ba) and extra padding in dp (bp). By default it follows the word box colour (hl). */
        int bd, bp;
        float ba = .35f;

        T(String id, String name, boolean dark, int bg, int card, int tx, int mu, int ac, int mk, int ln, int hl, int on) {
            this.id = id; this.name = name; this.dark = dark; this.bg = bg; this.card = card; this.tx = tx;
            this.mu = mu; this.ac = ac; this.mk = mk; this.ln = ln; this.hl = hl; this.on = on;
            this.bd = hl;
        }
    }

    static int c(String s) { return Color.parseColor(s); }

    static int mix(int a, int b, float t) {
        int r = Math.round(Color.red(a) * (1 - t) + Color.red(b) * t);
        int g = Math.round(Color.green(a) * (1 - t) + Color.green(b) * t);
        int bl = Math.round(Color.blue(a) * (1 - t) + Color.blue(b) * t);
        return Color.rgb(r, g, bl);
    }

    static T dk(String id, String name, String tx, String ac, String mk) {
        int t = c(tx), black = c("#000000");
        T r = new T(id, name, true, black, c("#0c0c0e"), t, mix(t, black, .5f), c(ac), c(mk),
                mix(t, black, .9f), mix(t, black, .74f), c("#0b0b0b"));
        r.group = "night";
        return r;
    }

    /** Dark theme with its own (non-black) background. */
    static T dg(String id, String name, String bg, String card, String tx, String ac, String mk) {
        int t = c(tx), cd = c(card);
        T r = new T(id, name, true, c(bg), cd, t, mix(t, c("#000000"), .5f), c(ac), c(mk), mix(t, cd, .86f), mix(t, cd, .72f), c("#0b0b0b"));
        r.group = "night";
        return r;
    }

    /** Light theme: muted/line colours derived like the web tool. */
    static T lt(String id, String name, String bg, String card, String tx, String ac, String mk, String hl) {
        int t = c(tx), b = c(bg), cd = c(card);
        T r = new T(id, name, false, b, cd, t, mix(t, b, .45f), c(ac), c(mk), mix(t, cd, .88f), c(hl), c("#ffffff"));
        r.group = "day";
        return r;
    }

    static final T AUTO_LIGHT = new T("auto", "تلقائي", false, c("#f6f6f6"), c("#ffffff"), c("#1b1b1b"), c("#8a8a8e"),
            c("#3e91ff"), c("#ff8a00"), c("#e6e6e6"), c("#ffe680"), c("#ffffff"));
    static final T AUTO_DARK = new T("auto", "تلقائي", true, c("#000000"), c("#1c1c1e"), c("#ececec"), c("#8e8e93"),
            c("#3e91ff"), c("#ffb347"), c("#2c2c2e"), c("#6b5a00"), c("#ffffff"));

    static final T[] ALL = new T[]{
            AUTO_LIGHT,
            lt("light", "أبيض", "#f6f6f6", "#ffffff", "#1b1b1b", "#3e91ff", "#ff8a00", "#ffe680"),
            lt("paper", "ورق قديم", "#efe6d2", "#f8f1e1", "#3f3324", "#a8662b", "#c0392b", "#f3d58a"),
            lt("mint", "نعناعي", "#e9f4ee", "#f6fbf8", "#1d3a2c", "#1f9d6a", "#d9822b", "#c8efc0"),
            lt("sky", "سماوي", "#e8f0fa", "#f7faff", "#18283d", "#2f7fd8", "#e07b39", "#cfe4ff"),
            lt("blush", "وردي هادي", "#f8ecee", "#fffafa", "#3a2328", "#c4506b", "#d98a1f", "#ffd9de"),
            lt("sand", "رملي", "#f1ebe1", "#fbf8f2", "#332b22", "#8b6b3d", "#b94a2c", "#f0dcae"),
            dk("amber", "عنبر", "#f1d6a3", "#ffb454", "#ff8f5a"),
            dk("ice", "جليد", "#cfe6ff", "#6cb8ff", "#ffd27a"),
            dk("emerald", "زمرّد", "#c4efd5", "#4fd49b", "#ffd27a"),
            dk("gold", "ذهبي", "#eed796", "#e6b94d", "#ff9d6e"),
            dk("lavender", "بنفسجي", "#dccfff", "#a68bff", "#ffc27a"),
            dk("rose", "وردي ذهبي", "#f5d2cb", "#ff8f9e", "#ffd27a"),
            dk("white", "أبيض ناصع", "#f4f4f4", "#3e91ff", "#ffb347"),
            dg("graphite", "رمادي داكن", "#17181b", "#212226", "#e4e4e6", "#8ab4f8", "#ffb86b"),
            dg("navy", "كحلي", "#0b1220", "#121b2d", "#d5e1f5", "#6ea8ff", "#ffcf70"),
            dg("forest", "غابة ليلية", "#0c1410", "#132019", "#d3ead9", "#5fcf95", "#ffd27a"),
            dk("silver", "فضي", "#e2e2e2", "#9ab0c8", "#ffcc66"),
            dg("plum", "برقوقي", "#140d18", "#1d1423", "#ead6f0", "#c58af9", "#ffd27a"),
            dg("coffee", "قهوة", "#16110d", "#211a14", "#efdcc5", "#d9a066", "#ff9d6e"),
            lt("lilac", "ليلكي", "#efeaf7", "#fbf9ff", "#2a2238", "#7b5cc4", "#d9822b", "#e3d6ff"),
            lt("cream", "كريمي", "#f7f2e7", "#fffdf7", "#2e2a22", "#b07a2a", "#c0392b", "#f6e2a8")
    };

    // ---------------------------------------------------------------- per-theme customisation

    /** Preference key of the customisation of the theme that is showing (auto has one for light and one for dark). */
    static String cuKey(String themeId, T resolved) {
        String id = themeId == null ? "auto" : themeId;
        return "cu_" + ("auto".equals(id) ? (resolved.dark ? "auto_d" : "auto_l") : id);
    }

    static int parse(String s, int def) {
        if (s == null || s.isEmpty()) return def;
        try { return Color.parseColor(s.startsWith("#") ? s : "#" + s); } catch (Exception e) { return def; }
    }

    static String hex(int c) { return String.format(java.util.Locale.US, "#%06x", c & 0xffffff); }

    /**
     * The theme with the user's changes. o (JSON) may hold:
     * bg = background level 0..100 (dark: 0 = pure black … 100 = dark grey; light: 0 = pure white … 100 = tinted paper),
     * tx = text, ac = buttons/accent, mk = current word, hl = tracking band colour, hs = band strength 0..100.
     * Anything missing keeps the theme's own value; a bad value is ignored (never breaks the theme).
     */
    static T custom(T b, String json) {
        if (json == null || json.isEmpty() || "{}".equals(json)) return b;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            int bg = b.bg, card = b.card;
            if (o.has("bg")) {
                float t = Math.max(0, Math.min(100, o.optInt("bg", 0))) / 100f;
                if (b.dark) { bg = t <= 0 ? 0xff000000 : mix(c("#000000"), mix(c("#2e2e33"), b.ac, .10f), t); card = mix(bg, c("#ffffff"), .07f); }
                else { bg = mix(c("#ffffff"), mix(c("#dcd6c8"), b.ac, .08f), t); card = mix(bg, c("#ffffff"), .62f); }
            }
            // how much the cards (verses, sheets, bars) stand out from the background: 0 = the same colour (true black stays black)
            if (o.has("cd")) {
                float k = Math.max(0, Math.min(100, o.optInt("cd", 0))) / 100f;
                card = k <= 0 ? bg : b.dark ? mix(bg, c("#ffffff"), .16f * k) : mix(bg, c("#ffffff"), k);
                if (!b.dark && k > 0 && (bg & 0xffffff) == 0xffffff) card = mix(bg, c("#000000"), .05f * k);
            }
            int tx = parse(o.optString("tx", null), b.tx);
            int ac = parse(o.optString("ac", null), b.ac);
            int mk = parse(o.optString("mk", null), b.mk);
            boolean txC = o.has("tx") || o.has("bg") || o.has("cd");
            int mu = txC ? mix(tx, bg, b.dark ? .5f : .45f) : b.mu;
            int ln = txC ? mix(tx, card, b.dark ? .88f : .88f) : b.ln;
            int hl = b.hl;
            if (o.has("hl") || o.has("hs")) {
                int base = parse(o.optString("hl", null), b.dark ? tx : b.hl);
                float st = (o.has("hs") ? Math.max(0, Math.min(100, o.optInt("hs", 50))) : 50) / 100f;
                hl = b.dark ? mix(bg, base, .12f + .38f * st) : mix(c("#ffffff"), base, .35f + .65f * st);
            } else if (o.has("bg") && b.dark) hl = mix(tx, bg, .74f);
            T r = new T(b.id, b.name, b.dark, bg, card, tx, mu, ac, mk, ln, hl, b.on);
            r.group = b.group;
            // الشريط الكبير على السطر كله: تابع للمربع (الافتراضي) أو مستقل بلونه وقوته (bf = 0)
            if (o.optInt("bf", 1) == 0) {
                r.bd = parse(o.optString("bc", null), hl);
                float bs = Math.max(0, Math.min(100, o.optInt("bs", 50))) / 100f;
                r.ba = .08f + .62f * bs;
            }
            r.bp = Math.round(Math.max(0, Math.min(100, o.optInt("bpp", 0))) * 14f / 100f);
            return r;
        } catch (Exception e) {
            return b;
        }
    }

    static T resolve(String id, boolean systemDark) {
        if (id == null || id.equals("auto")) return systemDark ? AUTO_DARK : AUTO_LIGHT;
        for (T t : ALL) if (t.id.equals(id)) return t;
        return systemDark ? AUTO_DARK : AUTO_LIGHT;
    }
}
