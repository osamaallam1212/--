package poem.converter;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Consumer;

import poem.core.ApkInfo;
import poem.core.Convert;
import poem.core.HtmlPoem;
import poem.core.Key;
import poem.core.KeyImport;

/**
 * Poem files (HTML) + images + names ⇒ a full Android app (APK) and a Windows reader (EXE) for each poem. No building.
 * Old apps: pick an APK made earlier ⇒ the converter reads its package id, version and signing certificate, so the new
 * app gets the same id, a higher version and (if the key is here) the same signature ⇒ it installs as a normal update.
 */
public class MainActivity extends Activity {
    static final int ADD = 1, IMG = 2, DIR = 3, KEY_OUT = 4, KEY_IN = 5, OLD = 6, KEY_OLD = 7;

    // palette
    static final int BG = 0xff0a0c11, SURF = 0xff131720, SURF2 = 0xff1a2030, LN = 0xff262d3d, TX = 0xfff1f3f8, MU = 0xff8d96a8,
            AC = 0xff4c8dff, AC2 = 0xff8a63ff, OK = 0xff35c98a, WARN = 0xffffb454, ERR = 0xffff6b6b;

    /** An old app (APK) the user picked: what it is and which key signed it. */
    static final class Old { ApkInfo info; String file; }

    static final class Item { Uri html, image; String file, name; Old link; }

    final ArrayList<Item> items = new ArrayList<>();
    final ArrayList<Old> olds = new ArrayList<>();
    final ArrayList<String[]> results = new ArrayList<>(); // {label, uri, note}
    final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences sp;
    LinearLayout list, oldList, resBox, outRow;
    TextView status, keyTv, dirTv, keyPill;
    View goBtn;
    ProgressBar bar;
    boolean wantApk, wantExe;
    volatile boolean busy;
    int imgFor = -1;

    // ================================================================== small builders

    float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    int dpi(float v) { return Math.round(dp(v)); }

