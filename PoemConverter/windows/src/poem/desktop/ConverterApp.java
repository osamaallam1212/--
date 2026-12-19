package poem.desktop;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

import poem.core.Convert;
import poem.core.HtmlPoem;
import poem.core.Key;

/** محوّل القصايد للكمبيوتر: ملفات القصايد + صور + أسماء ⇒ APK لكل قصيدة و/أو EXE أصلي لويندوز. نفس كود المحوّل اللي على الموبايل. */
public final class ConverterApp {
    static final class Item { File html, image; String name; }

    final List<Item> items = new ArrayList<>();
    final JFrame f = new JFrame("محوّل القصايد");
    final Model model = new Model();
    final JTable table = new JTable(model);
    final JCheckBox cbApk = new JCheckBox("APK للموبايل", true), cbExe = new JCheckBox("EXE للكمبيوتر", true);
    final JLabel dirL = new JLabel(), keyL = new JLabel();
    final JTextArea log = new JTextArea(9, 40);
    final JButton go = new JButton("حوّل");
    File outDir;
    final File home, appDir;

    final class Model extends AbstractTableModel {
        final String[] cols = {"الاسم (اسم التطبيق)", "ملف القصيدة", "الصورة"};
        public int getRowCount() { return items.size(); }
        public int getColumnCount() { return 3; }
        public String getColumnName(int c) { return cols[c]; }
        public boolean isCellEditable(int r, int c) { return c == 0; }
        public Object getValueAt(int r, int c) { Item it = items.get(r); return c == 0 ? it.name : c == 1 ? it.html.getName() : it.image == null ? "(أيقونة افتراضية)" : it.image.getName(); }
        public void setValueAt(Object v, int r, int c) { if (c == 0) items.get(r).name = String.valueOf(v); }
    }

