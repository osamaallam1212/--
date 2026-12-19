package app.htmlapp;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Native poem reader: the same screen as the web reader + poem tools, drawn with native views. */
public class MainActivity extends Activity {
    static final String EMBEDDED = "asset:///audio.bin";
    static final float[] SPEEDS = {1f, 1.25f, 1.5f, .75f};

    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService exec = Executors.newSingleThreadExecutor();
    SharedPreferences sp;
    PoemData p;
    String[][] nkw;
    int[] ordOf;
    float density;

    // ---- settings (persisted)
    Themes.T th;
    String themeId = "auto", lastDark = "amber", lastLight = "light";
    boolean trFollow = true, trBand = true, trBox = true;
    int trDelay = 3;
    int trOff;                       // تقديم (+) أو تأخير (−) التتبع بالمللي ثانية
    boolean pipOn = true, fillCut = true;
    boolean pipGrow = false;         // let the floating window's font grow when the window is big
    int pipLines = 2;                // lines shown when the verse has a side (the pair = 2)
    int pipFill = 85;                // % of the window the text may take (the font follows the window)
    boolean pipAll = false;          // true: no limit on the lines
    float pipMax = 2f;               // ... up to this many times the user's font size
    Pip pip;
    LayoutEdit lay;
    long internalLaunch;
    float fs = 1.35f;
    boolean glow = true, poemMode, nosel, camOn;
    int camDp = 30;
    boolean fzOn = true;
    int fzP = 70;
    float spReturn = 1f, spTrack = 1f, spScroll = 1f;
    Wave Z;
    ArrayList<Features.Bm> bms = new ArrayList<>();
    boolean keepOn;
    int keepA, keepB;
    boolean memoOn;
    int memoMode, memoA, memoB;
    final HashSet<Integer> revealed = new HashSet<>();
    boolean rpOn;
    int rpMode = 1, rpN = 3, rpGap = 1, rpA, rpB;
    int rpStart = -1, rpEnd = -1, rpDone;
    boolean rpWaiting;
    long slEndAt;
    boolean slVerse;
    int slEndLine = -1;
    ValueAnimator fadeAn;

    // ---- views
    FrameLayout root;
    FastRV rv;
    LinearLayoutManager lm;
    ReaderAdapter ad;
    Deco deco;
    LinearLayout topBox, bar, tools;
    EditText q;
    TextView qc, qh;
    ImageView si, qp, qn, bGo, bBk, bFz, bRp, bTm, bSt, nMoon, nSun;
    FrameLayout bNt;
    Kit.MaxFrame resCard;
    RecyclerView resList;
    ResAdapter resAd;
    Panel fzPanel, rpPanel, tmPanel;
    final ArrayList<Panel> panels = new ArrayList<>();
    Kit.Flow player;
    TextView afl, tm, b10, f10, spB, po;
    ImageView pp;
    SeekBar sk;
    TextView toastV;
    final ArrayList<Sheet> sheets = new ArrayList<>();
    GestureDetector gd;

    boolean full;
    float fullF, camCur;
    ValueAnimator fullAn, camAn, blurAn;
    float blurR;

    // ---- search
    int[] hits = new int[0];
    int[][] hitWords;
    boolean[] hitSet;
    int hi = -1;
    boolean listOn = true, pendingSearch;
    int searchGen;
    final Runnable searchRun = this::doSearch;
    boolean searchQueued;

    // ---- playback
    ListenableFuture<MediaController> cf;
    MediaController ctl;
    boolean sourceSet, hasAudio;
    String audioUri, audioName;
    org.json.JSONObject D;      // the reader data (AudioStory format) — null in old builds without d.json
    long pendingSeekMs;
    int speedIdx;
    byte[] artBytes;
    int curLine = -1, curWord = -1, lastPct = -1;
    long lastUser, lastSave;
    double savedT = -1;
    int savedLine = -1;

    static final class FastRV extends RecyclerView {
        MainActivity a;

        FastRV(MainActivity a) { super(a); this.a = a; }

        @Override
        public boolean fling(int vx, int vy) { return super.fling(vx, Math.round(vy * a.spScroll)); }
    }

    int dp(float v) { return Math.round(v * density); }

    float fontPx() { return fs * 16f * density; }