    GradientDrawable round(int c, float r, int stroke) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(dp(r)); if (stroke != 0) g.setStroke(dpi(1), stroke); return g; }

    GradientDrawable grad(int a, int b, float r) { GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{a, b}); g.setCornerRadius(dp(r)); return g; }

    TextView text(String s, float size, int c) { TextView t = new TextView(this); t.setText(s); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size); t.setTextColor(c); return t; }

    void press(View v) {
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) x.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) x.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
            return false;
        });
    }

    TextView btn(String s, boolean primary, View.OnClickListener l) {
        TextView t = text(s, 14.5f, primary ? Color.WHITE : TX);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dpi(14), dpi(12), dpi(14), dpi(12));
        t.setBackground(primary ? grad(AC, AC2, 14) : round(SURF2, 14, LN));
        t.setOnClickListener(l);
        press(t);
        return t;
    }

    TextView chip(String s, int color) {
        TextView t = text(s, 11.5f, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dpi(9), dpi(3), dpi(9), dpi(3));
        t.setBackground(round((color & 0x00ffffff) | 0x26000000, 20, 0));
        return t;
    }

    LinearLayout.LayoutParams mw(int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); p.topMargin = dpi(top); return p; }

    LinearLayout.LayoutParams wt(float w, int start) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w); p.setMarginStart(dpi(start)); return p; }

    LinearLayout card() { LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dpi(14), dpi(14), dpi(14), dpi(14)); c.setBackground(round(SURF, 20, LN)); return c; }

    /** Numbered section title: badge + title + one-line help. */
    View head(String num, String title, String sub) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = text(num, 13, Color.WHITE);
        n.setGravity(Gravity.CENTER);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setBackground(grad(AC, AC2, 12));
        r.addView(n, new LinearLayout.LayoutParams(dpi(28), dpi(28)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 16.5f, TX); t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);
        if (sub != null) col.addView(text(sub, 12, MU));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        cp.setMarginStart(dpi(10));
        r.addView(col, cp);
        return r;
    }

    TextView pill(String s, boolean on, Consumer<Boolean> cb) {
        final boolean[] st = {on};
        TextView t = text(s, 14, on ? Color.WHITE : MU);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dpi(10), dpi(11), dpi(10), dpi(11));
        t.setBackground(on ? grad(AC, AC2, 14) : round(SURF2, 14, LN));
        t.setOnClickListener(v -> {
            st[0] = !st[0];
            t.setTextColor(st[0] ? Color.WHITE : MU);
            t.setBackground(st[0] ? grad(AC, AC2, 14) : round(SURF2, 14, LN));
            cb.accept(st[0]);
        });
        press(t);
        return t;
    }

    void appear(View v, int delay) {
        v.setAlpha(0f); v.setTranslationY(dp(10));
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(280).withEndAction(() -> v.animate().setStartDelay(0)).start();
    }

    // ================================================================== screen

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("conv", MODE_PRIVATE);
        wantApk = sp.getBoolean("apk", true);
        wantExe = sp.getBoolean("exe", false);
        if (b != null) restoreState(b);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        page.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dpi(14), dpi(10), dpi(14), dpi(18));
        sc.addView(root);
        page.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ---- header
        LinearLayout hd = new LinearLayout(this);
        hd.setOrientation(LinearLayout.VERTICAL);
        hd.setPadding(dpi(18), dpi(18), dpi(18), dpi(16));
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xff1d3a7a, 0xff3a2a7a, 0xff1a1f3a});
        hg.setCornerRadius(dp(24));
        hd.setBackground(hg);
        LinearLayout hr = new LinearLayout(this);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = text("📜", 26, Color.WHITE);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(round(0x26ffffff, 18, 0));
        hr.addView(logo, new LinearLayout.LayoutParams(dpi(54), dpi(54)));
        LinearLayout ht = new LinearLayout(this);
        ht.setOrientation(LinearLayout.VERTICAL);
        TextView h1 = text("محوّل القصايد", 24, Color.WHITE); h1.setTypeface(Typeface.DEFAULT_BOLD);
        ht.addView(h1);
        ht.addView(text("قصيدة + صورة + اسم ⇒ تطبيق كامل، من غير بناء", 12.5f, 0xffc4cbe0));
        LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        htp.setMarginStart(dpi(12));
        hr.addView(ht, htp);
        hd.addView(hr);
        keyPill = text("", 12, Color.WHITE);
        keyPill.setPadding(dpi(11), dpi(5), dpi(11), dpi(5));
        keyPill.setBackground(round(0x26ffffff, 20, 0));
        LinearLayout.LayoutParams kpp = mw(12);
        kpp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        hd.addView(keyPill, kpp);
        root.addView(hd);
        appear(hd, 0);

        // ---- 1 poems
        LinearLayout c1 = card();
        c1.addView(head("١", "القصايد", "اختار ملفات القصيدة (HTML) — وصورها لو عايز"));
        TextView add = text("＋  ضيف قصايد وصور", 15, AC);
        add.setGravity(Gravity.CENTER);
        add.setTypeface(Typeface.DEFAULT_BOLD);
        add.setPadding(dpi(14), dpi(16), dpi(14), dpi(16));
        GradientDrawable dash = round(0x1a4c8dff, 16, 0);
        dash.setStroke(dpi(1), 0x884c8dff, dp(6), dp(4));
        add.setBackground(dash);
        add.setOnClickListener(v -> pick(ADD, true));
        press(add);
        c1.addView(add, mw(12));
        c1.addView(text("الصورة اللي اسمها زي اسم ملف القصيدة بتبقى أيقونتها لوحدها.", 11.5f, MU), mw(6));
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);
        c1.addView(list, mw(4));
        root.addView(c1, mw(12));
        appear(c1, 60);

        // ---- 2 output
        LinearLayout c2 = card();
        c2.addView(head("٢", "الإخراج", "نوع الملف وفين يتحفظ"));
        outRow = new LinearLayout(this);
        outRow.addView(pill("📱  APK للموبايل", wantApk, on -> wantApk = on), wt(1, 0));
        outRow.addView(pill("🖥  EXE للكمبيوتر", wantExe, on -> wantExe = on), wt(1, 8));
        c2.addView(outRow, mw(12));
        LinearLayout fr = new LinearLayout(this);
        fr.setGravity(Gravity.CENTER_VERTICAL);
        fr.addView(btn("📁  فولدر الحفظ", false, v -> { Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE); startActivityForResult(i, DIR); }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dirTv = text("", 12.5f, MU);
        dirTv.setSingleLine(true);
        dirTv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        fr.addView(dirTv, wt(1, 10));
        c2.addView(fr, mw(10));
        root.addView(c2, mw(12));
        appear(c2, 120);

        // ---- 3 update over an old app
        LinearLayout c3 = card();
        c3.addView(head("٣", "تحديث فوق تطبيق قديم", "اختياري — عشان التطبيق الجديد يتثبّت كتحديث"));
        c3.addView(text("اختار ملف APK قديم اتعمل قبل كده. المحوّل بيعرف اسم حزمته وإصداره والمفتاح اللي اتوقّع بيه، فالتطبيق الجديد ياخد نفس الهوية وإصدار أعلى وبنفس التوقيع (لو المفتاح موجود)، فيتثبّت فوق القديم من غير ما يغيّر أي إعدادات أو يمسح بياناتك.", 12.5f, MU), mw(10));
        c3.addView(btn("📦  ضيف تطبيق قديم (APK)", false, v -> pick(OLD, true)), mw(10));
        oldList = new LinearLayout(this); oldList.setOrientation(LinearLayout.VERTICAL);
        c3.addView(oldList, mw(4));
        root.addView(c3, mw(12));
        appear(c3, 180);

        // ---- 4 key
        LinearLayout c4 = card();
        c4.addView(head("٤", "مفتاح التوقيع", "نفس المفتاح = نفس التطبيق يتحدّث"));
        keyTv = text("", 12.5f, MU);
        c4.addView(keyTv, mw(10));
        LinearLayout kr = new LinearLayout(this);
        kr.addView(btn("⬆  تصدير", false, v -> { Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("application/json"); i.putExtra(Intent.EXTRA_TITLE, "poem-signing-key.json"); startActivityForResult(i, KEY_OUT); }), wt(1, 0));
        kr.addView(btn("⬇  استيراد مفتاح", false, v -> pick(KEY_IN, false)), wt(1, 8));
        c4.addView(kr, mw(10));
        c4.addView(text("الاستيراد بيقبل ملف المفتاح (.json) أو keystore قديم (.jks / .keystore / .p12 / .bks). المفتاح الحالي بيتحفظ جنب المفاتيح، فمفيش حاجة بتضيع.", 11.5f, MU), mw(8));
        root.addView(c4, mw(12));
        appear(c4, 240);

        resBox = new LinearLayout(this); resBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(resBox, mw(14));

        // ---- bottom bar
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dpi(14), dpi(10), dpi(14), dpi(12));
        bottom.setBackgroundColor(0xff0e1118);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(AC));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(LN));
        bar.setVisibility(View.GONE);
        bottom.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(4)));
        status = text("", 12.5f, MU);
        status.setVisibility(View.GONE);
        bottom.addView(status, mw(6));
        goBtn = btn("⚡  حوّل", true, v -> convert());
        ((TextView) goBtn).setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        bottom.addView(goBtn, mw(8));
        page.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(page);
        refresh();
    }

    void pick(int code, boolean multi) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        if (code == IMG) i.setType("image/*");
        if (multi) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, code);
    }

    // ================================================================== keys

    File keyFile() { return new File(getFilesDir(), "poem-signing-key.json"); }

    File keysDir() { File d = new File(getFilesDir(), "keys"); //noinspection ResultOfMethodCallIgnored
        d.mkdirs(); return d; }

    Key key(boolean create) throws Exception {
        File f = keyFile();
        if (f.exists()) return Key.fromJson(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
        if (!create) return null;
        Key k = Key.generate("PoemConverter");
        try (OutputStream o = new FileOutputStream(f)) { o.write(k.toJson().getBytes("UTF-8")); }
        return k;
    }

    /** Every key the converter holds: the main one + the ones kept beside it (imported, or replaced earlier). */
    ArrayList<Key> library() {
        ArrayList<Key> r = new ArrayList<>();
        try { Key d = key(false); if (d != null) r.add(d); } catch (Exception ignored) { }
        File[] fs = keysDir().listFiles();
        if (fs != null) for (File f : fs) {
            try {
                Key k = Key.fromJson(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
                boolean dup = false;
                for (Key x : r) if (Arrays.equals(x.cert, k.cert)) dup = true;
                if (!dup) r.add(k);
            } catch (Exception ignored) { }
        }
        return r;
    }

    static final String KEY_BK = "poem-signing-key";

    /** Copy every key the converter holds into the output folder (outside the app, so it survives uninstalling the converter). */
    void backupKeys() {
        String d = sp.getString("dir", null);
        if (d == null) return;
        try {
            Uri tree = Uri.parse(d);
            Key main = key(false);
            for (Key k : library()) {
                String nm = main != null && Arrays.equals(main.cert, k.cert) ? KEY_BK + ".json" : KEY_BK + "-" + Key.fingerprint(k.cert).substring(0, 16) + ".json";
                Uri u = child(tree, nm, "application/json");
                try (OutputStream o = getContentResolver().openOutputStream(u, "wt")) { o.write(k.toJson().getBytes("UTF-8")); }
            }
        } catch (Throwable ignored) { }
    }

    /** Take back the keys a previous copy of the converter left in this folder. Returns how many were new. */
    int restoreKeys(Uri tree) {
        int n = 0;
        try {
            String root = DocumentsContract.getTreeDocumentId(tree);
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root);
            ArrayList<String[]> found = new ArrayList<>();
            try (Cursor c = getContentResolver().query(kids, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                while (c != null && c.moveToNext()) {
                    String nm = c.getString(1);
                    if (nm != null && nm.startsWith(KEY_BK) && nm.endsWith(".json")) found.add(new String[]{c.getString(0), nm});
                }
            }
            java.util.Collections.sort(found, (x, y) -> Boolean.compare(!x[1].equals(KEY_BK + ".json"), !y[1].equals(KEY_BK + ".json")));   // the main key first
            for (String[] f : found) {
                try (InputStream in = getContentResolver().openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, f[0]))) {
                    Key k = Key.fromJson(new String(readAll(in), "UTF-8"));
                    if (keyFor(k.cert) != null) continue;
                    if (key(false) == null) { try (OutputStream o = new FileOutputStream(keyFile())) { o.write(k.toJson().getBytes("UTF-8")); } }
                    else keep(k);
                    n++;
                } catch (Exception ignored) { }
            }
        } catch (Throwable ignored) { }
        return n;
    }

    Key keyFor(byte[] cert) {
        if (cert == null) return null;
        for (Key k : library()) if (Arrays.equals(k.cert, cert)) return k;
        return null;
    }

    void keep(Key k) throws Exception {
        File f = new File(keysDir(), Key.fingerprint(k.cert).substring(0, 16) + ".json");
        try (OutputStream o = new FileOutputStream(f)) { o.write(k.toJson().getBytes("UTF-8")); }
    }

    static String fp(byte[] cert) { String f = Key.fingerprint(cert); return f.length() < 12 ? f : f.substring(0, 4) + " " + f.substring(4, 8) + " " + f.substring(8, 12); }

    void refresh() {
        try {
            Key k = key(false);
            int n = library().size();
            keyTv.setText(k == null ? "لسه مفيش مفتاح — هيتعمل لوحده أول تحويل (أو استورد مفتاح الكمبيوتر / مفتاح قديم)."
                    : "المفتاح الأساسي جاهز — بصمته " + fp(k.cert) + (n > 1 ? "\nمعاه " + (n - 1) + " مفتاح تاني محفوظ (بيتستخدم تلقائي لو التطبيق القديم متوقّع بيه)." : "") + "\nلازم تبقى نفس البصمة في المحوّل التاني.");
            keyPill.setText(k == null ? "🔑  مفتاح جديد هيتعمل أول تحويل" : "🔑  المفتاح جاهز · " + fp(k.cert));
        } catch (Exception e) { keyTv.setText("ملف المفتاح بايظ: " + e.getMessage()); keyPill.setText("🔑  المفتاح فيه مشكلة"); }
        String d = sp.getString("dir", null);
        dirTv.setText(d == null ? "لسه مااخترتش فولدر" : Uri.parse(d).getLastPathSegment());
        list.removeAllViews();
        if (items.isEmpty()) list.addView(text("مفيش قصايد لسه.", 13, MU), mw(6));
        for (int i = 0; i < items.size(); i++) { View v = itemView(i); list.addView(v, mw(8)); appear(v, Math.min(i, 6) * 40); }
        oldList.removeAllViews();
        for (int i = 0; i < olds.size(); i++) oldList.addView(oldView(olds.get(i)), mw(8));
    }

    // ================================================================== rows

    View itemView(int idx) {
        Item it = items.get(idx);
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dpi(10), dpi(10), dpi(10), dpi(10));
        r.setBackground(round(SURF2, 16, LN));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(round(LN, 14, 0));
        iv.setOutlineProvider(new ViewOutlineProvider() { @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14)); } });
        iv.setClipToOutline(true);
        Bitmap th = it.image != null ? load(it.image, 128) : null;
        if (th != null) iv.setImageBitmap(th); else { iv.setScaleType(ImageView.ScaleType.FIT_CENTER); iv.setImageResource(R.mipmap.ic_launcher); }
        iv.setOnClickListener(v -> { imgFor = idx; pick(IMG, false); });
        press(iv);
        r.addView(iv, new LinearLayout.LayoutParams(dpi(58), dpi(58)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dpi(12), 0, dpi(8), 0);
        EditText nm = new EditText(this);
        nm.setText(it.name); nm.setTextColor(TX); nm.setHint("اسم التطبيق"); nm.setHintTextColor(MU); nm.setSingleLine(true);
        nm.setBackground(null); nm.setPadding(0, 0, 0, 0); nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f); nm.setTypeface(Typeface.DEFAULT_BOLD);
        nm.addTextChangedListener(new TextWatcher() { public void beforeTextChanged(CharSequence s, int a, int b, int c) { } public void onTextChanged(CharSequence s, int a, int b, int c) { } public void afterTextChanged(Editable e) { it.name = e.toString(); } });
        col.addView(nm);
        col.addView(text(it.file + "  ·  اضغط الصورة لتغييرها", 11, MU));
        TextView lk = text(it.link == null ? "🔗  ربط بتطبيق قديم (اختياري)" : "🔗  هيتحدّث فوق: " + (it.link.info.label.isEmpty() ? it.link.info.pkg : it.link.info.label), 12, it.link == null ? AC : OK);
        lk.setPadding(0, dpi(6), 0, dpi(2));
        lk.setOnClickListener(v -> chooseOld(it));
        col.addView(lk);
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView x = text("✕", 17, MU); x.setPadding(dpi(10), dpi(8), dpi(4), dpi(8));
        x.setOnClickListener(v -> { if (!busy) { items.remove(it); refresh(); } });
        r.addView(x);
        return r;
    }

    /** One old app: name, package, version and whether its key is here. */
    View oldView(Old o) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dpi(12), dpi(10), dpi(12), dpi(10));
        r.setBackground(round(SURF2, 16, LN));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(o.info.label.isEmpty() ? o.file : o.info.label, 15, TX); t.setTypeface(Typeface.DEFAULT_BOLD); t.setSingleLine(true);
        col.addView(t);
        TextView p = text(o.info.pkg + "  ·  إصدار " + o.info.versionCode, 11, MU); p.setSingleLine(true); p.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        col.addView(p);
        top.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView x = text("✕", 16, MU); x.setPadding(dpi(10), dpi(6), dpi(2), dpi(6));
        x.setOnClickListener(v -> { if (busy) return; olds.remove(o); for (Item it : items) if (it.link == o) it.link = null; refresh(); });
        top.addView(x);
        r.addView(top);
        Key have = keyFor(o.info.cert);
        if (o.info.cert == null) {
            r.addView(chip("⚠️ التطبيق ده مش موقّع — مش هينفع يتحدّث فوقه", WARN), mw(8));
        } else if (have != null) {
            r.addView(chip("✓ المفتاح موجود (" + fp(o.info.cert) + ") — هيتثبّت كتحديث", OK), mw(8));
        } else {
            r.addView(chip("✗ موقّع بمفتاح تاني (" + fp(o.info.cert) + ") — المفتاح مش عندي", ERR), mw(8));
            r.addView(text("ملف المفتاح لازم ييجي من اللي عمل التطبيق (التطبيق نفسه فيه الشهادة العامة بس، مش المفتاح الخاص). لو كنت اخترت فولدر الحفظ قبل كده، المفتاح بيرجع لوحده أول ما تختار نفس الفولدر.", 11.5f, MU), mw(6));
            r.addView(btn("🔑  استورد مفتاحه (.json / .jks / .p12)", false, v -> { keyForOld = o; pick(KEY_OLD, false); }), mw(8));
        }
        return r;
    }

    Old keyForOld;

    void chooseOld(Item it) {
        if (olds.isEmpty()) { toast("ضيف التطبيق القديم الأول من كارت «تحديث فوق تطبيق قديم»"); return; }
        String[] names = new String[olds.size() + 1];
        for (int i = 0; i < olds.size(); i++) { ApkInfo a = olds.get(i).info; names[i] = (a.label.isEmpty() ? olds.get(i).file : a.label) + "  (" + a.pkg + ")"; }
        names[olds.size()] = "من غير ربط (تلقائي)";
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("هيتحدّث فوق أنهي تطبيق؟")
                .setItems(names, (d, w) -> { it.link = w < olds.size() ? olds.get(w) : null; refresh(); }).show();
    }

    // ================================================================== files

    String nameOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) { if (c != null && c.moveToFirst()) return c.getString(0); } catch (Exception ignored) { }
        String s = u.getLastPathSegment(); return s == null ? "file" : s.substring(s.lastIndexOf('/') + 1);
    }
    static String base(String n) { int i = n.lastIndexOf('.'); return i > 0 ? n.substring(0, i) : n; }
    static boolean isImg(String n) { String l = n.toLowerCase(); return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".webp") || l.endsWith(".bmp") || l.endsWith(".gif"); }

    ArrayList<Uri> uris(Intent data) {
        ArrayList<Uri> us = new ArrayList<>();
        if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) us.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) us.add(data.getData());
        return us;
    }

    final ArrayList<Uri> orphans = new ArrayList<>();      // pictures picked before their poem
    final ArrayList<String> orphanN = new ArrayList<>();

    /** Poems (.html) and pictures in any order, in one pick or several: a picture goes to the poem with the same name, or waits for it. */
    void addFiles(ArrayList<Uri> us) {
        ArrayList<Uri> imgs = new ArrayList<>(orphans);
        ArrayList<String> imgN = new ArrayList<>(orphanN);
        orphans.clear(); orphanN.clear();
        ArrayList<Item> touched = new ArrayList<>();
        ArrayList<String> skipped = new ArrayList<>();
        for (Uri u : us) {
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
            String n = nameOf(u);
            if (isImg(n)) { imgs.add(u); imgN.add(base(n)); continue; }
            String ln = n.toLowerCase();
            if (!ln.endsWith(".html") && !ln.endsWith(".htm")) { skipped.add(n); continue; }
            Item same = null;
            for (Item x : items) if (x.file.equalsIgnoreCase(n)) same = x;
            if (same != null) { same.html = u; touched.add(same); continue; }      // the same poem again: no second copy
            Item it = new Item(); it.html = u; it.file = n; it.name = base(n); items.add(it); touched.add(it);
        }
        boolean[] used = new boolean[imgs.size()];
        for (int i = 0; i < imgs.size(); i++) for (Item it : items) if (base(it.file).equalsIgnoreCase(imgN.get(i))) { it.image = imgs.get(i); used[i] = true; }
        ArrayList<Integer> left = new ArrayList<>();
        for (int i = 0; i < used.length; i++) if (!used[i]) left.add(i);
        if (!left.isEmpty()) {
            ArrayList<Item> cand = new ArrayList<>();
            for (Item it : touched) if (it.image == null) cand.add(it);
            if (cand.isEmpty()) for (Item it : items) if (it.image == null) cand.add(it);
            if (cand.size() == left.size()) {
                for (int k = 0; k < cand.size(); k++) cand.get(k).image = imgs.get(left.get(k));
            } else {
                for (int k : left) { orphans.add(imgs.get(k)); orphanN.add(imgN.get(k)); }
                toast(items.isEmpty() ? "الصورة اتحفظت — اختار ملف القصيدة (HTML) وهتتربط بيها"
                        : "مقدرتش أعرف الصورة لأنهي قصيدة — اضغط على صورة القصيدة اللي عايزها واختار الصورة");
            }
        }
        if (!skipped.isEmpty()) toast("اتساب (مش HTML): " + String.join("، ", skipped) + " — المحوّل محتاج ملف القصيدة .html اللي فيه الصوت والنص، مش ملف الصوت");
    }

    @Override protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        int n = items.size();
        String[] h = new String[n], im = new String[n], f = new String[n], nm = new String[n];
        for (int i = 0; i < n; i++) { Item it = items.get(i); h[i] = String.valueOf(it.html); im[i] = it.image == null ? "" : it.image.toString(); f[i] = it.file; nm[i] = it.name == null ? "" : it.name; }
        o.putStringArray("h", h); o.putStringArray("im", im); o.putStringArray("f", f); o.putStringArray("nm", nm);
        String[] oi = new String[orphans.size()];
        for (int i = 0; i < oi.length; i++) oi[i] = orphans.get(i).toString();
        o.putStringArray("oi", oi); o.putStringArray("on", orphanN.toArray(new String[0]));
    }

    void restoreState(Bundle b) {
        String[] h = b.getStringArray("h"), im = b.getStringArray("im"), f = b.getStringArray("f"), nm = b.getStringArray("nm");
        if (h != null && im != null && f != null && nm != null) for (int i = 0; i < h.length; i++) {
            Item it = new Item(); it.html = Uri.parse(h[i]); it.image = im[i].isEmpty() ? null : Uri.parse(im[i]); it.file = f[i]; it.name = nm[i]; items.add(it);
        }
        String[] oi = b.getStringArray("oi"), on = b.getStringArray("on");
        if (oi != null && on != null && oi.length == on.length) for (int i = 0; i < oi.length; i++) { orphans.add(Uri.parse(oi[i])); orphanN.add(on[i]); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        try {
            if (req == ADD) {
                addFiles(uris(data));
            } else if (req == IMG && imgFor >= 0 && imgFor < items.size()) {
                items.get(imgFor).image = data.getData();
            } else if (req == DIR) {
                Uri t = data.getData();
                getContentResolver().takePersistableUriPermission(t, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                sp.edit().putString("dir", t.toString()).apply();
                int got = restoreKeys(t);
                backupKeys();
                if (got > 0) toast("لقيت " + got + " مفتاح محفوظ في الفولدر ورجّعته — التطبيقات القديمة اللي متوقّعة بيه هتتحدّث عادي");
            } else if (req == KEY_OUT) {
                Key k = key(true);
                try (OutputStream o = getContentResolver().openOutputStream(data.getData(), "wt")) { o.write(k.toJson().getBytes("UTF-8")); }
                toast("اتصدّر المفتاح — احتفظ بيه في مكان آمن، وانقله للمحوّل التاني واعمله «استيراد»");
            } else if (req == KEY_IN) {
                readKey(data.getData(), k -> {
                    try {
                        Key old = key(false);
                        if (old != null && !Arrays.equals(old.cert, k.cert)) keep(old);      // never lose the key being replaced
                        try (OutputStream o = new FileOutputStream(keyFile())) { o.write(k.toJson().getBytes("UTF-8")); }
                        backupKeys();
                        toast("اتستورد المفتاح — بصمته " + fp(k.cert) + (old != null && !Arrays.equals(old.cert, k.cert) ? " (المفتاح القديم اتحفظ جنبه)" : ""));
                    } catch (Exception e) { toast("ماتمّش: " + e.getMessage()); }
                    refresh();
                });
            } else if (req == KEY_OLD) {
                final Old target = keyForOld;
                readKey(data.getData(), k -> {
                    try {
                        keep(k);
                        backupKeys();
                        if (target != null && target.info.cert != null && !Arrays.equals(k.cert, target.info.cert))
                            toast("المفتاح اتحفظ، بس مش هو اللي وقّع التطبيق ده (بصمته " + fp(k.cert) + " والتطبيق " + fp(target.info.cert) + ")");
                        else toast("تمام — ده مفتاح التطبيق القديم، والتطبيق الجديد هيتوقّع بيه ويتثبّت كتحديث");
                    } catch (Exception e) { toast("ماتمّش: " + e.getMessage()); }
                    refresh();
                });
            } else if (req == OLD) {
                readOlds(uris(data));
            }
        } catch (Exception e) { toast("ماتمّش: " + e.getMessage()); }
        refresh();
    }

    // ---- reading a key file: our .json, or a keystore (asks for its password)

    void readKey(Uri u, Consumer<Key> done) {
        byte[] d;
        try (InputStream in = getContentResolver().openInputStream(u)) { d = readAll(in); } catch (Exception e) { toast("ماقدرتش أقرا الملف: " + e.getMessage()); return; }
        int i = 0;
        while (i < d.length && (d[i] == ' ' || d[i] == '\n' || d[i] == '\r' || d[i] == '\t' || (d[i] & 0xff) == 0xef || (d[i] & 0xff) == 0xbb || (d[i] & 0xff) == 0xbf)) i++;
        if (i < d.length && d[i] == '{') {
            try { done.accept(Key.fromJson(new String(d, "UTF-8"))); } catch (Exception e) { toast("المفتاح ماينفعش: " + e.getMessage()); }
            return;
        }
        askPassword(d, done, null);
    }

    void askPassword(byte[] data, Consumer<Key> done, String err) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dpi(20), dpi(8), dpi(20), 0);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        if (err != null) { TextView e = text(err, 13, ERR); box.addView(e); }
        final EditText pw = new EditText(this), al = new EditText(this);
        pw.setHint("باسورد الـ keystore"); pw.setText("htmlapk"); pw.setSingleLine(true);
        pw.setTextColor(TX); pw.setHintTextColor(MU);
        al.setHint("اسم المفتاح (alias) — سيبه فاضي لو مش عارفه"); al.setText("htmlapk"); al.setSingleLine(true);
        al.setTextColor(TX); al.setHintTextColor(MU);
        box.addView(pw); box.addView(al);
        box.addView(text("القيم الافتراضية «htmlapk» هي اللي كان بيستخدمها make-apk.bat.", 11.5f, MU), mw(6));
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle("ملف keystore").setView(box)
                .setPositiveButton("فتح", (dd, w) -> {
                    try { done.accept(KeyImport.load(data, pw.getText().toString(), al.getText().toString().trim())); }
                    catch (Exception e) { askPassword(data, done, e.getMessage()); }
                })
                .setNegativeButton("إلغاء", null).show();
    }

    // ---- old apps

    ApkInfo readApk(Uri u) throws Exception {
        try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r")) {
            try (RandomAccessFile f = new RandomAccessFile("/proc/self/fd/" + pfd.getFd(), "r")) { return ApkInfo.read(f); }
        } catch (Exception first) {
            File c = new File(getCacheDir(), "old.apk");
            try (InputStream in = getContentResolver().openInputStream(u); OutputStream o = new FileOutputStream(c)) { byte[] x = new byte[1 << 20]; int n; while ((n = in.read(x)) > 0) o.write(x, 0, n); }
            try (RandomAccessFile f = new RandomAccessFile(c, "r")) { return ApkInfo.read(f); } finally { //noinspection ResultOfMethodCallIgnored
                c.delete(); }
        }
    }

    void readOlds(ArrayList<Uri> us) {
        status.setVisibility(View.VISIBLE);
        say("بيقرا التطبيقات القديمة…", -1);
        new Thread(() -> {
            StringBuilder errs = new StringBuilder();
            for (Uri u : us) {
                String n = nameOf(u);
                try {
                    Old o = new Old(); o.file = n; o.info = readApk(u);
                    boolean dup = false;
                    for (Old x : olds) if (x.info.pkg.equals(o.info.pkg)) { x.info = o.info; dup = true; }
                    if (!dup) ui.post(() -> olds.add(o));
                } catch (Throwable e) { errs.append("\n⚠️ ").append(n).append(": ").append(e.getMessage()); }
            }
            ui.post(() -> { status.setText(errs.length() == 0 ? "" : errs.toString().trim()); status.setVisibility(errs.length() == 0 ? View.GONE : View.VISIBLE); refresh(); });
        }, "old-apk").start();
    }

    static byte[] readAll(InputStream in) throws Exception { ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] x = new byte[65536]; int n; while ((n = in.read(x)) > 0) b.write(x, 0, n); return b.toByteArray(); }

    void toast(String s) { ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    Bitmap load(Uri u, int want) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
            int s = 1; while (Math.min(o.outWidth, o.outHeight) / (s * 2) >= want) s *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options(); o2.inSampleSize = s;
            try (InputStream in = getContentResolver().openInputStream(u)) { return BitmapFactory.decodeStream(in, null, o2); }
        } catch (Exception e) { return null; }
    }

    static Bitmap square(Bitmap b, int px) {
        int s = Math.min(b.getWidth(), b.getHeight());
        Bitmap out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawBitmap(b, new Rect((b.getWidth() - s) / 2, (b.getHeight() - s) / 2, (b.getWidth() + s) / 2, (b.getHeight() + s) / 2), new Rect(0, 0, px, px), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    byte[] png(Uri u, int px) {
        Bitmap b = load(u, px);
        if (b == null) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        square(b, px).compress(Bitmap.CompressFormat.PNG, 100, o);
        return o.toByteArray();
    }

    /**
     * The app icon from the picture:
     *  • adaptive (Android 8+): background = the colour of the picture's frame, the whole picture in the middle (nothing cut,
     *    nothing moved) ⇒ the launcher shapes it like any other app, no white box around it
     *  • older Android: the picture itself, exactly as it is (same as make-apk.bat)
     */
    java.util.List<byte[][]> icons(Uri u) throws Exception {
        byte[] raw;
        try (InputStream im = getContentResolver().openInputStream(u)) { raw = readAll(im); }
        java.util.List<byte[][]> r = new ArrayList<>();
        r.add(new byte[][]{readAll(getAssets().open("icon-placeholder.png")), raw});
        Bitmap src = load(u, Convert.AD_INNER * 2);
        if (src == null) return r;
        Bitmap sm = Bitmap.createScaledBitmap(src, Math.max(1, Math.min(256, src.getWidth())), Math.max(1, Math.min(256, src.getWidth()) * src.getHeight() / Math.max(1, src.getWidth())), true);
        int[] px = new int[sm.getWidth() * sm.getHeight()];
        sm.getPixels(px, 0, sm.getWidth(), 0, 0, sm.getWidth(), sm.getHeight());
        int edge = Convert.edgeColor(px, sm.getWidth(), sm.getHeight());
        int S = Convert.AD_SIZE, I = Convert.AD_INNER;
        Bitmap fg = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        float sc = Math.min(I / (float) src.getWidth(), I / (float) src.getHeight());
        int w = Math.round(src.getWidth() * sc), h = Math.round(src.getHeight() * sc);
        new Canvas(fg).drawBitmap(src, null, new Rect((S - w) / 2, (S - h) / 2, (S - w) / 2 + w, (S - h) / 2 + h), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG));
        Bitmap bg = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        bg.eraseColor(edge);
        ByteArrayOutputStream a = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
        fg.compress(Bitmap.CompressFormat.PNG, 100, a);
        bg.compress(Bitmap.CompressFormat.PNG, 100, b);
        r.add(new byte[][]{readAll(getAssets().open("icon-fg-placeholder.png")), a.toByteArray()});
        r.add(new byte[][]{readAll(getAssets().open("icon-bg-placeholder.png")), b.toByteArray()});
        return r;
    }

    File asset(String name) throws Exception {
        File f = new File(getCacheDir(), name);
        long len;
        try (android.content.res.AssetFileDescriptor a = getAssets().openFd(name)) { len = a.getLength(); } catch (Exception e) { len = -1; }
        if (f.exists() && f.length() == len) return f;
        try (InputStream in = getAssets().open(name); OutputStream o = new FileOutputStream(f)) { byte[] x = new byte[1 << 20]; int n; while ((n = in.read(x)) > 0) o.write(x, 0, n); }
        return f;
    }

    Uri child(Uri tree, String name, String mime) throws Exception {
        String root = DocumentsContract.getTreeDocumentId(tree);
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root);
        try (Cursor c = getContentResolver().query(kids, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            while (c != null && c.moveToNext()) if (name.equals(c.getString(1))) DocumentsContract.deleteDocument(getContentResolver(), DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)));
        }
        Uri u = DocumentsContract.createDocument(getContentResolver(), DocumentsContract.buildDocumentUriUsingTree(tree, root), mime, name);
        if (u == null) throw new IllegalStateException("مش قادر أعمل الملف في الفولدر");
        return u;
    }

    /** pct 0..1000 (-1 = leave the bar). */
    void say(String s, int pct) {
        ui.post(() -> {
            status.setVisibility(View.VISIBLE);
            status.setText(s);
            if (pct >= 0) { bar.setVisibility(View.VISIBLE); bar.setProgress(pct); }
        });
    }

    static String safe(String n) { String s = n.replaceAll("[\\\\/:*?\"<>|]+", "_").trim(); return s.isEmpty() ? "poem" : s; }

    /** The installed app this poem should update: the one linked by hand, else the same package id, else the same name. */
    Old findOld(Item it, String appId, String name) {
        if (it.link != null) return it.link;
        for (Old o : olds) if (o.info.pkg.equals(appId)) return o;
        for (Old o : olds) if (!o.info.label.isEmpty() && o.info.label.trim().equalsIgnoreCase(name.trim())) return o;
        return null;
    }

    // ================================================================== convert

    void convert() {
        if (busy) return;
        if (items.isEmpty()) { toast("ضيف قصيدة الأول"); return; }
        String d = sp.getString("dir", null);
        if (d == null) { toast("اختار فولدر الحفظ الأول"); return; }
        final boolean apk = wantApk, exe = wantExe;
        if (!apk && !exe) { toast("اختار APK أو EXE"); return; }
        sp.edit().putBoolean("apk", apk).putBoolean("exe", exe).apply();
        busy = true; goBtn.setAlpha(.5f);
        results.clear(); resBox.removeAllViews();
        final Uri tree = Uri.parse(d);
        final ArrayList<Item> todo = new ArrayList<>(items);
        new Thread(() -> {
            int ok = 0; StringBuilder errs = new StringBuilder();
            try {
                Key def = key(true);
                backupKeys();
                ui.post(this::refresh);
                java.util.HashMap<String, String> seenIds = new java.util.HashMap<>();
                File tpl = asset("template.apk");
                final int n = todo.size();
                for (int i = 0; i < n; i++) {
                    Item it = todo.get(i);
                    final int b0 = i * 1000 / n, step = 1000 / n;
                    String label = (i + 1) + "/" + n + " — " + (it.name == null || it.name.trim().isEmpty() ? it.file : it.name);
                    File au = new File(getCacheDir(), "audio.bin"), tmp = new File(getCacheDir(), "unsigned.zip");
                    try {
                        say("بيقرا " + label + "…", b0);
                        HtmlPoem h;
                        try (InputStream in = getContentResolver().openInputStream(it.html)) { h = HtmlPoem.read(in, au); }
                        String name = it.name == null || it.name.trim().isEmpty() ? base(it.file) : it.name.trim();
                        if (apk) {
                            say("بيعمل التطبيق: " + label + "…", b0 + step / 3);
                            java.util.List<byte[][]> icons = it.image != null ? icons(it.image) : null;
                            String newId = Convert.appId(h, it.file);
                            Old old = findOld(it, newId, name);
                            String appId = old != null ? old.info.pkg : newId;
                            if (it.image == null) errs.append("\n(").append(name).append(": مفيش صورة — هياخد الأيقونة الافتراضية)");
                            String prev = seenIds.put(appId, name);
                            if (prev != null) errs.append("\n⚠️ «").append(name).append("» ليها نفس هوية «").append(prev).append("» (نفس العنوان) — هيتثبّتوا فوق بعض، غيّر اسم واحدة منهم أو شيل المكرر");
                            Key use = def;
                            String note;
                            if (old == null) note = "تطبيق جديد";
                            else {
                                Key m = keyFor(old.info.cert);
                                if (m != null) { use = m; note = "تحديث فوق إصدار " + old.info.versionCode; }
                                else if (old.info.cert == null) note = "⚠️ القديم مش موقّع — هتمسحه الأول";
                                else { note = "⚠️ مفتاح القديم مش عندي — هتمسحه الأول"; errs.append("\n⚠️ ").append(name).append(": التطبيق القديم موقّع بمفتاح تاني، استورد مفتاحه من كارت التحديث عشان يتثبّت كتحديث"); }
                            }
                            Uri out = child(tree, safe(name) + ".apk", "application/vnd.android.package-archive");
                            try (OutputStream o = new java.io.BufferedOutputStream(getContentResolver().openOutputStream(out, "w"), 1 << 20)) {
                                if (!Convert.apk(tpl, icons, h, name, appId, use, tmp, o, old != null ? old.info.versionCode + 1 : 0)) errs.append("\n(").append(name).append(": الأيقونة فضلت الافتراضية)");
                            }
                            results.add(new String[]{name + ".apk", out.toString(), note});
                        }
                        if (exe) {
                            say("بيعمل برنامج الكمبيوتر: " + label + "…", b0 + step * 2 / 3);
                            byte[] icon = it.image != null ? png(it.image, 256) : null;
                            Uri out = child(tree, safe(name) + ".exe", "application/octet-stream");
                            try (InputStream rx = getAssets().open("reader.exe"); OutputStream o = new java.io.BufferedOutputStream(getContentResolver().openOutputStream(out, "w"), 1 << 20)) {
                                Convert.exe(rx, h, name, icon, o);
                            }
                            results.add(new String[]{name + ".exe", null, "برنامج ويندوز"});
                        }
                        ok++;
                    } catch (Throwable e) {
                        errs.append("\n⚠️ ").append(it.file).append(": ").append(e.getMessage());
                    } finally { //noinspection ResultOfMethodCallIgnored
                        au.delete(); //noinspection ResultOfMethodCallIgnored
                        tmp.delete(); }
                }
            } catch (Throwable e) { errs.append("\n⚠️ ").append(e.getMessage()); }
            final int okF = ok; final String er = errs.toString();
            ui.post(() -> {
                busy = false; goBtn.setAlpha(1f);
                bar.setProgress(1000);
                status.setVisibility(View.VISIBLE);
                status.setText("خلص: " + okF + " من " + todo.size() + er);
                for (String[] r : results) {
                    LinearLayout row = new LinearLayout(this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dpi(12), dpi(10), dpi(10), dpi(10));
                    row.setBackground(round(SURF, 16, LN));
                    LinearLayout col = new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
                    TextView t = text("✓ " + r[0], 14.5f, OK); t.setTypeface(Typeface.DEFAULT_BOLD);
                    col.addView(t);
                    col.addView(text(r[2], 11.5f, r[2].startsWith("⚠️") ? WARN : MU));
                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                    if (r[1] != null) row.addView(btn("ثبّت", true, v -> install(Uri.parse(r[1]))));
                    resBox.addView(row, mw(8));
                    appear(row, 0);
                }
                ui.postDelayed(() -> bar.setVisibility(View.GONE), 900);
            });
        }, "convert").start();
    }

    void install(Uri u) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) { toast("افتح الملف من مدير الملفات وثبّته: " + e.getMessage()); }
    }
}