    ConverterApp() {
        String ad = System.getenv("APPDATA");
        home = new File(ad != null ? ad : System.getProperty("user.home"), "PoemConverter");
        home.mkdirs();
        File here;
        try { here = new File(ConverterApp.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParentFile(); } catch (Exception e) { here = new File("."); }
        appDir = here;
        String od = prefs().getProperty("out");
        if (od != null && new File(od).isDirectory()) outDir = new File(od);
    }

    java.util.Properties prefs() { java.util.Properties p = new java.util.Properties(); try (InputStream in = new FileInputStream(new File(home, "prefs.properties"))) { p.load(new InputStreamReader(in, "UTF-8")); } catch (Exception ignored) { } return p; }
    void savePref(String k, String v) { java.util.Properties p = prefs(); p.setProperty(k, v); try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(home, "prefs.properties")), "UTF-8")) { p.store(w, null); } catch (Exception ignored) { } }

    File res(String n) { File a = new File(appDir, n); if (a.exists()) return a; File b = new File(new File(appDir, "res"), n); return b; }

    File keyFile() { return new File(home, "poem-signing-key.json"); }
    Key key(boolean create) throws Exception {
        File k = keyFile();
        if (k.exists()) return Key.fromJson(new String(Files.readAllBytes(k.toPath()), "UTF-8"));
        if (!create) return null;
        Key n = Key.generate("PoemConverter");
        Files.write(k.toPath(), n.toJson().getBytes("UTF-8"));
        return n;
    }
    static String fp(byte[] c) { try { byte[] d = MessageDigest.getInstance("SHA-256").digest(c); StringBuilder b = new StringBuilder(); for (int i = 0; i < 6; i++) b.append(String.format("%02X", d[i])); return b.toString(); } catch (Exception e) { return "?"; } }

    void refresh() {
        try { Key k = key(false); keyL.setText(k == null ? "مفتاح التوقيع: هيتعمل لوحده أول تحويل (أو استورد مفتاح الموبايل)" : "مفتاح التوقيع جاهز — بصمته: " + fp(k.cert)); }
        catch (Exception e) { keyL.setText("ملف المفتاح بايظ: " + e.getMessage()); }
        dirL.setText(outDir == null ? "مااخترتش فولدر الحفظ" : "الحفظ في: " + outDir.getPath());
        model.fireTableDataChanged();
    }

    static String base(String n) { int i = n.lastIndexOf('.'); return i > 0 ? n.substring(0, i) : n; }
    static boolean isImg(String n) { String l = n.toLowerCase(); return l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".webp"); }

    void add(File[] fs) {
        List<File> imgs = new ArrayList<>(); List<Item> added = new ArrayList<>();
        for (File x : fs) {
            if (x.isDirectory()) { File[] k = x.listFiles(); if (k != null) add(k); continue; }
            if (isImg(x.getName())) { imgs.add(x); continue; }
            if (!x.getName().toLowerCase().endsWith(".html") && !x.getName().toLowerCase().endsWith(".htm")) continue;
            Item it = new Item(); it.html = x; it.name = base(x.getName()); items.add(it); added.add(it);
        }
        for (File im : imgs) for (Item it : items) if (base(it.html.getName()).equalsIgnoreCase(base(im.getName()))) it.image = im;
        if (imgs.size() == 1 && added.size() == 1 && added.get(0).image == null) added.get(0).image = imgs.get(0);
        refresh();
    }

    void show() {
        f.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        f.applyComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT);
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JLabel h = new JLabel("ملف القصيدة (HTML) + صورة + اسم ⇒ تطبيق أندرويد كامل (APK) وبرنامج ويندوز أصلي (EXE) — من غير بناء");
        h.setFont(h.getFont().deriveFont(Font.BOLD, 14f));
        root.add(h, BorderLayout.NORTH);

        JPanel mid = new JPanel(new BorderLayout(6, 6));
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton addB = new JButton("ضيف قصايد وصور…"), imgB = new JButton("صورة للمختار…"), rmB = new JButton("شيل المختار");
        bar.add(addB); bar.add(imgB); bar.add(rmB);
        mid.add(bar, BorderLayout.NORTH);
        table.setRowHeight(26);
        table.setFillsViewportHeight(true);
        mid.add(new JScrollPane(table), BorderLayout.CENTER);
        mid.add(new JLabel("تقدر تسحب الملفات هنا. الصورة اللي اسمها زي اسم ملف القصيدة بتبقى أيقونته. اضغط مرتين على الاسم لتغييره."), BorderLayout.SOUTH);
        root.add(mid, BorderLayout.CENTER);

        JPanel south = new JPanel(); south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
        JPanel r1 = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton dirB = new JButton("فولدر الحفظ…");
        r1.add(cbApk); r1.add(cbExe); r1.add(dirB); r1.add(dirL);
        JPanel r2 = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton kOut = new JButton("تصدير المفتاح…"), kIn = new JButton("استيراد مفتاح…");
        r2.add(keyL); r2.add(kOut); r2.add(kIn);
        JPanel r3 = new JPanel(new BorderLayout());
        go.setFont(go.getFont().deriveFont(Font.BOLD, 15f));
        r3.add(go, BorderLayout.CENTER);
        log.setEditable(false); log.setLineWrap(true); log.setWrapStyleWord(true);
        log.setComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT);
        south.add(r1); south.add(r2); south.add(r3); south.add(new JScrollPane(log));
        root.add(south, BorderLayout.SOUTH);
        f.setContentPane(root);
        f.applyComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT);

        addB.addActionListener(e -> { JFileChooser c = chooser(); c.setMultiSelectionEnabled(true); if (c.showOpenDialog(f) == JFileChooser.APPROVE_OPTION) { savePref("last", c.getCurrentDirectory().getPath()); add(c.getSelectedFiles()); } });
        imgB.addActionListener(e -> { int r = table.getSelectedRow(); if (r < 0) { msg("اختار قصيدة من الجدول الأول"); return; } JFileChooser c = chooser(); if (c.showOpenDialog(f) == JFileChooser.APPROVE_OPTION) { items.get(r).image = c.getSelectedFile(); refresh(); } });
        rmB.addActionListener(e -> { int[] rs = table.getSelectedRows(); for (int i = rs.length - 1; i >= 0; i--) items.remove(rs[i]); refresh(); });
        dirB.addActionListener(e -> { JFileChooser c = chooser(); c.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY); if (c.showOpenDialog(f) == JFileChooser.APPROVE_OPTION) { outDir = c.getSelectedFile(); savePref("out", outDir.getPath()); refresh(); } });
        kOut.addActionListener(e -> { try { Key k = key(true); JFileChooser c = chooser(); c.setSelectedFile(new File("poem-signing-key.json")); if (c.showSaveDialog(f) == JFileChooser.APPROVE_OPTION) { Files.write(c.getSelectedFile().toPath(), k.toJson().getBytes("UTF-8")); msg("اتصدّر المفتاح — احتفظ بيه في مكان آمن، وانقله للموبايل واعمله «استيراد»"); } refresh(); } catch (Exception x) { msg("ماتمّش: " + x.getMessage()); } });
        kIn.addActionListener(e -> { JFileChooser c = chooser(); if (c.showOpenDialog(f) == JFileChooser.APPROVE_OPTION) { try { Key k = Key.fromJson(new String(Files.readAllBytes(c.getSelectedFile().toPath()), "UTF-8")); Files.write(keyFile().toPath(), k.toJson().getBytes("UTF-8")); msg("اتستورد المفتاح — بصمته " + fp(k.cert)); } catch (Exception x) { msg("ماتمّش: " + x.getMessage()); } refresh(); } });
        go.addActionListener(e -> convert());
        root.setTransferHandler(new TransferHandler() {
            public boolean canImport(TransferSupport s) { return s.isDataFlavorSupported(java.awt.datatransfer.DataFlavor.javaFileListFlavor); }
            @SuppressWarnings("unchecked") public boolean importData(TransferSupport s) { try { List<File> l = (List<File>) s.getTransferable().getTransferData(java.awt.datatransfer.DataFlavor.javaFileListFlavor); add(l.toArray(new File[0])); return true; } catch (Exception x) { return false; } }
        });
        table.setTransferHandler(root.getTransferHandler());
        boolean hasReader = res("reader.exe").exists();
        if (!hasReader) { cbExe.setSelected(false); cbExe.setEnabled(false); cbExe.setText("EXE للكمبيوتر (مش متاح: reader.exe ناقص)"); }
        refresh();
        f.setSize(980, 700);
        f.setLocationRelativeTo(null);
        f.setVisible(true);
    }

    JFileChooser chooser() { String l = prefs().getProperty("last"); JFileChooser c = new JFileChooser(l != null ? new File(l) : null); c.setComponentOrientation(ComponentOrientation.RIGHT_TO_LEFT); return c; }
    void msg(String s) { JOptionPane.showMessageDialog(f, s); }
    void say(String s) { SwingUtilities.invokeLater(() -> { log.append(s + "\n"); log.setCaretPosition(log.getDocument().getLength()); }); }

    static BufferedImage square(BufferedImage b, int px) {
        int s = Math.min(b.getWidth(), b.getHeight());
        BufferedImage o = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = o.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(b, 0, 0, px, px, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, (b.getWidth() + s) / 2, (b.getHeight() + s) / 2, null);
        g.dispose();
        return o;
    }

    static byte[] png(File img, int px) throws Exception {
        BufferedImage b = ImageIO.read(img);
        if (b == null) throw new IllegalArgumentException("الصورة " + img.getName() + " مش مفهومة (استخدم PNG أو JPG)");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(square(b, px), "png", o);
        return o.toByteArray();
    }

    static byte[] ico(byte[] png256) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int[] h = {0, 0, 1, 0, 1, 0};
        for (int v : h) o.write(v);
        o.write(0); o.write(0); o.write(0); o.write(0); o.write(1); o.write(0); o.write(32); o.write(0);
        int n = png256.length; o.write(n); o.write(n >> 8); o.write(n >> 16); o.write(n >> 24);
        o.write(22); o.write(0); o.write(0); o.write(0);
        o.write(png256, 0, n);
        return o.toByteArray();
    }

    /** Same icons as the phone converter: adaptive (frame colour behind, whole picture in the middle) + the picture as is for old Android. */
    List<byte[][]> icons(File img) throws Exception {
        List<byte[][]> r = new ArrayList<>();
        byte[] raw = Files.readAllBytes(img.toPath());
        r.add(new byte[][]{Files.readAllBytes(res("icon-placeholder.png").toPath()), raw});
        BufferedImage src = ImageIO.read(img);
        if (src == null) return r;
        int sw = Math.max(1, Math.min(256, src.getWidth())), sh = Math.max(1, sw * src.getHeight() / Math.max(1, src.getWidth()));
        BufferedImage sm = new BufferedImage(sw, sh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g0 = sm.createGraphics(); g0.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR); g0.drawImage(src, 0, 0, sw, sh, null); g0.dispose();
        int edge = Convert.edgeColor(sm.getRGB(0, 0, sw, sh, null, 0, sw), sw, sh);
        int S = Convert.AD_SIZE, I = Convert.AD_INNER;
        float sc = Math.min(I / (float) src.getWidth(), I / (float) src.getHeight());
        int w = Math.round(src.getWidth() * sc), h = Math.round(src.getHeight() * sc);
        BufferedImage fg = new BufferedImage(S, S, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = fg.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, (S - w) / 2, (S - h) / 2, w, h, null);
        g.dispose();
        BufferedImage bg = new BufferedImage(S, S, BufferedImage.TYPE_INT_ARGB);
        Graphics2D gb = bg.createGraphics(); gb.setColor(new Color(edge, true)); gb.fillRect(0, 0, S, S); gb.dispose();
        ByteArrayOutputStream a = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
        ImageIO.write(fg, "png", a); ImageIO.write(bg, "png", b);
        r.add(new byte[][]{Files.readAllBytes(res("icon-fg-placeholder.png").toPath()), a.toByteArray()});
        r.add(new byte[][]{Files.readAllBytes(res("icon-bg-placeholder.png").toPath()), b.toByteArray()});
        return r;
    }

    static String safe(String n) { String s = n.replaceAll("[\\\\/:*?\"<>|]+", "_").trim(); return s.isEmpty() ? "poem" : s; }

    void convert() {
        if (items.isEmpty()) { msg("ضيف قصيدة الأول"); return; }
        if (outDir == null) { msg("اختار فولدر الحفظ الأول"); return; }
        boolean wa = cbApk.isSelected(), we = cbExe.isSelected() && cbExe.isEnabled();
        if (!wa && !we) { msg("اختار APK أو EXE"); return; }
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
        go.setEnabled(false);
        final List<Item> todo = new ArrayList<>(items);
        new Thread(() -> {
            int ok = 0;
            File tmpDir = new File(System.getProperty("java.io.tmpdir"), "poemconv-" + System.nanoTime());
            tmpDir.mkdirs();
            try {
                Key k = key(true);
                SwingUtilities.invokeLater(this::refresh);
                File tpl = res("template.apk");
                if (wa && !tpl.exists()) throw new FileNotFoundException("template.apk ناقص جنب البرنامج — ابني المحوّل تاني بـ build-windows.bat");
                for (int i = 0; i < todo.size(); i++) {
                    Item it = todo.get(i);
                    String name = it.name == null || it.name.trim().isEmpty() ? base(it.html.getName()) : it.name.trim();
                    String lb = (i + 1) + "/" + todo.size() + " — " + name;
                    File au = new File(tmpDir, "audio.bin"), un = new File(tmpDir, "unsigned.zip");
                    try {
                        say("بيقرا " + lb + "…");
                        HtmlPoem h;
                        try (InputStream in = new FileInputStream(it.html)) { h = HtmlPoem.read(in, au); }
                        say("   " + h.lines + " سطر، " + h.words + " كلمة، الصوت " + (h.audioBytes >> 20) + " MB");
                        if (wa) {
                            File out = new File(outDir, safe(name) + ".apk"), part = new File(outDir, safe(name) + ".apk.part");
                            List<byte[][]> icons = it.image != null ? icons(it.image) : null;
                            try (OutputStream o = new BufferedOutputStream(new FileOutputStream(part), 1 << 20)) {
                                if (!Convert.apk(tpl, icons, h, name, Convert.appId(h, it.html.getName()), k, un, o)) say("   (الأيقونة فضلت الافتراضية)");
                            }
                            Files.move(part.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            say("   ✓ " + out.getName());
                        }
                        if (we) {
                            File out = new File(outDir, safe(name) + ".exe"), part = new File(outDir, safe(name) + ".exe.part");
                            File rx = res("reader.exe"), rc = new File(tmpDir, "reader-copy.exe");
                            Files.copy(rx.toPath(), rc.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            byte[] icon = null;
                            if (it.image != null) {
                                icon = png(it.image, 256);
                                File icoF = new File(tmpDir, "icon.ico");
                                Files.write(icoF.toPath(), ico(icon));
                                try { Process pr = new ProcessBuilder(rx.getAbsolutePath(), "--set-icon", rc.getAbsolutePath(), icoF.getAbsolutePath()).start(); if (!pr.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) pr.destroy(); else if (pr.exitValue() != 0) say("   (أيقونة الملف فضلت الافتراضية — الشباك هيظهر بصورتك)"); }
                                catch (Exception x) { say("   (أيقونة الملف فضلت الافتراضية — الشباك هيظهر بصورتك)"); }
                            }
                            try (InputStream in = new FileInputStream(rc); OutputStream o = new BufferedOutputStream(new FileOutputStream(part), 1 << 20)) {
                                Convert.exe(in, h, name, icon, o);
                            }
                            Files.move(part.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            say("   ✓ " + out.getName());
                        }
                        ok++;
                    } catch (Throwable x) {
                        say("   ⚠️ " + it.html.getName() + ": " + x.getMessage());
                    } finally { au.delete(); un.delete(); }
                }
            } catch (Throwable x) { say("⚠️ " + x.getMessage()); }
            File[] left = tmpDir.listFiles(); if (left != null) for (File x : left) x.delete(); tmpDir.delete();
            final int okF = ok;
            SwingUtilities.invokeLater(() -> { go.setEnabled(true); say("خلص: " + okF + " من " + todo.size()); try { Desktop.getDesktop().open(outDir); } catch (Exception ignored) { } });
        }, "convert").start();
    }

    public static void main(String[] a) {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
        SwingUtilities.invokeLater(() -> new ConverterApp().show());
    }
}