    int camPx() { return Math.round(camCur); }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        density = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences("h2a_native", MODE_PRIVATE);
        loadPrefs();
        lay = new LayoutEdit(this);
        try {
            // the edited poem (if the user changed the text) ⇒ else the original data (d.json) ⇒ else poem.txt (older builds)
            D = Edits.loadD(this);
            PoemData pd = null;
            if (D != null) { try { pd = PoemData.fromD(D); } catch (Exception e) { pd = null; D = Edits.loadOriginalD(this); if (D != null) pd = PoemData.fromD(D); } }
            if (pd == null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(getAssets().open("poem.txt"), "UTF-8"), 1 << 16);
                pd = PoemData.parse(r);
                r.close();
            }
            p = pd;
        } catch (Exception e) {
            TextView t = new TextView(this);
            t.setText("poem.txt: " + e);
            setContentView(t);
            return;
        }
        ordOf = new int[p.n];
        for (int k = 0; k < p.verses.length; k++) ordOf[p.verses[k]] = k + 1;
        Z = Wave.load(sp.getString("zz", null));
        Z.build(p, null);
        publishLines();
        detectAudio();
        th = resolveTheme();
        camCur = camOn ? dp(camDp) : 0;
        gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent e) { if (!full) tap(e); return false; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) { if (full) tap(e); return false; }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (full && !onTextAt(e.getX(), e.getY())) { setFull(false); return true; }
                return false;
            }
        });
        buildUi();
        applyCutout();
        applyTheme();
        restorePosition();
        exec.execute(() -> {
            String[][] n = new String[p.n][];
            for (int i = 0; i < p.n; i++) {
                String[] w = p.words[i];
                if (w == null) continue;
                String[] x = new String[w.length];
                for (int k = 0; k < w.length; k++) x[k] = Text.nk(w[k]);
                n[i] = x;
            }
            ui.post(() -> {
                nkw = n;
                if (Z.on && !Z.ex.isEmpty()) applyZ(false);
                if (pendingSearch) { pendingSearch = false; doSearch(); }
            });
        });
        askPermissions();
        connectController();
        ui.post(ticker);
    }

    private void loadPrefs() {
        themeId = sp.getString("theme", "auto");
        lastDark = sp.getString("lastDark", "amber");
        lastLight = sp.getString("lastLight", "light");
        trFollow = sp.getBoolean("trFollow", true);
        trDelay = sp.getInt("trDelay", 3);
        trOff = sp.getInt("trOff", 0);
        pipOn = sp.getBoolean("pipOn", true);
        pipGrow = sp.getBoolean("pipGrow", false);
        pipLines = Math.max(2, sp.getInt("pipLines", 2));
        pipAll = sp.getBoolean("pipAll", false);
        pipFill = Math.max(30, Math.min(100, sp.getInt("pipFill", 85)));
        pipMax = sp.getFloat("pipMax", 2f);
        fillCut = sp.getBoolean("fillCut", true);
        trBand = sp.getBoolean("trBand", true);
        trBox = sp.getBoolean("trBox", true);
        fs = sp.getFloat("fs", 1.35f);
        glow = sp.getBoolean("glow", true);
        poemMode = sp.getBoolean("poem", false);
        nosel = sp.getBoolean("nosel", false);
        camOn = sp.getBoolean("camOn", false);
        camDp = sp.getInt("camPx", 30);
        fzOn = sp.getBoolean("fzOn", true);
        fzP = sp.getInt("fzP", 70);
        spReturn = sp.getFloat("spReturn", 1f);
        spTrack = sp.getFloat("spTrack", 1f);
        spScroll = sp.getFloat("spScroll", 1f);
        speedIdx = Math.max(0, Math.min(SPEEDS.length - 1, sp.getInt("speedIdx", 0)));
        keepOn = sp.getBoolean("keepOn", false);
        keepA = sp.getInt("keepA", 0);
        keepB = sp.getInt("keepB", 0);
        memoOn = sp.getBoolean("memoOn", false);
        memoMode = sp.getInt("memoMode", 0);
        memoA = sp.getInt("memoA", 0);
        memoB = sp.getInt("memoB", 0);
        rpMode = sp.getInt("rpMode", 1);
        rpN = sp.getInt("rpN", 3);
        rpGap = sp.getInt("rpGap", 1);
        rpA = sp.getInt("rpA", 0);
        rpB = sp.getInt("rpB", 0);
        bms = Features.loadBms(sp.getString("bm", null));
        savedT = Double.longBitsToDouble(sp.getLong("pos", Double.doubleToLongBits(-1)));
        savedLine = sp.getInt("line", -1);
    }

    void put(String k, Object v) {
        SharedPreferences.Editor e = sp.edit();
        if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
        else if (v instanceof Integer) e.putInt(k, (Integer) v);
        else if (v instanceof Float) e.putFloat(k, (Float) v);
        else if (v instanceof String) e.putString(k, (String) v);
        e.apply();
    }

    private boolean systemDark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration c) {
        super.onConfigurationChanged(c);
        if (p == null || root == null) return;
        if ("auto".equals(themeId)) applyTheme();
        root.post(() -> {
            resCard.maxH = Math.round(root.getHeight() * .34f);
            ad.notifyItemRangeChanged(0, ad.getItemCount(), ReaderAdapter.STYLE);
        });
    }

    @Override
    protected void onStop() {
        super.onStop();
        savePosition();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (pip != null) pip.unregister();
        exec.shutdownNow();
        if (cf != null) MediaController.releaseFuture(cf);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!sheets.isEmpty()) {
            Sheet top = sheets.get(sheets.size() - 1);
            if (top.page != null && top.onBack != null) top.onBack.run(); else top.close();
            return;
        }
        if (lay != null && lay.editing) { lay.exit(); return; }
        for (Panel x : panels) if (x.open) { x.hide(); return; }
        if (full) { setFull(false); return; }
        super.onBackPressed();
    }

    private boolean panelEating;

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (lay != null && lay.editing && sheets.isEmpty() && lay.handle(e)) return true;
        // web: a tap outside an open card closes it and does nothing else
        if (sheets.isEmpty()) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                panelEating = false;
                for (Panel x : panels) {
                    if (x.open && !x.contains(e.getRawX(), e.getRawY())) {
                        for (Panel y : panels) y.hide();
                        panelEating = true;
                        break;
                    }
                }
            }
            if (panelEating) {
                if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) panelEating = false;
                return true;
            }
        }
        holdWatch(e);
        return super.dispatchTouchEvent(e);
    }

    // ---- two-second hold with a still finger (on text or on empty space) opens the settings

    private float holdX, holdY;
    private final Runnable holdRun = new Runnable() {
        @Override public void run() {
            if (!sheets.isEmpty() || (pip != null && pip.in)) return;
            long t = SystemClock.uptimeMillis();
            MotionEvent c = MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, holdX, holdY, 0);
            try { getWindow().getDecorView().dispatchTouchEvent(c); } finally { c.recycle(); }   // drop the touch (selection, taps)
            rv.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            Features.settings(MainActivity.this);
        }
    };

    private boolean onBar(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getAlpha() < .5f) return false;
        int[] o = new int[2];
        v.getLocationOnScreen(o);
        return x >= o[0] && x <= o[0] + v.getWidth() && y >= o[1] && y <= o[1] + v.getHeight();
    }

    private void holdWatch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                ui.removeCallbacks(holdRun);
                if (!sheets.isEmpty() || (lay != null && lay.editing) || (pip != null && pip.in)) return;
                if (onBar(topBox, e.getRawX(), e.getRawY()) || onBar(player, e.getRawX(), e.getRawY())) return;   // bars keep their own long-press (steppers, seek bar)
                holdX = e.getX();
                holdY = e.getY();
                ui.postDelayed(holdRun, 2000);
                break;
            case MotionEvent.ACTION_MOVE: {
                float sl = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
                if (Math.abs(e.getX() - holdX) > sl || Math.abs(e.getY() - holdY) > sl) ui.removeCallbacks(holdRun);
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                ui.removeCallbacks(holdRun);
                break;
            default:
        }
    }

    // ------------------------------------------------------------------ UI

    private ImageView toolBtn(String icon, String desc, Runnable click, Runnable lng) {
        ImageView v = new ImageView(this);
        v.setTag(icon);
        v.setContentDescription(desc);
        v.setPadding(dp(10), dp(9), dp(10), dp(9));
        v.setOnClickListener(x -> click.run());
        if (lng != null) v.setOnLongClickListener(x -> { Kit.haptic(x); lng.run(); return true; });
        Kit.press(v);
        tools.addView(v, new LinearLayout.LayoutParams(dp(42), dp(40)));
        return v;
    }

    private TextView plText(String s, String icon, boolean iconEnd) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTag(icon);
        t.setTag(R.id.icon_end, iconEnd);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        t.setCompoundDrawablePadding(dp(5));
        Kit.press(t);
        player.addView(t, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private void buildUi() {
        root = new FrameLayout(this);
        root.setFitsSystemWindows(true);
        // حواف الشاشة: شريط الحالة والتنقل ولوحة المفاتيح، وفتحة الكاميرا (بحيث الكلام ما يتخبّاش تحتها حتى لو الخلفية ملت الشاشة)
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int l = ins.getSystemWindowInsetLeft(), t = ins.getSystemWindowInsetTop(), r = ins.getSystemWindowInsetRight(), b = ins.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= 28 && ins.getDisplayCutout() != null) {
                android.view.DisplayCutout dc = ins.getDisplayCutout();
                l = Math.max(l, dc.getSafeInsetLeft()); t = Math.max(t, dc.getSafeInsetTop());
                r = Math.max(r, dc.getSafeInsetRight());
            }
            v.setPadding(l, t, r, b);
            return ins.consumeSystemWindowInsets();
        });
        root.setClipChildren(false);
        root.setLayoutDirection(p.rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        setContentView(root);
        root.setFocusableInTouchMode(true);
        root.requestFocus();

        // ---- the poem list
        rv = new FastRV(this);
        lm = new LinearLayoutManager(this) {
            @Override protected void calculateExtraLayoutSpace(RecyclerView.State state, int[] extra) {
                super.calculateExtraLayoutSpace(state, extra);
                // floating window: keep the next lines laid out beyond the edge, so moving to the next pair is a real glide, not a jump
                if (pip != null && pip.in && rv != null) { int h = rv.getHeight(); extra[0] = Math.max(extra[0], h); extra[1] = Math.max(extra[1], h); }
            }
        };
        rv.setLayoutManager(lm);
        itemAnim = new DefaultItemAnimator();
        itemAnim.setSupportsChangeAnimations(false);
        itemAnim.setMoveDuration(320);
        rv.setItemAnimator(itemAnim);
        rv.setItemViewCacheSize(16);
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rv.setVerticalScrollBarEnabled(false);
        rv.setClipToPadding(false);
        rv.setPadding(dp(6), 0, dp(6), dp(150));
        ad = new ReaderAdapter(this);
        rv.setAdapter(ad);
        deco = new Deco(this);
        rv.addItemDecoration(deco);
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView r, int dx, int dy) { updateTop(); }
            @Override public void onScrollStateChanged(@NonNull RecyclerView r, int s) {
                if (s == RecyclerView.SCROLL_STATE_DRAGGING) {
                    lastUser = SystemClock.uptimeMillis();
                    MotionEvent c = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0, 0, 0);
                    gd.onTouchEvent(c);
                    c.recycle();
                }
            }
        });
        rv.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            @Override public boolean onInterceptTouchEvent(@NonNull RecyclerView r, @NonNull MotionEvent e) {
                onRvTouch(e);
                return false;
            }
        });
        rv.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> updateTop());
        root.addView(rv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- sticky top: search bar, tools row, cards, results
        topBox = new LinearLayout(this);
        topBox.setOrientation(LinearLayout.VERTICAL);
        topBox.setClipChildren(false);
        topBox.setClipToPadding(false);
        topBox.setPadding(dp(6), 0, dp(6), dp(12));
        root.addView(topBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(4), dp(10), dp(4));
        bar.setElevation(dp(3));
        topBox.addView(bar, Kit.mw());
        si = new ImageView(this);
        LinearLayout.LayoutParams sil = new LinearLayout.LayoutParams(dp(18), dp(18));
        sil.setMarginStart(dp(4));
        bar.addView(si, sil);
        q = new EditText(this);
        q.setBackground(null);
        q.setSingleLine(true);
        q.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
        q.setPadding(dp(8), dp(8), dp(8), dp(8));
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        bar.addView(q, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        qc = new TextView(this);
        qc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        qc.setSingleLine(true);
        bar.addView(qc);
        qp = new ImageView(this);
        qn = new ImageView(this);
        for (ImageView v : new ImageView[]{qp, qn}) {
            v.setPadding(dp(6), dp(8), dp(6), dp(8));
            Kit.press(v);
            bar.addView(v, new LinearLayout.LayoutParams(dp(34), dp(38)));
        }
        qp.setOnClickListener(v -> go(-1));
        qn.setOnClickListener(v -> go(1));
        qh = new TextView(this);
        qh.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.1f);
        qh.setPadding(dp(10), dp(8), dp(10), dp(8));
        qh.setSingleLine(true);
        qh.setVisibility(View.GONE);
        qh.setOnClickListener(v -> showList(!listOn));
        Kit.press(qh);
        bar.addView(qh);
        q.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b2, int c) { }
            @Override public void afterTextChanged(Editable s) {
                ui.removeCallbacks(searchRun);
                searchGen++;
                if (s.toString().trim().isEmpty()) { searchQueued = false; doSearch(); return; }
                searchQueued = true;
                ui.postDelayed(searchRun, 220);
            }
        });
        q.setOnEditorActionListener((v, id, e) -> {
            boolean enter = id == EditorInfo.IME_ACTION_SEARCH || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER && e.getAction() == KeyEvent.ACTION_DOWN);
            if (!enter) return false;
            if (searchQueued) { ui.removeCallbacks(searchRun); doSearch(); } else go(1);
            return true;
        });

        tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(8), dp(2), dp(8), dp(2));
        tools.setElevation(dp(3));
        LinearLayout.LayoutParams tl = Kit.mw();
        tl.topMargin = dp(6);
        topBox.addView(tools, tl);
        bGo = toolBtn("map-pin", "اذهب لمكان القراءة", this::goToReading, null);
        bBk = toolBtn("bookmark", "احفظ الموضع (اضغط مطوّلاً للقائمة)", () -> Features.saveBm(this), () -> Features.openBms(this));
        bFz = toolBtn("approx", "بحث تقريبي / دقيق (اضغط مطوّلاً للتحكم في النسبة)", () -> {
            fzOn = !fzOn;
            fuzzyChanged();
            toast(fzOn ? "بحث تقريبي " + fzP + "%" : "بحث دقيق (بدون أخطاء إملائية)");
        }, () -> fzPanel.toggle());
        bRp = toolBtn("repeat", "تكرار البيت (اضغط مطوّلاً للإعدادات)", this::toggleRepeat, () -> rpPanel.toggle());
        bTm = toolBtn("timer", "مؤقّت النوم", () -> tmPanel.toggle(), null);
        View spc = new View(this);
        tools.addView(spc, new LinearLayout.LayoutParams(0, 1, 1f));
        bSt = toolBtn("settings", "الإعدادات", () -> Features.settings(this), null);
        bNt = new FrameLayout(this);
        bNt.setContentDescription("الوضع الليلي");
        nMoon = new ImageView(this);
        nSun = new ImageView(this);
        int ip = dp(9);
        nMoon.setPadding(ip, ip, ip, ip);
        nSun.setPadding(ip, ip, ip, ip);
        bNt.addView(nMoon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bNt.addView(nSun, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bNt.setClipToOutline(true);
        bNt.setElevation(dp(2));
        bNt.setOnClickListener(v -> {
            int[] l = new int[2], r0 = new int[2];
            v.getLocationOnScreen(l);
            root.getLocationOnScreen(r0);
            setThemeId(th.dark ? lastLight : lastDark, l[0] - r0[0] + v.getWidth() / 2f, l[1] - r0[1] + v.getHeight() / 2f);
        });
        Kit.press(bNt);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(dp(38), dp(38));
        nl.setMargins(dp(4), dp(3), dp(4), dp(3));
        tools.addView(bNt, nl);

        resCard = new Kit.MaxFrame(this, dp(260));
        resCard.setElevation(dp(5));
        resCard.setClipToOutline(true);
        resCard.setVisibility(View.GONE);
        resList = new RecyclerView(this);
        resList.setLayoutManager(new LinearLayoutManager(this));
        resList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        resList.setClipToPadding(false);
        resList.setPadding(0, dp(6), 0, dp(6));
        resAd = new ResAdapter();
        resList.setAdapter(resAd);
        resList.setItemAnimator(null);
        resCard.addView(resList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams rl = Kit.mw();
        rl.topMargin = dp(6);
        topBox.addView(resCard, rl);
        fzPanel = new Panel(this, bFz, box -> Features.fuzzyPanel(this, box));
        rpPanel = new Panel(this, bRp, box -> Features.repeatPanel(this, box));
        tmPanel = new Panel(this, bTm, box -> Features.timerPanel(this, box));
        topBox.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
            int sh = spaceH();
            if (sh != lastSpace) { lastSpace = sh; ui.post(() -> ad.notifyItemChanged(1)); }
            updateTop();
        });

        // ---- player bar
        player = new Kit.Flow(this, dp(4));
        player.setPadding(dp(12), dp(8), dp(12), dp(8));
        player.setElevation(dp(6));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        pl.setMargins(dp(8), 0, dp(8), dp(8));
        root.addView(player, pl);
        afl = new TextView(this);   // زر الصوت اتنقل للإعدادات (تغيير الصوت)
        tm = new TextView(this);
        tm.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
        tm.setTextDirection(View.TEXT_DIRECTION_LTR);
        player.addView(tm, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        b10 = plText("سطر", p.rtl ? "skip-forward" : "skip-back", false);
        b10.setContentDescription("السطر اللي قبله");
        b10.setOnClickListener(v -> stepLine(-1));
        pp = new ImageView(this);
        pp.setPadding(dp(12), dp(6), dp(12), dp(6));
        pp.setOnClickListener(v -> togglePlay());
        Kit.press(pp);
        player.addView(pp, new ViewGroup.LayoutParams(dp(50), dp(38)));
        f10 = plText("سطر", p.rtl ? "skip-back" : "skip-forward", true);
        f10.setContentDescription("السطر اللي بعده");
        f10.setOnClickListener(v -> stepLine(1));
        spB = plText(speedLabel(), "gauge", true);
        spB.setOnClickListener(v -> cycleSpeed());
        po = plText("قصيدة", "book-open", false);
        po.setOnClickListener(v -> {
            poemMode = !poemMode;
            put("poem", poemMode);
            stylePlayer();
            Kit.bump(po);
            ad.notifyItemRangeChanged(0, ad.getItemCount(), ReaderAdapter.STYLE);
        });
        sk = new SeekBar(this);
        sk.setMax(1000);
        sk.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        sk.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (user && ctl != null && sourceSet) {
                    long d = ctl.getDuration();
                    if (d > 0) ctl.seekTo(d * v / 1000);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        player.addView(sk, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        player.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
            if (pip != null && pip.in) return;     // the floating window sets its own bottom padding
            int want = Math.max(dp(150), v.getHeight() + dp(40));
            if (rv.getPaddingBottom() != want) ui.post(() -> { if (pip == null || !pip.in) rv.setPadding(dp(6), 0, dp(6), want); });
        });

        toastV = new TextView(this);
        toastV.setTextColor(0xffffffff);
        toastV.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.2f);
        toastV.setPadding(dp(18), dp(9), dp(18), dp(9));
        toastV.setBackground(Kit.round(0xdd000000, dp(22)));
        toastV.setGravity(Gravity.CENTER);
        toastV.setAlpha(0f);
        toastV.setElevation(dp(50));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        tlp.bottomMargin = dp(130);
        root.addView(toastV, tlp);

        pip = new Pip(this);
        pip.build();
        root.post(() -> resCard.maxH = Math.round(root.getHeight() * .34f));
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(500).start();
    }

    private int lastSpace = -1;

    int spaceH() {
        int h = bar.getHeight() + tools.getHeight();
        return h > 0 ? h + dp(6) : dp(100);
    }

    /** Sticky top: follows the page until it reaches the top (web position:sticky). */
    void updateTop() {
        if (topBox == null) return;
        float stick = dp(6) + camCur;
        float y = stick;
        View s = lm.findViewByPosition(1);
        if (s != null) y = Math.max(stick, s.getTop() + s.getTranslationY());
        topBox.setTranslationY(y - fullF * dp(16));
        topBox.setAlpha(1f - fullF);
        player.setTranslationY(fullF * dp(32) + (lay == null ? 0 : lay.dyPx("player")));
        player.setTranslationX(lay == null ? 0 : lay.dxPx("player"));
        player.setAlpha(1f - fullF);
    }

    void applyCam(boolean anim) {
        float to = camOn ? dp(camDp) : 0;
        if (camAn != null) camAn.cancel();
        if (!anim) { camCur = to; ad.notifyItemChanged(0); updateTop(); return; }
        camAn = ValueAnimator.ofFloat(camCur, to);
        camAn.setDuration(380);
        camAn.setInterpolator(Kit.EASE);
        camAn.addUpdateListener(x -> {
            camCur = (float) x.getAnimatedValue();
            ad.notifyItemChanged(0);
            updateTop();
        });
        camAn.start();
    }

    // ------------------------------------------------------------------ theme

    String speedLabel() { return Text.num(SPEEDS[speedIdx]) + "x"; }

    private Drawable ic(String name, int color, float sizeDp) { return new IconDrawable(name, color, dp(sizeDp)); }

    void styleTools() {
        Themes.T t = th;
        styleTool(bGo, false);
        styleTool(bBk, false);
        bFz.setTag(fzOn ? "approx" : "exact");
        styleTool(bFz, fzOn);
        styleTool(bRp, rpOn);
        styleTool(bTm, slEndAt > 0 || slVerse);
        styleTool(bSt, false);
        q.setHint("بحث " + (fzOn ? "تقريبي " + fzP + "%" : "دقيق"));
        q.setHintTextColor(t.mu);
    }

    private void styleTool(ImageView v, boolean on) {
        v.setImageDrawable(new IconDrawable((String) v.getTag(), on ? th.on : lay.colorFor(v, th.ac)));
        v.setBackground(on ? Kit.round(th.ac, dp(20)) : lay.borderFor(v, null, 20));
    }

    void stylePlayer() {
        Themes.T t = th;
        player.setBackground(lay.bg("player", t, 28));
        for (TextView v : new TextView[]{b10, f10, spB, po}) {
            boolean on = v == po && poemMode;
            int col = on ? t.on : lay.colorFor(v, t.ac);
            v.setTextColor(col);
            Drawable d = ic((String) v.getTag(), col, v == spB ? 17.6f : 20.8f);
            if (Boolean.TRUE.equals(v.getTag(R.id.icon_end))) v.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, d, null);
            else v.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
            v.setBackground(on ? Kit.round(t.ac, dp(20)) : lay.borderFor(v, null, 20));
        }
        tm.setTextColor(lay.colorFor(tm, t.mu));
        sk.setProgressTintList(ColorStateList.valueOf(lay.colorFor(sk, t.ac)));
        sk.setThumbTintList(ColorStateList.valueOf(lay.colorFor(sk, t.ac)));
        sk.setProgressBackgroundTintList(ColorStateList.valueOf(t.mu));
        updatePlayIcon(true);
    }

    void styleNight(boolean anim) {
        boolean d = th.dark;
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientCenter(.3f, .25f);
        g.setGradientRadius(dp(30));
        if (d) {
            g.setColors(new int[]{Kit.mix(0xff111111, th.ac | 0xff000000, .28f), 0xff08080a});
            g.setStroke(Math.max(1, dp(1)), Kit.alpha(th.ac, .55f));
        } else {
            g.setColors(new int[]{0xff3a3a42, 0xff0f0f12});
            g.setStroke(Math.max(1, dp(1)), 0x22ffffff);
        }
        bNt.setBackground(g);
        int ic = d ? th.ac : 0xfff1d6a3;
        nMoon.setImageDrawable(new IconDrawable("moon", ic));
        nSun.setImageDrawable(new IconDrawable("sun", ic));
        float mr = d ? 90f : 0f, ms = d ? .3f : 1f, ma = d ? 0f : 1f;
        float sr = d ? 0f : -90f, ss = d ? 1f : .3f, sa = d ? 1f : 0f;
        if (anim) {
            nMoon.animate().rotation(mr).scaleX(ms).scaleY(ms).alpha(ma).setDuration(600).setInterpolator(Kit.EASE).start();
            nSun.animate().rotation(sr).scaleX(ss).scaleY(ss).alpha(sa).setDuration(600).setInterpolator(Kit.EASE).start();
        } else {
            nMoon.setRotation(mr); nMoon.setScaleX(ms); nMoon.setScaleY(ms); nMoon.setAlpha(ma);
            nSun.setRotation(sr); nSun.setScaleX(ss); nSun.setScaleY(ss); nSun.setAlpha(sa);
        }
        bNt.setContentDescription(d ? "الوضع النهاري" : "الوضع الليلي");
    }

    /** A bar/card surface: when the cards are the same colour as the background (true black), a thin outline keeps it visible. */
    android.graphics.drawable.Drawable surf(Themes.T t, int r) {
        return (t.card & 0xffffff) == (t.bg & 0xffffff) ? Kit.stroke(t.card, t.ln, Math.max(1, dp(1)), dp(r)) : Kit.round(t.card, dp(r));
    }

    /** The chosen theme with the user's colour changes for it (if any). */
    Themes.T resolveTheme() {
        Themes.T b = Themes.resolve(themeId, systemDark());
        return Themes.custom(b, sp.getString(Themes.cuKey(themeId, b), null));
    }

    void applyTheme() {
        th = resolveTheme();
        Themes.T t = th;
        root.setBackgroundColor(t.bg);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(t.bg));
        bar.setBackground(lay.bg("bar", t, 28));
        tools.setBackground(lay.bg("tools", t, 24));
        resCard.setBackground(surf(t, 20));
        si.setImageDrawable(new IconDrawable("search", t.mu));
        q.setTextColor(t.tx);
        qc.setTextColor(t.mu);
        qh.setTextColor(t.ac);
        qp.setImageDrawable(new IconDrawable("chevron-up", t.ac));
        qn.setImageDrawable(new IconDrawable("chevron-down", t.ac));
        styleTools();
        styleNight(true);
        stylePlayer();
        getWindow().setStatusBarColor(t.bg);
        getWindow().setNavigationBarColor(t.bg);
        int flags = 0;
        if (!t.dark) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
        ad.notifyItemRangeChanged(0, ad.getItemCount(), ReaderAdapter.STYLE);
        resAd.notifyDataSetChanged();
        rv.invalidate();
        for (Panel x : panels) x.rebuild();
        for (Sheet s : new ArrayList<>(sheets)) s.rebuild();
        lay.apply();
    }

    /** Change theme with a circle that opens from the tapped point (old look covers the screen, a growing hole shows the new one). */
    void setThemeId(String id, float cx, float cy) {
        themeId = id;
        Themes.T r = Themes.resolve(id, systemDark());
        if (!"auto".equals(id)) { if (r.dark) lastDark = id; else lastLight = id; }
        put("theme", themeId);
        put("lastDark", lastDark);
        put("lastLight", lastLight);
        Bitmap shot = null;
        int pl = root.getPaddingLeft(), pt = root.getPaddingTop();
        int w = root.getWidth() - pl - root.getPaddingRight(), h = root.getHeight() - pt - root.getPaddingBottom();
        cx -= pl;
        cy -= pt;
        try {
            if (w > 0 && h > 0) {
                shot = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(shot);
                cv.translate(-pl, -pt);
                root.draw(cv);
            }
        } catch (Throwable e) {
            shot = null;
        }
        applyTheme();
        if (shot == null) return;
        final Reveal rv0 = new Reveal(this, shot, cx, cy);
        rv0.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        rv0.setElevation(dp(100));
        root.addView(rv0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        float maxR = (float) Math.hypot(Math.max(cx, w - cx), Math.max(cy, h - cy));
        ValueAnimator an = ValueAnimator.ofFloat(0f, maxR);
        an.setDuration(620);
        an.setInterpolator(Kit.EASE_IO);
        an.addUpdateListener(x -> { rv0.r = (float) x.getAnimatedValue(); rv0.invalidate(); });
        an.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                root.removeView(rv0);
                rv0.bmp.recycle();
            }
        });
        an.start();
    }

    static final class Reveal extends View {
        final Bitmap bmp;
        final float cx, cy;
        float r;
        private final Path path = new Path();
        private final Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG);

        Reveal(Context c, Bitmap b, float cx, float cy) {
            super(c);
            bmp = b;
            this.cx = cx;
            this.cy = cy;
        }

        @Override
        protected void onDraw(Canvas c) {
            path.reset();
            path.addCircle(cx, cy, Math.max(0.1f, r), Path.Direction.CW);
            path.setFillType(Path.FillType.INVERSE_WINDING);
            c.save();
            c.clipPath(path);
            c.drawBitmap(bmp, 0, 0, pt);
            c.restore();
        }
    }

    void updateBlur() {
        if (Build.VERSION.SDK_INT < 31) return;
        final float to = sheets.isEmpty() ? 0f : dp(4);
        if (blurAn != null) blurAn.cancel();
        blurAn = ValueAnimator.ofFloat(blurR, to);
        blurAn.setDuration(260);
        blurAn.addUpdateListener(x -> {
            blurR = (float) x.getAnimatedValue();
            RenderEffect e = blurR < .5f ? null : RenderEffect.createBlurEffect(blurR, blurR, Shader.TileMode.CLAMP);
            rv.setRenderEffect(e);
            topBox.setRenderEffect(e);
            player.setRenderEffect(e);
        });
        blurAn.start();
    }

    void toast(String m) {
        toastV.setText(m);
        toastV.animate().cancel();
        if (toastV.getAlpha() < .05f) toastV.setTranslationY(dp(20));
        toastV.animate().alpha(1f).translationY(0f).setDuration(250).setInterpolator(Kit.EASE).start();
        ui.removeCallbacks(hideToast);
        ui.postDelayed(hideToast, 1900);
    }

    private final Runnable hideToast = () -> toastV.animate().alpha(0f).translationY(dp(20)).setDuration(250).start();

    // ------------------------------------------------------------------ settings changes

    private DefaultItemAnimator itemAnim;
    private final Runnable restoreAnim = () -> rv.setItemAnimator(itemAnim);

    /** Continuous changes (sliders): no item move animations while dragging, they would fight each other. */
    void quietLayout() {
        rv.setItemAnimator(null);
        ui.removeCallbacks(restoreAnim);
        ui.postDelayed(restoreAnim, 450);
    }

    /** Font size for the floating window only (not saved). */
    void tempFs(float v) {
        if (Math.abs(v - fs) < .005f) return;
        quietLayout();
        fs = v;
        ad.notifyItemRangeChanged(0, ad.getItemCount(), ReaderAdapter.STYLE);
        rv.invalidateItemDecorations();
    }

    void setFs(float v) {
        quietLayout();
        fs = v;
        put("fs", fs);
        ad.notifyItemRangeChanged(0, ad.getItemCount(), ReaderAdapter.STYLE);
        rv.invalidateItemDecorations();
    }

    void setGlow(boolean v) {
        glow = v;
        put("glow", glow);
        ad.notifyItemRangeChanged(2, p.n, ReaderAdapter.STYLE);
    }

    void setNosel(boolean v) {
        nosel = v;
        put("nosel", nosel);
        ad.notifyItemRangeChanged(2, p.n, ReaderAdapter.STYLE);
    }

    void fuzzyChanged() {
        put("fzOn", fzOn);
        put("fzP", fzP);
        styleTools();
        Kit.bump(bFz);
        fzPanel.rebuild();
        ui.removeCallbacks(searchRun);
        if (!q.getText().toString().trim().isEmpty()) ui.postDelayed(searchRun, 140);
    }

    private final Runnable saveZRun = () -> put("zz", Z.save());

    /** Wave settings changed: rebuild the plan and re-lay the lines (they glide to their new places). */
    void applyZ(boolean animate) {
        Z.build(p, nkw);
        ui.removeCallbacks(saveZRun);
        ui.postDelayed(saveZRun, 250);
        if (animate) LineView.Frame.animateUntil = SystemClock.uptimeMillis() + 600;
        else quietLayout();
        ad.notifyItemRangeChanged(2, p.n, ReaderAdapter.STYLE);
        rv.invalidateItemDecorations();
    }

    void setFull(boolean v) {
        if (full == v) return;
        full = v;
        for (Panel x : panels) x.hide();
        hideKeyboard();
        if (fullAn != null) fullAn.cancel();
        if (v) {
            topBox.setVisibility(View.VISIBLE);
            player.setVisibility(View.VISIBLE);
            lay.apply();
        }
        fullAn = ValueAnimator.ofFloat(fullF, v ? 1f : 0f);
        fullAn.setDuration(380);
        fullAn.setInterpolator(Kit.EASE);
        fullAn.addUpdateListener(x -> { fullF = (float) x.getAnimatedValue(); updateTop(); });
        fullAn.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (full) { topBox.setVisibility(View.INVISIBLE); player.setVisibility(View.INVISIBLE); }
            }
            @Override public void onAnimationStart(android.animation.Animator a) {
                if (!full) { topBox.setVisibility(View.VISIBLE); player.setVisibility(View.VISIBLE); lay.apply(); }
            }
        });
        fullAn.start();
        if (v && !(pip != null && pip.in)) toast("اضغط مرتين على مكان فاضي للرجوع");
    }

    /** Full-screen reading without the bars, at once (no animation, no hint): used by the floating window. */
    void setFullNow(boolean v) {
        full = v;
        for (Panel x : panels) x.hide();
        hideKeyboard();
        if (fullAn != null) { fullAn.removeAllListeners(); fullAn.cancel(); fullAn = null; }
        fullF = v ? 1f : 0f;
        topBox.setVisibility(v ? View.INVISIBLE : View.VISIBLE);
        player.setVisibility(v ? View.INVISIBLE : View.VISIBLE);
        lay.apply();
        updateTop();
    }

    /** Bottom padding of the list under the player bar (the floating window uses its own while it is open). */
    void fixPad() {
        if (player == null || rv == null) return;
        int want = Math.max(dp(150), player.getHeight() + dp(40));
        if (rv.getPaddingBottom() != want) rv.setPadding(dp(6), 0, dp(6), want);
    }

    /** The font size the user chose (while the floating window is open, `fs` is a temporary, smaller one). */
    float realFs() { return pip != null && pip.in ? pip.savedFs : fs; }

    void hideKeyboard() {
        if (q != null && q.hasFocus()) {
            q.clearFocus();
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(q.getWindowToken(), 0);
        }
    }

    // ------------------------------------------------------------------ geometry & scrolling

    float midY() {
        if (full) return rv.getHeight() / 2f;
        float tb = topBox.getTop() - rv.getTop() + topBox.getTranslationY() + tools.getBottom();
        float pt = player.getTop() - rv.getTop() + player.getTranslationY();
        return (tb + pt) / 2f;
    }

    /** The poem line in the middle of the visible area (web centerLine). */
    int centerLine() {
        float y = midY();
        View ch = rv.findChildViewUnder(rv.getWidth() / 2f, y);
        int pos = ch == null ? -1 : rv.getChildAdapterPosition(ch);
        if (pos < 2) {
            int best = -1;
            float bd = Float.MAX_VALUE;
            for (int i = 0; i < rv.getChildCount(); i++) {
                View c = rv.getChildAt(i);
                int ps = rv.getChildAdapterPosition(c);
                if (ps < 2) continue;
                float dd = Math.abs((c.getTop() + c.getBottom()) / 2f - y);
                if (dd < bd) { bd = dd; best = ps; }
            }
            pos = best;
        }
        if (pos < 2) return p.verses.length > 0 ? p.verses[0] : -1;
        int lo = pos - 2;
        for (int d = 0; d < 14; d++) {
            int x = lo - d, z = lo + d;
            if (x >= 0 && p.words[x] != null) return x;
            if (z < p.n && p.words[z] != null) return z;
        }
        return -1;
    }

    int visOrd() {
        int l = centerLine();
        return l < 0 ? 1 : Math.max(1, ordOf[l]);
    }

    /** Line nearest to y (for swipes that start on empty space beside the words). */
    int lineAtY(float y) {
        int best = -1;
        float bd = Float.MAX_VALUE;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View c = rv.getChildAt(i);
            if (!(c instanceof LineView.Frame)) continue;
            float top = c.getTop() + c.getTranslationY(), bot = c.getBottom() + c.getTranslationY();
            float dd = y < top ? top - y : (y > bot ? y - bot : 0);
            if (dd < bd) { bd = dd; best = ((LineView.Frame) c).tv.line; }
        }
        return best;
    }

    /** Bring a line to the middle of the visible area, gliding (speed = "return to reading" setting). */
    void reveal(final int line, boolean smooth) {
        if (line < 0 || line >= p.n) return;
        if (pip != null && pip.in) { pip.update(false); return; }
        final int pos = line + 2;
        float mid = midY();
        View v = lm.findViewByPosition(pos);
        if (v != null) {
            float c = v.getTop() + v.getHeight() / 2f;
            int dy = Math.round(c - mid);
            if (Math.abs(dy) < 2) return;
            if (!smooth) { rv.scrollBy(0, dy); return; }
            int dur = Math.round(Math.min(950f, 300f + Math.abs(dy) * .32f) / spReturn);
            rv.smoothScrollBy(0, dy, Kit.SCROLL, Math.max(80, dur));
            return;
        }
        if (!smooth) {
            lm.scrollToPositionWithOffset(pos, Math.round(mid - fontPx() * 1.2f));
            return;
        }
        int first = lm.findFirstVisibleItemPosition(), last = lm.findLastVisibleItemPosition();
        if (pos > last && pos - last < 30 || pos < first && first - pos < 30) {
            LinearSmoothScroller s = new LinearSmoothScroller(this) {
                @Override public int calculateDtToFit(int vs, int ve, int bs, int be, int pref) {
                    return Math.round(midY() - (vs + ve) / 2f);
                }
                @Override protected float calculateSpeedPerPixel(android.util.DisplayMetrics dm) {
                    return 38f / dm.densityDpi / spReturn;
                }
            };
            s.setTargetPosition(pos);
            lm.startSmoothScroll(s);
            return;
        }
        // far away: jump close (just off-centre) then glide the rest
        boolean down = pos > last;
        lm.scrollToPositionWithOffset(pos, Math.round(down ? rv.getHeight() * .8f : rv.getHeight() * .12f));
        rv.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                rv.getViewTreeObserver().removeOnPreDrawListener(this);
                if (lm.findViewByPosition(pos) != null) reveal(line, true);
                return true;
            }
        });
    }

    void flip(int dir) {
        lastUser = SystemClock.uptimeMillis();
        int dy = dir * Math.max(dp(200), rv.getHeight() - dp(230));
        rv.smoothScrollBy(0, dy, Kit.SCROLL, Math.max(80, Math.round(420f / spScroll)));
    }

    void gotoLine(int l, boolean seek) {
        if (l < 0 || l >= p.n) return;
        lastUser = SystemClock.uptimeMillis();
        if (seek && hasAudio && ctl != null && sourceSet && !Double.isNaN(p.lineT[l])) {
            ctl.seekTo(seekOf(p.lineT[l]));
        }
        reveal(l, true);
    }

    /** Bookmark jump: exact saved audio time (old bookmarks without a time: start of the line). */
    void gotoTime(int l, double t) {
        if (l < 0 || l >= p.n) return;
        lastUser = SystemClock.uptimeMillis();
        if (hasAudio && ctl != null && sourceSet) {
            double x = !Double.isNaN(t) && t >= 0 ? t : (Double.isNaN(p.lineT[l]) ? -1 : p.lineT[l] - .15);
            if (x >= 0) ctl.seekTo(Math.max(0, (long) (x * 1000) - trOff));
        }
        reveal(l, true);
    }

    boolean lineVisible(int line) {
        View v = lm.findViewByPosition(line + 2);
        if (v == null) return false;
        float tb = full ? 0 : topBox.getTop() - rv.getTop() + topBox.getTranslationY() + tools.getBottom();
        float pt = full ? rv.getHeight() : player.getTop() - rv.getTop() + player.getTranslationY();
        return v.getBottom() > tb && v.getTop() < pt;
    }

    void goToReading() {
        int l = curLine >= 0 ? curLine : savedLine;
        if (l < 0) { toast("لسه مفيش مكان قراءة"); return; }
        lastUser = 0;
        reveal(l, true);
    }

    // ------------------------------------------------------------------ touches on the poem

    private float dX, dY;
    private long dT;

    private void onRvTouch(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            dX = e.getX();
            dY = e.getY();
            dT = SystemClock.uptimeMillis();
            hideKeyboard();
        } else if (a == MotionEvent.ACTION_MOVE) {
            if (Math.abs(e.getY() - dY) > dp(8)) lastUser = SystemClock.uptimeMillis();
        } else if (a == MotionEvent.ACTION_UP) {
            float dx = e.getX() - dX, dy = e.getY() - dY;
            if (Math.abs(dx) > dp(26) && Math.abs(dx) > Math.abs(dy) * 1.15f && SystemClock.uptimeMillis() - dT < 1100) {
                int l = lineAtY(dY);
                if (l >= 0) {
                    clearSelections();
                    Kit.haptic(rv);
                    Features.linePanel(this, l);
                }
            }
        }
        gd.onTouchEvent(e);
    }

    private boolean anySelection() {
        for (int i = 0; i < rv.getChildCount(); i++) {
            View c = rv.getChildAt(i);
            if (c instanceof LineView.Frame && ((LineView.Frame) c).tv.hasSelection()) return true;
        }
        return false;
    }

    private void clearSelections() {
        for (int i = 0; i < rv.getChildCount(); i++) {
            View c = rv.getChildAt(i);
            if (c instanceof LineView.Frame) {
                LineView tv = ((LineView.Frame) c).tv;
                if (tv.hasSelection()) { tv.clearFocus(); tv.setText(tv.getText()); }
            }
        }
    }

    private LineView textViewAt(float x, float y, float[] local) {
        View ch = rv.findChildViewUnder(x, y);
        if (!(ch instanceof LineView.Frame)) return null;
        LineView tv = ((LineView.Frame) ch).tv;
        local[0] = x - ch.getLeft() - ch.getTranslationX() - tv.getLeft() - tv.getTranslationX();
        local[1] = y - ch.getTop() - ch.getTranslationY() - tv.getTop() - tv.getTranslationY();
        return tv;
    }

    boolean onTextAt(float x, float y) {
        float[] l = new float[2];
        LineView tv = textViewAt(x, y, l);
        return tv != null && tv.onText(l[0], l[1], dp(12));
    }

    private void tap(MotionEvent e) {
        if (anySelection()) return;
        float x = e.getX(), y = e.getY();
        float[] l = new float[2];
        LineView tv = textViewAt(x, y, l);
        if (tv != null && tv.line >= 0 && tv.onText(l[0], l[1], dp(12))) {
            onLineText(tv.line, tv);
            return;
        }
        boolean right = x > rv.getWidth() / 2f;
        flip((p.rtl ? !right : right) ? 1 : -1);
    }

    private void onLineText(int line, LineView tv) {
        if (memoHide(line) != 0) {
            revealed.add(line);
            ad.notifyItemChanged(line + 2, ReaderAdapter.STYLE);
            tv.setAlpha(.2f);
            tv.animate().alpha(1f).setDuration(420).setInterpolator(Kit.EASE).start();
            return;
        }
        double t = p.lineT[line];
        if (Double.isNaN(t)) return;
        if (!hasAudio) {
            toast("اختر الملف الصوتي أولاً");
            pickAudio();
            return;
        }
        if (ctl == null || !sourceSet) { toast("الصوت لسه بيتحمّل…"); return; }
        ctl.seekTo(seekOf(t));
        ctl.play();
    }

    // ------------------------------------------------------------------ line state used by the adapter

    String subText() {
        String s = p.verses.length + " سطر";
        if (savedT >= 0) s += " — آخر موضع: " + Text.fm(savedT);
        if (lastPct >= 0) s += " · " + lastPct + "%";
        return s;
    }

    int[] hitWordsOf(int line) { return hitWords == null ? null : hitWords[line]; }

    boolean isHit(int line) { return hitSet != null && line < hitSet.length && hitSet[line]; }

    boolean isAct(int line) { return hi >= 0 && hi < hits.length && hits[hi] == line; }

    boolean inRange(int line, int a, int b) {
        if (a <= 0 && b <= 0) return true;
        int o = ordOf[line];
        int lo = a <= 0 ? 1 : a, up = b <= 0 ? Integer.MAX_VALUE : b;
        return o >= lo && o <= up;
    }

    /** 0 = visible, 1 = whole line hidden, 2 = some words hidden. */
    int memoHide(int line) {
        if (!memoOn || revealed.contains(line) || p.words[line] == null || !inRange(line, memoA, memoB)) return 0;
        if (memoMode == 0) return 1;
        if (memoMode == 1) return line > curLine ? 1 : 0;
        return 2;
    }

    // ------------------------------------------------------------------ search

    void doSearch() {
        searchQueued = false;
        final String s = q.getText().toString().trim();
        clearHits();
        if (s.isEmpty()) return;
        if (nkw == null) { pendingSearch = true; qc.setText("…"); return; }
        final int gen = ++searchGen;
        final boolean fz = fzOn;
        final int pc = fzP;
        final String[][] n = nkw;
        qc.setText("…");
        exec.execute(() -> {
            final Text.Hits h = Text.search(n, s, fz, pc);
            ui.post(() -> { if (gen == searchGen) applyHits(h); });
        });
    }

    private void applyHits(Text.Hits h) {
        hits = h.lines;
        hitWords = new int[p.n][];
        hitSet = new boolean[p.n];
        for (int k = 0; k < hits.length; k++) { hitWords[hits[k]] = h.words[k]; hitSet[hits[k]] = true; }
        hi = -1;
        resAd.reset();
        ad.notifyItemRangeChanged(2, p.n, ReaderAdapter.STYLE);
        if (hits.length > 0) {
            qh.setVisibility(View.VISIBLE);
            showList(true);
            go(1);
        } else {
            qc.setText("0");
        }
    }

    void clearHits() {
        boolean had = hits.length > 0;
        hits = new int[0];
        hitWords = null;
        hitSet = null;
        hi = -1;
        resAd.reset();
        if (resCard.getVisibility() == View.VISIBLE) Kit.collapse(resCard);
        qh.setVisibility(View.GONE);
        qc.setText("");
        if (had) ad.notifyItemRangeChanged(2, p.n, ReaderAdapter.STYLE);
        rv.invalidate();
    }

    void showList(boolean on) {
        listOn = on;
        qh.setText(on ? "إخفاء القائمة" : "إظهار القائمة");
        if (on && hits.length > 0) {
            if (resCard.getVisibility() != View.VISIBLE) {
                resAd.animateIn = true;
                Kit.expand(resCard, topBox.getWidth() - topBox.getPaddingLeft() - topBox.getPaddingRight());
            }
        } else if (resCard.getVisibility() == View.VISIBLE) Kit.collapse(resCard);
    }

    void go(int d) {
        if (hits.length == 0) return;
        hi = (hi + d + hits.length) % hits.length;
        mark();
        reveal(hits[hi], true);
        lastUser = SystemClock.uptimeMillis();
    }

    void mark() {
        resAd.notifyDataSetChanged();
        if (hi >= 0 && hi < Math.min(hits.length, ResAdapter.MAXR) && listOn) {
            LinearLayoutManager rl = (LinearLayoutManager) resList.getLayoutManager();
            if (rl != null) rl.scrollToPositionWithOffset(hi, resCard.maxH / 2 - dp(24));
        }
        qc.setText(hits.length > 0 ? (hi + 1) + "/" + hits.length : "0");
        rv.invalidate();
    }

    /** Search results: each one is its own soft card (time pill + text), with room to breathe between them. */
    final class ResAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        static final int MAXR = 300;
        boolean animateIn;

        void reset() { notifyDataSetChanged(); }

        @Override public int getItemCount() {
            int n = Math.min(hits.length, MAXR);
            return n + (hits.length > MAXR ? 1 : 0);
        }

        final class RH extends RecyclerView.ViewHolder {
            final LinearLayout row;
            final TextView time, txt;
            RH(LinearLayout r, TextView tm, TextView tx) { super(r); row = r; time = tm; txt = tx; }
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(14), dp(10));
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(6), dp(3), dp(6), dp(3));
            row.setLayoutParams(lp);
            TextView tm = new TextView(MainActivity.this);
            tm.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11.5f);
            tm.setTypeface(Typeface.DEFAULT_BOLD);
            tm.setGravity(Gravity.CENTER);
            tm.setTextDirection(View.TEXT_DIRECTION_LTR);
            tm.setPadding(dp(9), dp(3), dp(9), dp(3));
            tm.setMinWidth(dp(46));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.setMarginEnd(dp(12));
            row.addView(tm, tl);
            TextView tx = new TextView(MainActivity.this);
            tx.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.8f);
            tx.setLineSpacing(0f, 1.4f);
            row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            return new RH(row, tm, tx);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h0, int pos) {
            RH h = (RH) h0;
            LinearLayout row = h.row;
            Themes.T c = th;
            row.setLayoutDirection(p.rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            h.txt.setTextDirection(p.rtl ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR);
            if (pos >= Math.min(hits.length, MAXR)) {
                h.time.setVisibility(View.GONE);
                row.setBackground(null);
                row.setGravity(Gravity.CENTER);
                h.txt.setGravity(Gravity.CENTER);
                h.txt.setText("… عرض أول " + MAXR + " نتيجة من " + hits.length + " — ضيّق البحث");
                h.txt.setTextColor(c.mu);
                h.txt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.8f);
                row.setOnClickListener(null);
                row.setOnTouchListener(null);
                row.setClickable(false);
                row.setScaleX(1f); row.setScaleY(1f); row.setAlpha(1f); row.setTranslationY(0f);
                return;
            }
            boolean sel = pos == hi;
            row.setGravity(Gravity.CENTER_VERTICAL);
            h.txt.setGravity(Gravity.START);
            h.txt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16.8f);
            h.txt.setTextColor(c.tx);
            // card: soft tint (a touch stronger for the selected result, with an accent outline)
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(sel ? Kit.alpha(c.ac, .14f) : Kit.alpha(c.tx, c.dark ? .05f : .035f));
            if (sel) bg.setStroke(Math.max(1, dp(1)), Kit.alpha(c.ac, .55f));
            row.setBackground(bg);
            // time pill
            h.time.setVisibility(View.VISIBLE);
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(20));
            pill.setColor(sel ? Kit.alpha(c.ac, .22f) : Kit.alpha(c.mu, .16f));
            h.time.setBackground(pill);
            h.time.setTextColor(sel ? c.ac : c.mu);
            final int r = pos, li = hits[pos];
            h.time.setText(Text.fm(p.lineT[li]));
            String[] w = p.words[li];
            int[] hw = hitWords == null ? null : hitWords[li];
            SpannableStringBuilder b = new SpannableStringBuilder();
            for (int k = 0; k < w.length; k++) {
                if (k > 0) b.append(' ');
                int s0 = b.length();
                b.append(w[k]);
                if (hw != null) for (int z : hw) if (z == k) {
                    b.setSpan(new Spans.Mark(c.mk, Kit.alpha(c.mk, .22f), dp(5), dp(3)), s0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    break;
                }
            }
            h.txt.setText(b);
            row.setOnClickListener(v -> {
                hi = r;
                mark();
                reveal(li, true);
                lastUser = SystemClock.uptimeMillis();
            });
            row.setOnTouchListener((x, e) -> {
                int ac = e.getActionMasked();
                if (ac == MotionEvent.ACTION_DOWN) x.animate().scaleX(.985f).scaleY(.985f).setDuration(100).setInterpolator(Kit.EASE).start();
                else if (ac == MotionEvent.ACTION_UP || ac == MotionEvent.ACTION_CANCEL) x.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(Kit.EASE).start();
                return false;
            });
            if (animateIn && pos < 12) {
                row.setAlpha(0f);
                row.setTranslationY(dp(8));
                row.animate().alpha(1f).translationY(0f).setStartDelay(pos * 28L).setDuration(280).setInterpolator(Kit.EASE).start();
                if (pos == Math.min(11, getItemCount() - 1)) animateIn = false;
            } else {
                row.setAlpha(1f);
                row.setTranslationY(0f);
            }
        }
    }

    private Drawable lineBottom(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0);
        g.setStroke(Math.max(1, dp(1)), color);
        android.graphics.drawable.InsetDrawable d = new android.graphics.drawable.InsetDrawable(g, -dp(2), -dp(2), -dp(2), 0);
        return d;
    }

    // ------------------------------------------------------------------ audio

    String audioLabel() {
        if (!hasAudio) return "اختر الملف الصوتي";
        if (EMBEDDED.equals(audioUri)) return "الصوت مضمّن";
        String n = audioName == null ? "ملف صوتي" : audioName;
        return n.length() > 22 ? n.substring(0, 22) : n;
    }

    private void detectAudio() {
        String picked = sp.getString("audioUri", null);
        audioName = sp.getString("audioName", null);
        if (picked != null) {
            audioUri = picked;
            hasAudio = true;
            return;
        }
        try {
            AssetFileDescriptor fd = getAssets().openFd("audio.bin");
            long len = fd.getLength();
            fd.close();
            if (len > 0) { hasAudio = true; audioUri = EMBEDDED; }
        } catch (Exception ignored) { }
    }

    void pickAudio() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("audio/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, 77);
        } catch (Exception e) {
            toast("مفيش تطبيق لاختيار الملفات");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req >= 80 && req <= 82) { Edits.onResult(this, req, res, data); return; }
        if ((req == 78 || req == 79) && res == RESULT_OK && data != null && data.getData() != null) {
            if (req == 78) Features.writeBackup(this, data.getData());
            else Features.readBackup(this, data.getData());
            return;
        }
        if (req == 77 && res == RESULT_OK && data != null && data.getData() != null) {
            Uri u = data.getData();
            try { getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
            audioUri = u.toString();
            audioName = null;
            try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) audioName = c.getString(0);
            } catch (Exception ignored) { }
            hasAudio = true;
            sp.edit().putString("audioUri", audioUri).putString("audioName", audioName).apply();
            sourceSet = false;
            stylePlayer();
            applySource();
            return;
        }
        super.onActivityResult(req, res, data);
    }

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 5);
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (!pm.isIgnoringBatteryOptimizations(getPackageName()) && !sp.getBoolean("asked_batt", false)) {
                sp.edit().putBoolean("asked_batt", true).apply();
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            }
        } catch (Exception ignored) { }
    }

    private void connectController() {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        cf = new MediaController.Builder(this, token).buildAsync();
        cf.addListener(() -> {
            try { ctl = cf.get(); } catch (Exception e) { return; }
            ctl.addListener(new Player.Listener() {
                @Override public void onIsPlayingChanged(boolean playing) { updatePlayIcon(false); }
                @Override public void onPlaybackStateChanged(int st) { updatePlayIcon(false); }
            });
            applySource();
        }, MoreExecutors.directExecutor());
    }

    void applySource() {
        if (ctl == null || !hasAudio || audioUri == null) return;
        MediaItem ex = ctl.getCurrentMediaItem();
        if (ex != null && ex.localConfiguration != null && audioUri.equals(ex.localConfiguration.uri.toString())
                && ctl.getPlaybackState() != Player.STATE_IDLE) {
            sourceSet = true;
            updatePlayIcon(false);
            return;
        }
        // اسم التطبيق من المانيفست (المحوّل بيغيّره من غير ما يبني من جديد)، والعنوان من القصيدة نفسها
        String label = getString(R.string.app_name);
        try { CharSequence l = getApplicationInfo().loadLabel(getPackageManager()); if (l != null && l.length() > 0) label = l.toString(); } catch (Exception ignored) { }
        String title = p.title != null && !p.title.trim().isEmpty() ? p.title.trim() : label;
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .setTitle(title).setDisplayTitle(title)
                .setArtist(label).setAlbumTitle(label)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).setIsPlayable(true);
        byte[] art = artwork();
        if (art != null) mb.setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER);
        MediaItem item = new MediaItem.Builder().setUri(audioUri).setMediaMetadata(mb.build()).build();
        ctl.setMediaItem(item, Math.max(0, pendingSeekMs));
        ctl.setPlaybackParameters(new PlaybackParameters(SPEEDS[speedIdx]));
        ctl.prepare();
        sourceSet = true;
        updatePlayIcon(false);
    }

    private byte[] artwork() {
        if (artBytes != null) return artBytes;
        try {
            Drawable d = getResources().getDrawable(R.drawable.ic_launcher, getTheme());
            Bitmap bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 512, 512);
            d.draw(new Canvas(bmp));
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bo);
            artBytes = bo.toByteArray();
        } catch (Throwable ignored) {
            artBytes = null;
        }
        return artBytes;
    }

    void togglePlay() {
        if (!hasAudio) { pickAudio(); return; }
        if (ctl == null || !sourceSet) { toast("الصوت لسه بيتحمّل…"); return; }
        cancelFade();
        if (ctl.getPlaybackState() == Player.STATE_ENDED) ctl.seekTo(0);
        if (ctl.getPlayWhenReady()) ctl.pause(); else ctl.play();
        Kit.bump(pp);
    }

    /** Where to seek so that the line starts exactly when its first word lights up (accounts for the tracking offset). */
    long seekOf(double t) { return Math.max(0, (long) ((t - .15) * 1000) - trOff); }

    /** The previous / next verse (replaces the old ±10 seconds buttons). Pressing "previous" in the middle of a verse restarts it first. */
    void stepLine(int dir) {
        if (ctl == null || !sourceSet) { toast("الصوت لسه بيتحمّل…"); return; }
        int nv = p.verses.length;
        if (nv == 0) return;
        int cur = curLine >= 0 ? curLine : centerLine();
        int o = cur >= 0 ? Math.max(1, ordOf[cur]) : 1;
        double now = (ctl.getCurrentPosition() + trOff) / 1000.0;
        int to;
        if (dir > 0) to = Math.min(nv, o + 1);
        else to = (now - p.lineT[p.verses[o - 1]] > 1.2 || o == 1) ? o : o - 1;
        lastUser = 0;
        ctl.seekTo(seekOf(p.lineT[p.verses[to - 1]]));
        Kit.bump(dir > 0 ? f10 : b10);
    }

    void setTrOff(int ms) {
        trOff = ms;
        put("trOff", ms);
        PlaybackService.OFF = ms;
    }

    /** Verse start times for the notification buttons (same process as the playback service). */
    void publishLines() {
        double[] vt = new double[p.verses.length];
        for (int i = 0; i < vt.length; i++) vt[i] = p.lineT[p.verses[i]];
        PlaybackService.LINE_T = vt;
        PlaybackService.OFF = trOff;
    }

    /** Fill the screen up to the camera cut-out (or leave the system's black bars). */
    void applyCutout() {
        if (Build.VERSION.SDK_INT < 28) return;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = fillCut
                ? (Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES)
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        getWindow().setAttributes(lp);
    }

    // ---- floating mini window (Picture-in-Picture)

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!pipOn || pip == null || pip.in || !pip.playing()) return;
        if (SystemClock.uptimeMillis() - internalLaunch < 1500) return;   // فتح ملف/مشاركة من جوه التطبيق مش خروج
        pip.enter();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration cfg) {
        super.onPictureInPictureModeChanged(inPip, cfg);
        if (pip != null) pip.onMode(inPip);
    }

    @Override
    public void startActivityForResult(Intent i, int req, Bundle o) {
        internalLaunch = SystemClock.uptimeMillis();
        super.startActivityForResult(i, req, o);
    }

    void seekBy(long ms) {
        if (ctl == null || !sourceSet) return;
        ctl.seekTo(Math.max(0, ctl.getCurrentPosition() + ms));
    }

    private void cycleSpeed() {
        speedIdx = (speedIdx + 1) % SPEEDS.length;
        put("speedIdx", speedIdx);
        spB.setText(speedLabel());
        Kit.bump(spB);
        if (ctl != null) ctl.setPlaybackParameters(new PlaybackParameters(SPEEDS[speedIdx]));
    }

    private String playIcon = "";

    void updatePlayIcon(boolean force) {
        if (pp == null || th == null) return;
        boolean playing = ctl != null && ctl.getPlayWhenReady() && ctl.getPlaybackState() != Player.STATE_ENDED;
        String n = playing ? "pause" : "play";
        if (force || !n.equals(playIcon)) {
            boolean changed = !n.equals(playIcon) && !playIcon.isEmpty();
            playIcon = n;
            pp.setImageDrawable(new IconDrawable(n, lay.colorFor(pp, th.ac), dp(24)));
            if (pip != null) pip.refresh();
            if (changed) {
                pp.setRotation(-30f);
                pp.setAlpha(.3f);
                pp.animate().rotation(0f).alpha(1f).setDuration(260).setInterpolator(Kit.EASE).start();
            }
        }
        if (!playing) savePosition();
    }

    void cancelFade() {
        if (fadeAn != null) {
            fadeAn.cancel();
            fadeAn = null;
            if (ctl != null) ctl.setVolume(1f);
        }
    }

    // ------------------------------------------------------------------ position

    private void restorePosition() {
        if (savedT >= 0 && p.wStart.length > 0) {
            int w = p.wordAt(savedT + trOff / 1000.0);
            curWord = w;
            curLine = p.wLine[w];
            deco.setWord(w, false);
            deco.setLine(curLine, false);
            pendingSeekMs = (long) (savedT * 1000);
            lastPct = (int) Math.round(100.0 * w / Math.max(1, p.wStart.length - 1));
        }
        final int line = savedLine >= 0 && savedLine < p.n ? savedLine : curLine;
        if (line >= 0) {
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
                int tries;
                @Override public boolean onPreDraw() {
                    if (bar.getHeight() == 0 && tries++ < 5) return true;
                    root.getViewTreeObserver().removeOnPreDrawListener(this);
                    reveal(line, false);
                    return true;
                }
            });
        }
    }

    void savePosition() {
        if (p == null) return;
        double t;
        if (ctl != null && sourceSet) t = ctl.getCurrentPosition() / 1000.0;
        else if (savedT >= 0) t = savedT;
        else return;
        sp.edit().putLong("pos", Double.doubleToLongBits(t)).putInt("line", curLine).apply();
    }

    // ------------------------------------------------------------------ the 100 ms tick: tracking, repeat, sleep, keep-awake

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            try { tick(); } catch (RuntimeException ignored) { }
            ui.postDelayed(this, 100);
        }
    };

    private boolean keepNow;

    private void tick() {
        long now = SystemClock.uptimeMillis();
        boolean wantKeep = false;
        if (keepOn) {
            int ref = (ctl != null && ctl.isPlaying() && curLine >= 0) ? curLine : centerLine();
            wantKeep = ref < 0 || inRange(ref, keepA, keepB);
        }
        if (wantKeep != keepNow) {
            keepNow = wantKeep;
            if (wantKeep) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (ctl == null || !sourceSet) return;
        long pos = ctl.getCurrentPosition(), dur = ctl.getDuration();
        if (dur > 0) {
            tm.setText(Text.fm(pos / 1000.0) + " / " + Text.fm(dur / 1000.0));
            if (!sk.isPressed()) sk.setProgress((int) (pos * 1000 / dur));
        }
        if (ctl.getPlaybackState() != Player.STATE_IDLE && p.wStart.length > 0) {
            int w = p.wordAt((pos + trOff) / 1000.0);
            if (w >= 0 && w != curWord) {
                int ol = curLine;
                curWord = w;
                curLine = p.wLine[w];
                deco.setWord(w, true);
                if (curLine != ol) {
                    deco.setLine(curLine, true);
                    if (memoOn && memoMode == 1) {
                        if (ol >= 0 && Math.abs(curLine - ol) <= 3) {
                            for (int k = Math.min(ol, curLine); k <= Math.max(ol, curLine); k++) ad.notifyItemChanged(k + 2, ReaderAdapter.STYLE);
                        } else ad.notifyItemRangeChanged(2, p.n, ReaderAdapter.STYLE);
                    }
                    if (trFollow && now - lastUser > trDelay * 1000L) reveal(curLine, true);
                    if (slVerse && slEndLine >= 0 && curLine > slEndLine) Features.sleepNow(this, 1200);
                }
                rv.invalidate();
                if (pip != null && pip.in) pip.update(false);
                int pct = (int) Math.round(100.0 * w / Math.max(1, p.wStart.length - 1));
                if (pct != lastPct) { lastPct = pct; ad.notifyItemChanged(0); }
            }
        }
        if (rpOn) Features.repeatTick(this, pos, dur);
        if (slEndAt > 0) Features.sleepTick(this, now);
        if (ctl.isPlaying() && now - lastSave > 1000) {
            lastSave = now;
            savePosition();
        }
    }

    void toggleRepeat() {
        if (rpOn) Features.stopRepeat(this, true);
        else Features.startRepeat(this, -1);
    }
}
