// قارئ القصيدة لويندوز (برنامج أصلي) — القصيدة والصوت ملزوقين في آخر الـ exe نفسه.
// مكتوب بـ C# 5 عشان يتبني بالـ csc اللي جاي مع ويندوز (من غير تنزيل أي حاجة).
using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("Poem Reader")]

namespace PoemReader
{
    static class Program
    {
        [STAThread]
        static int Main(string[] args)
        {
            if (args.Length == 3 && args[0] == "--set-icon") return IconTool.Set(args[1], args[2]);
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Poem p = null;
            try { p = Poem.Load(Application.ExecutablePath); }
            catch (Exception e) { MessageBox.Show("الملف ده مش فيه قصيدة.\n" + e.Message, "قارئ القصيدة"); return 1; }
            Application.Run(new ReaderForm(p));
            return 0;
        }
    }

    // ---------------------------------------------------------------- the icon of an exe (used by the converter)
    static class IconTool
    {
        [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)] static extern IntPtr BeginUpdateResource(string file, bool deleteExisting);
        [DllImport("kernel32.dll", SetLastError = true)] static extern bool UpdateResource(IntPtr h, IntPtr type, IntPtr name, ushort lang, byte[] data, uint size);
        [DllImport("kernel32.dll", SetLastError = true)] static extern bool EndUpdateResource(IntPtr h, bool discard);

        // icon file (.ico with one image) ⇒ RT_ICON 1 + RT_GROUP_ICON 32512 (the one csc writes)
        public static int Set(string exe, string ico)
        {
            try
            {
                byte[] f = File.ReadAllBytes(ico);
                if (f.Length < 22 || BitConverter.ToUInt16(f, 2) != 1) return 2;
                int size = BitConverter.ToInt32(f, 6 + 8), off = BitConverter.ToInt32(f, 6 + 12);
                byte[] img = new byte[size];
                Array.Copy(f, off, img, 0, size);
                byte[] grp = new byte[6 + 14];
                Array.Copy(f, 0, grp, 0, 6);
                Array.Copy(f, 6, grp, 6, 12);       // width..bytesInRes
                grp[18] = 1; grp[19] = 0;           // id = 1
                IntPtr h = BeginUpdateResource(exe, false);
                if (h == IntPtr.Zero) return 3;
                bool ok = UpdateResource(h, (IntPtr)3, (IntPtr)1, 0, img, (uint)img.Length)
                       && UpdateResource(h, (IntPtr)14, (IntPtr)32512, 0, grp, (uint)grp.Length);
                if (!EndUpdateResource(h, !ok)) return 4;
                return ok ? 0 : 5;
            }
            catch { return 6; }
        }
    }

    // ---------------------------------------------------------------- tiny JSON reader
    static class Json
    {
        public static object Parse(string s) { int p = 0; return Val(s, ref p); }
        static void Ws(string s, ref int p) { while (p < s.Length && char.IsWhiteSpace(s[p])) p++; }
        static object Val(string s, ref int p)
        {
            Ws(s, ref p);
            char c = s[p];
            if (c == '{')
            {
                var o = new Dictionary<string, object>(); p++; Ws(s, ref p);
                if (s[p] == '}') { p++; return o; }
                while (true) { Ws(s, ref p); string k = Str(s, ref p); Ws(s, ref p); p++; o[k] = Val(s, ref p); Ws(s, ref p); char d = s[p++]; if (d == '}') return o; }
            }
            if (c == '[')
            {
                var a = new List<object>(); p++; Ws(s, ref p);
                if (s[p] == ']') { p++; return a; }
                while (true) { a.Add(Val(s, ref p)); Ws(s, ref p); char d = s[p++]; if (d == ']') return a; }
            }
            if (c == '"') return Str(s, ref p);
            if (string.CompareOrdinal(s, p, "true", 0, 4) == 0) { p += 4; return true; }
            if (string.CompareOrdinal(s, p, "false", 0, 5) == 0) { p += 5; return false; }
            if (string.CompareOrdinal(s, p, "null", 0, 4) == 0) { p += 4; return null; }
            int st = p;
            while (p < s.Length && "+-0123456789.eE".IndexOf(s[p]) >= 0) p++;
            return double.Parse(s.Substring(st, p - st), System.Globalization.CultureInfo.InvariantCulture);
        }
        static string Str(string s, ref int p)
        {
            var b = new StringBuilder(); p++;
            while (true)
            {
                char c = s[p++];
                if (c == '"') return b.ToString();
                if (c == '\\')
                {
                    char e = s[p++];
                    if (e == 'n') b.Append('\n'); else if (e == 't') b.Append('\t'); else if (e == 'r') b.Append('\r');
                    else if (e == 'b') b.Append('\b'); else if (e == 'f') b.Append('\f');
                    else if (e == 'u') { b.Append((char)Convert.ToInt32(s.Substring(p, 4), 16)); p += 4; }
                    else b.Append(e);
                }
                else b.Append(c);
            }
        }
    }

    // ---------------------------------------------------------------- the poem (from the end of the exe)
    class Poem
    {
        public string Title = "", Name = "", Id = "", AudioPath;
        public bool Rtl = true;
        public List<string[]> Lines = new List<string[]>();   // null = gap
        public List<double> Starts = new List<double>();      // every word, in order
        public List<int> WLine = new List<int>();
        public Image Icon;

        public static Poem Load(string exe)
        {
            var p = new Poem();
            using (var f = new FileStream(exe, FileMode.Open, FileAccess.Read, FileShare.Read))
            {
                long len = f.Length;
                if (len < 16) throw new Exception("قصير");
                var br = new BinaryReader(f);
                f.Seek(len - 16, SeekOrigin.Begin);
                long start = br.ReadInt64();
                string magic = Encoding.ASCII.GetString(br.ReadBytes(8));
                if (magic != "POEMEXE1" || start <= 0 || start >= len) throw new Exception("مفيش قصيدة ملزوقة");
                f.Seek(start, SeekOrigin.Begin);
                string dJson = null, mime = "audio/mpeg";
                long audioAt = -1, audioLen = 0;
                while (f.Position < len - 16)
                {
                    int nl = br.ReadInt32();
                    string name = Encoding.UTF8.GetString(br.ReadBytes(nl));
                    long n = br.ReadInt64();
                    if (name == "audio.bin") { audioAt = f.Position; audioLen = n; f.Seek(n, SeekOrigin.Current); continue; }
                    byte[] d = br.ReadBytes((int)n);
                    if (name == "d.json") dJson = Encoding.UTF8.GetString(d);
                    else if (name == "audio.mime") mime = Encoding.UTF8.GetString(d).Trim();
                    else if (name == "name.txt") p.Name = Encoding.UTF8.GetString(d).Trim();
                    else if (name == "icon.png") { try { p.Icon = Image.FromStream(new MemoryStream(d)); } catch { } }
                }
                if (dJson == null) throw new Exception("بيانات القصيدة ناقصة");
                p.Id = Hash(dJson + "|" + audioLen);
                var D = (Dictionary<string, object>)Json.Parse(dJson);
                object t; if (D.TryGetValue("title", out t) && t != null) p.Title = t.ToString();
                object r; if (D.TryGetValue("rtl", out r) && r is bool) p.Rtl = (bool)r;
                foreach (object l in (List<object>)D["lines"])
                {
                    var ll = l as List<object>;
                    if (ll == null || ll.Count == 0) { p.Lines.Add(null); continue; }
                    var ws = new string[ll.Count];
                    for (int i = 0; i < ll.Count; i++)
                    {
                        var w = (List<object>)ll[i];
                        ws[i] = Convert.ToString(w[0]);
                        p.Starts.Add(w.Count > 1 && w[1] != null ? Convert.ToDouble(w[1]) : 0);
                        p.WLine.Add(p.Lines.Count);
                    }
                    p.Lines.Add(ws);
                }
                if (p.Name == "") p.Name = p.Title;
                // the audio ⇒ a file once (the player needs a file)
                if (audioAt > 0 && audioLen > 0)
                {
                    string ext = mime.Contains("mp4") || mime.Contains("m4a") || mime.Contains("aac") ? ".m4a" : mime.Contains("wav") ? ".wav" : mime.Contains("ogg") ? ".ogg" : mime.Contains("flac") ? ".flac" : ".mp3";
                    string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PoemReader", "audio");
                    Directory.CreateDirectory(dir);
                    p.AudioPath = Path.Combine(dir, p.Id + ext);
                    var fi = new FileInfo(p.AudioPath);
                    if (!fi.Exists || fi.Length != audioLen)
                    {
                        string tmp = p.AudioPath + ".part";
                        using (var o = new FileStream(tmp, FileMode.Create, FileAccess.Write))
                        {
                            f.Seek(audioAt, SeekOrigin.Begin);
                            byte[] buf = new byte[1 << 20]; long left = audioLen;
                            while (left > 0) { int k = f.Read(buf, 0, (int)Math.Min(buf.Length, left)); if (k <= 0) break; o.Write(buf, 0, k); left -= k; }
                        }
                        if (File.Exists(p.AudioPath)) File.Delete(p.AudioPath);
                        File.Move(tmp, p.AudioPath);
                    }
                }
            }
            return p;
        }

        static string Hash(string s)
        {
            using (var h = System.Security.Cryptography.SHA256.Create())
            {
                byte[] d = h.ComputeHash(Encoding.UTF8.GetBytes(s));
                var b = new StringBuilder();
                for (int i = 0; i < 8; i++) b.Append(d[i].ToString("x2"));
                return b.ToString();
            }
        }

        public int WordAt(double t)
        {
            int lo = 0, hi = Starts.Count - 1;
            if (hi < 0) return -1;
            while (lo < hi) { int m = (lo + hi + 1) >> 1; if (Starts[m] <= t) lo = m; else hi = m - 1; }
            return lo;
        }
    }

    // ---------------------------------------------------------------- settings (simple key=value file per poem)
    class Settings
    {
        readonly string path;
        readonly Dictionary<string, string> v = new Dictionary<string, string>();
        public Settings(string id)
        {
            string dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PoemReader");
            Directory.CreateDirectory(dir);
            path = Path.Combine(dir, id + ".ini");
            try { foreach (string l in File.ReadAllLines(path, Encoding.UTF8)) { int i = l.IndexOf('='); if (i > 0) v[l.Substring(0, i)] = l.Substring(i + 1); } } catch { }
        }
        public string Get(string k, string d) { string x; return v.TryGetValue(k, out x) ? x : d; }
        public double Num(string k, double d) { double x; return double.TryParse(Get(k, ""), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out x) ? x : d; }
        public void Set(string k, string val) { v[k] = val.Replace("\r", " ").Replace("\n", " "); }
        public void Set(string k, double val) { v[k] = val.ToString("R", System.Globalization.CultureInfo.InvariantCulture); }
        public void Save() { try { var b = new StringBuilder(); foreach (var kv in v) b.Append(kv.Key).Append('=').Append(kv.Value).Append("\r\n"); File.WriteAllText(path, b.ToString(), Encoding.UTF8); } catch { } }
    }

    class Theme
    {
        public string Name; public Color Bg, Card, Tx, Mu, Line, Word, Ac;
        public Theme(string n, string bg, string card, string tx, string mu, string line, string word, string ac)
        { Name = n; Bg = ColorTranslator.FromHtml(bg); Card = ColorTranslator.FromHtml(card); Tx = ColorTranslator.FromHtml(tx); Mu = ColorTranslator.FromHtml(mu); Line = ColorTranslator.FromHtml(line); Word = ColorTranslator.FromHtml(word); Ac = ColorTranslator.FromHtml(ac); }
        public static readonly Theme[] All = new Theme[] {
            new Theme("ليلي", "#000000", "#141416", "#ececec", "#8e8e93", "#1d2533", "#ffb347", "#3e91ff"),
            new Theme("عنبر", "#000000", "#141416", "#f1d6a3", "#8a7a5c", "#2a2010", "#ff8f5a", "#ffb454"),
            new Theme("كحلي", "#0b1220", "#121b2d", "#d5e1f5", "#7d8aa3", "#1c2b47", "#ffcf70", "#6ea8ff"),
            new Theme("نهاري", "#f6f6f6", "#ffffff", "#1b1b1b", "#8a8a8e", "#fff1a8", "#d35400", "#3e91ff"),
            new Theme("ورق قديم", "#efe6d2", "#f8f1e1", "#3f3324", "#8b7d66", "#f3d58a", "#c0392b", "#a8662b")
        };
    }

    // ---------------------------------------------------------------- the window
    class ReaderForm : Form
    {
        [DllImport("user32.dll")] static extern IntPtr SendMessage(IntPtr h, int msg, IntPtr w, IntPtr l);
        [DllImport("user32.dll")] static extern IntPtr SendMessage(IntPtr h, int msg, IntPtr w, ref Point l);
        const int WM_SETREDRAW = 0x0B, EM_GETSCROLLPOS = 0x4DD, EM_SETSCROLLPOS = 0x4DE;

        readonly Poem p;
        readonly Settings st;
        readonly System.Windows.Media.MediaPlayer player = new System.Windows.Media.MediaPlayer();
        readonly RichTextBox rtb = new RichTextBox();
        readonly Panel top = new Panel(), bottom = new Panel();
        readonly FlowLayoutPanel tools = new FlowLayoutPanel();
        readonly Label title = new Label(), time = new Label(), hint = new Label();
        readonly TrackBar seek = new TrackBar();
        readonly Button bPlay = new Button(), bBack = new Button(), bFwd = new Button(), bMinus = new Button(), bPlus = new Button(), bBm = new Button(), bBms = new Button(), bPrev = new Button(), bNext = new Button();
        readonly ComboBox cSpeed = new ComboBox(), cTheme = new ComboBox();
        readonly CheckBox cFollow = new CheckBox();
        readonly TextBox q = new TextBox();
        readonly Timer tick = new Timer();
        int[] wStart, wLen; string[] wNorm;
        int cur = -1, curLine = -1, found = -1;
        bool playing, opened, seeking, userScrolled;
        DateTime userScrollAt = DateTime.MinValue;
        double pendingSeek = -1;
        float fontSize;
        Theme th;
        static readonly double[] Speeds = { 0.75, 0.9, 1.0, 1.15, 1.25, 1.5, 1.75, 2.0 };

        public ReaderForm(Poem p)
        {
            this.p = p;
            st = new Settings(p.Id);
            Text = p.Name;
            if (p.Icon != null) { try { Icon = System.Drawing.Icon.FromHandle(new Bitmap(p.Icon, 64, 64).GetHicon()); } catch { } }
            RightToLeft = RightToLeft.Yes;
            RightToLeftLayout = true;
            Font = new Font("Segoe UI", 10f);
            Width = (int)st.Num("w", 900); Height = (int)st.Num("h", 760);
            StartPosition = FormStartPosition.CenterScreen;
            KeyPreview = true;
            fontSize = (float)st.Num("fs", 22);
            int ti = (int)st.Num("theme", 0); if (ti < 0 || ti >= Theme.All.Length) ti = 0;
            th = Theme.All[ti];

            title.Text = p.Title; title.Dock = DockStyle.Top; title.Height = 40; title.TextAlign = ContentAlignment.MiddleCenter; title.Font = new Font("Segoe UI", 15f, FontStyle.Bold);
            tools.Dock = DockStyle.Top; tools.Height = 44; tools.Padding = new Padding(6, 4, 6, 4); tools.WrapContents = false; tools.AutoScroll = true;
            Btn(bPlay, "▶ تشغيل", 96); Btn(bBack, "⟲ 10", 56); Btn(bFwd, "10 ⟳", 56);
            cSpeed.DropDownStyle = ComboBoxStyle.DropDownList; cSpeed.Width = 70; foreach (double s in Speeds) cSpeed.Items.Add("×" + s.ToString(System.Globalization.CultureInfo.InvariantCulture));
            int si = Array.IndexOf(Speeds, st.Num("speed", 1.0)); cSpeed.SelectedIndex = si < 0 ? 2 : si;
            cFollow.Text = "تتبّع"; cFollow.Checked = st.Get("follow", "1") == "1"; cFollow.AutoSize = true; cFollow.Margin = new Padding(8, 8, 8, 0);
            Btn(bMinus, "أ-", 40); Btn(bPlus, "أ+", 40);
            cTheme.DropDownStyle = ComboBoxStyle.DropDownList; cTheme.Width = 96; foreach (Theme t in Theme.All) cTheme.Items.Add(t.Name); cTheme.SelectedIndex = ti;
            q.Width = 150; q.Margin = new Padding(8, 7, 2, 0);
            Btn(bPrev, "▲", 32); Btn(bNext, "▼", 32); Btn(bBm, "احفظ الموضع", 100); Btn(bBms, "النقاط ▾", 80);
            tools.Controls.AddRange(new Control[] { bPlay, bBack, bFwd, cSpeed, cFollow, bMinus, bPlus, cTheme, q, bPrev, bNext, bBm, bBms });
            top.Dock = DockStyle.Top; top.Height = 84; top.Controls.Add(tools); top.Controls.Add(title);

            seek.Dock = DockStyle.Fill; seek.TickStyle = TickStyle.None; seek.Minimum = 0; seek.Maximum = 1000; seek.RightToLeftLayout = false; seek.RightToLeft = RightToLeft.No;
            time.Dock = DockStyle.Left; time.Width = 150; time.TextAlign = ContentAlignment.MiddleCenter; time.RightToLeft = RightToLeft.No;
            hint.Dock = DockStyle.Bottom; hint.Height = 18; hint.TextAlign = ContentAlignment.MiddleCenter; hint.Font = new Font("Segoe UI", 8.5f);
            hint.Text = "اضغط على أي كلمة = الصوت يروح لها · مسافة = تشغيل/إيقاف · الأسهم = 5 ثواني";
            bottom.Dock = DockStyle.Bottom; bottom.Height = 62; bottom.Padding = new Padding(10, 4, 10, 0);
            bottom.Controls.Add(seek); bottom.Controls.Add(time); bottom.Controls.Add(hint);

            rtb.Dock = DockStyle.Fill; rtb.ReadOnly = true; rtb.BorderStyle = BorderStyle.None; rtb.DetectUrls = false; rtb.HideSelection = true;
            rtb.RightToLeft = p.Rtl ? RightToLeft.Yes : RightToLeft.No; rtb.ScrollBars = RichTextBoxScrollBars.Vertical; rtb.Cursor = Cursors.Hand;
            rtb.ShortcutsEnabled = true; rtb.TabStop = false;
            Controls.Add(rtb); Controls.Add(bottom); Controls.Add(top);

            BuildText();
            ApplyTheme();

            bPlay.Click += delegate { Toggle(); };
            bBack.Click += delegate { SeekTo(Pos() - 10); };
            bFwd.Click += delegate { SeekTo(Pos() + 10); };
            cSpeed.SelectedIndexChanged += delegate { player.SpeedRatio = Speeds[cSpeed.SelectedIndex]; st.Set("speed", Speeds[cSpeed.SelectedIndex]); };
            cFollow.CheckedChanged += delegate { st.Set("follow", cFollow.Checked ? "1" : "0"); userScrolled = false; if (cFollow.Checked) Follow(true); };
            bMinus.Click += delegate { SetFont(fontSize - 2); };
            bPlus.Click += delegate { SetFont(fontSize + 2); };
            cTheme.SelectedIndexChanged += delegate { th = Theme.All[cTheme.SelectedIndex]; st.Set("theme", cTheme.SelectedIndex); ApplyTheme(); };
            q.KeyDown += delegate (object s, KeyEventArgs e) { if (e.KeyCode == Keys.Enter) { Find(e.Shift ? -1 : 1); e.SuppressKeyPress = true; } };
            bNext.Click += delegate { Find(1); };
            bPrev.Click += delegate { Find(-1); };
            bBm.Click += delegate { SaveBm(); };
            bBms.Click += delegate { ShowBms(); };
            rtb.MouseUp += OnTextClick;
            rtb.VScroll += delegate { if (!autoScrolling) { userScrolled = true; userScrollAt = DateTime.Now; } };
            rtb.MouseWheel += delegate { userScrolled = true; userScrollAt = DateTime.Now; };
            seek.Scroll += delegate { if (Dur() > 0) SeekTo(seek.Value / 1000.0 * Dur()); };
            KeyDown += OnKey;
            FormClosing += delegate { SavePos(); st.Set("w", Width); st.Set("h", Height); st.Set("fs", fontSize); st.Save(); try { player.Close(); } catch { } };

            player.MediaOpened += delegate { opened = true; player.SpeedRatio = Speeds[cSpeed.SelectedIndex]; if (pendingSeek >= 0) { player.Position = TimeSpan.FromSeconds(pendingSeek); pendingSeek = -1; } };
            player.MediaEnded += delegate { playing = false; player.Pause(); UpdatePlay(); };
            player.MediaFailed += delegate (object s, System.Windows.Media.ExceptionEventArgs e) { MessageBox.Show(this, "الصوت ماشتغلش على الجهاز ده: " + e.ErrorException.Message, p.Name); };
            if (p.AudioPath != null) { player.Open(new Uri(p.AudioPath)); }
            double sv = st.Num("pos", -1);
            if (sv > 0) { pendingSeek = sv; MarkWord(p.WordAt(sv)); }
            tick.Interval = 40; tick.Tick += delegate { OnTick(); }; tick.Start();
            UpdatePlay();
            Shown += delegate { Follow(true); };
        }

        bool autoScrolling;

        void Btn(Button b, string s, int w) { b.Text = s; b.Width = w; b.Height = 32; b.FlatStyle = FlatStyle.Flat; b.FlatAppearance.BorderSize = 1; b.Margin = new Padding(3, 2, 3, 2); b.Cursor = Cursors.Hand; }

        void BuildText()
        {
            var sb = new StringBuilder();
            var ws = new List<int>(); var wl = new List<int>(); var wn = new List<string>();
            for (int i = 0; i < p.Lines.Count; i++)
            {
                if (i > 0) sb.Append('\n');
                string[] l = p.Lines[i];
                if (l == null) continue;
                for (int k = 0; k < l.Length; k++)
                {
                    if (k > 0) sb.Append(' ');
                    ws.Add(sb.Length); wl.Add(l[k].Length); wn.Add(Norm(l[k]));
                    sb.Append(l[k]);
                }
            }
            wStart = ws.ToArray(); wLen = wl.ToArray(); wNorm = wn.ToArray();
            rtb.Text = sb.ToString();
            rtb.Font = new Font(PickFont(), fontSize);
            rtb.SelectAll(); rtb.SelectionAlignment = HorizontalAlignment.Center;
            rtb.Select(0, 0);
        }

        static string PickFont()
        {
            foreach (string n in new string[] { "Traditional Arabic", "Sakkal Majalla", "Arabic Typesetting", "Segoe UI" })
                foreach (FontFamily f in FontFamily.Families) if (f.Name == n) return n;
            return "Segoe UI";
        }

        static string Norm(string s)
        {
            var b = new StringBuilder();
            foreach (char c in s)
            {
                if ((c >= 'ً' && c <= 'ٟ') || c == 'ٰ' || c == 'ـ') continue;
                char x = c;
                if (x == 'أ' || x == 'إ' || x == 'آ' || x == 'ٱ') x = 'ا'; else if (x == 'ى') x = 'ي'; else if (x == 'ة') x = 'ه';
                if (char.IsLetterOrDigit(x)) b.Append(char.ToLowerInvariant(x));
            }
            return b.ToString();
        }

        void SetFont(float s)
        {
            fontSize = Math.Max(10, Math.Min(60, s));
            Redraw(delegate { rtb.SelectAll(); rtb.SelectionFont = new Font(rtb.Font.FontFamily, fontSize); rtb.Select(0, 0); }, false);
            Follow(true);
        }

        void ApplyTheme()
        {
            BackColor = th.Bg; ForeColor = th.Tx;
            foreach (Control c in new Control[] { top, tools, bottom, title, time, hint, cFollow }) { c.BackColor = th.Bg; c.ForeColor = c == hint ? th.Mu : th.Tx; }
            title.ForeColor = th.Ac;
            foreach (Button b in new Button[] { bPlay, bBack, bFwd, bMinus, bPlus, bBm, bBms, bPrev, bNext })
            { b.BackColor = th.Card; b.ForeColor = th.Ac; b.FlatAppearance.BorderColor = Mix(th.Tx, th.Bg, 0.8); }
            foreach (Control c in new Control[] { cSpeed, cTheme, q }) { c.BackColor = th.Card; c.ForeColor = th.Tx; }
            rtb.BackColor = th.Bg;
            Redraw(delegate { rtb.SelectAll(); rtb.SelectionColor = th.Tx; rtb.SelectionBackColor = th.Bg; }, true);
            int c0 = cur, l0 = curLine; cur = -1; curLine = -1; MarkWord(c0 >= 0 ? c0 : -1); if (c0 < 0 && l0 >= 0) curLine = -1;
        }

        static Color Mix(Color a, Color b, double t) { return Color.FromArgb((int)(a.R * (1 - t) + b.R * t), (int)(a.G * (1 - t) + b.G * t), (int)(a.B * (1 - t) + b.B * t)); }

        delegate void Act();

        // changes to colours without flicker and without moving the view
        void Redraw(Act a, bool keepScroll)
        {
            Point sp = new Point();
            SendMessage(rtb.Handle, EM_GETSCROLLPOS, IntPtr.Zero, ref sp);
            SendMessage(rtb.Handle, WM_SETREDRAW, IntPtr.Zero, IntPtr.Zero);
            autoScrolling = true;
            try { a(); rtb.Select(0, 0); }
            finally
            {
                SendMessage(rtb.Handle, EM_SETSCROLLPOS, IntPtr.Zero, ref sp);
                autoScrolling = false;
                SendMessage(rtb.Handle, WM_SETREDRAW, (IntPtr)1, IntPtr.Zero);
                rtb.Invalidate();
            }
        }

        int LineStart(int line) { for (int i = 0; i < p.WLine.Count; i++) if (p.WLine[i] == line) return i; return -1; }
        int LineEnd(int line) { int e = -1; for (int i = 0; i < p.WLine.Count; i++) { if (p.WLine[i] == line) e = i; else if (e >= 0) break; } return e; }

        void PaintLine(int line, bool on)
        {
            int a = LineStart(line), b = LineEnd(line);
            if (a < 0) return;
            rtb.Select(wStart[a], wStart[b] + wLen[b] - wStart[a]);
            rtb.SelectionBackColor = on ? th.Line : th.Bg;
            rtb.SelectionColor = th.Tx;
        }

        void MarkWord(int w)
        {
            if (w == cur) return;
            int nl = w >= 0 ? p.WLine[w] : -1;
            int prev = cur;
            Redraw(delegate
            {
                if (curLine >= 0 && curLine != nl) PaintLine(curLine, false);
                if (nl >= 0 && nl != curLine) PaintLine(nl, true);
                if (prev >= 0 && prev < wStart.Length && p.WLine[prev] == nl) { rtb.Select(wStart[prev], wLen[prev]); rtb.SelectionColor = th.Tx; }
                if (w >= 0) { rtb.Select(wStart[w], wLen[w]); rtb.SelectionColor = th.Word; rtb.SelectionBackColor = th.Line; }
                if (found >= 0 && found != w) { rtb.Select(wStart[found], wLen[found]); rtb.SelectionBackColor = Mix(th.Ac, th.Bg, 0.55); }
            }, true);
            cur = w; curLine = nl;
            Follow(false);
        }

        void Follow(bool force)
        {
            if (cur < 0 || !cFollow.Checked) return;
            if (userScrolled && !force) { if ((DateTime.Now - userScrollAt).TotalSeconds < 4) return; userScrolled = false; }
            Point pos = rtb.GetPositionFromCharIndex(wStart[cur]);
            int h = rtb.ClientSize.Height;
            if (!force && pos.Y > h * 0.18 && pos.Y < h * 0.62) return;
            Point sp = new Point();
            SendMessage(rtb.Handle, EM_GETSCROLLPOS, IntPtr.Zero, ref sp);
            sp.Y = Math.Max(0, sp.Y + pos.Y - h / 3);
            autoScrolling = true;
            SendMessage(rtb.Handle, EM_SETSCROLLPOS, IntPtr.Zero, ref sp);
            autoScrolling = false;
        }

        double Pos() { return opened ? player.Position.TotalSeconds : (pendingSeek >= 0 ? pendingSeek : 0); }
        double Dur() { return opened && player.NaturalDuration.HasTimeSpan ? player.NaturalDuration.TimeSpan.TotalSeconds : 0; }

        void SeekTo(double t)
        {
            double d = Dur();
            t = Math.Max(0, d > 0 ? Math.Min(d - 0.05, t) : t);
            if (opened) player.Position = TimeSpan.FromSeconds(t); else pendingSeek = t;
            userScrolled = false;
            MarkWord(p.WordAt(t));
            Follow(true);
        }

        void Toggle()
        {
            if (p.AudioPath == null) return;
            if (playing) { player.Pause(); playing = false; SavePos(); }
            else { player.Play(); playing = true; }
            UpdatePlay();
        }

        void UpdatePlay() { bPlay.Text = playing ? "❚❚ إيقاف" : "▶ تشغيل"; }

        static string Fm(double s) { if (s < 0) s = 0; int t = (int)s; return t >= 3600 ? string.Format("{0}:{1:00}:{2:00}", t / 3600, t / 60 % 60, t % 60) : string.Format("{0}:{1:00}", t / 60, t % 60); }

        void OnTick()
        {
            double t = Pos(), d = Dur();
            time.Text = Fm(t) + " / " + Fm(d);
            if (d > 0 && !seeking) { int v = (int)(t / d * 1000); if (v >= 0 && v <= 1000 && v != seek.Value) seek.Value = v; }
            if (playing && p.Starts.Count > 0) { int w = p.WordAt(t); if (w != cur) MarkWord(w); }
        }

        void OnTextClick(object s, MouseEventArgs e)
        {
            if (e.Button != MouseButtons.Left || rtb.SelectionLength > 0) return;
            int i = rtb.GetCharIndexFromPosition(e.Location);
            int w = Array.BinarySearch(wStart, i);
            if (w < 0) w = ~w - 1;
            if (w < 0 || w >= wStart.Length || i > wStart[w] + wLen[w]) return;
            SeekTo(p.Starts[w]);
            if (!playing) Toggle();
        }

        void OnKey(object s, KeyEventArgs e)
        {
            if (q.Focused) return;
            if (e.KeyCode == Keys.Space) { Toggle(); e.Handled = true; e.SuppressKeyPress = true; }
            else if (e.KeyCode == Keys.Left) { SeekTo(Pos() + (p.Rtl ? 5 : -5)); e.Handled = true; }
            else if (e.KeyCode == Keys.Right) { SeekTo(Pos() + (p.Rtl ? -5 : 5)); e.Handled = true; }
        }

        void Find(int dir)
        {
            string[] qs = q.Text.Trim().Split(new char[] { ' ' }, StringSplitOptions.RemoveEmptyEntries);
            if (qs.Length == 0) return;
            for (int i = 0; i < qs.Length; i++) qs[i] = Norm(qs[i]);
            int n = wNorm.Length, from = found >= 0 ? found : (cur >= 0 ? cur : -1);
            for (int step = 1; step <= n; step++)
            {
                int i = ((from + dir * step) % n + n) % n;
                bool ok = true;
                for (int k = 0; k < qs.Length && ok; k++) ok = i + k < n && (k == qs.Length - 1 ? wNorm[i + k].StartsWith(qs[k]) : wNorm[i + k] == qs[k]);
                if (!ok) continue;
                int old = found; found = i;
                Redraw(delegate
                {
                    if (old >= 0) { rtb.Select(wStart[old], wLen[old]); rtb.SelectionBackColor = p.WLine[old] == curLine ? th.Line : th.Bg; }
                    rtb.Select(wStart[i], wLen[i]); rtb.SelectionBackColor = Mix(th.Ac, th.Bg, 0.55);
                }, true);
                Point pos = rtb.GetPositionFromCharIndex(wStart[i]);
                Point sp = new Point(); SendMessage(rtb.Handle, EM_GETSCROLLPOS, IntPtr.Zero, ref sp);
                sp.Y = Math.Max(0, sp.Y + pos.Y - rtb.ClientSize.Height / 3);
                autoScrolling = true; SendMessage(rtb.Handle, EM_SETSCROLLPOS, IntPtr.Zero, ref sp); autoScrolling = false;
                userScrolled = true; userScrollAt = DateTime.Now;
                return;
            }
            System.Media.SystemSounds.Beep.Play();
        }

        void SavePos() { if (Pos() > 0) st.Set("pos", Pos()); st.Save(); }

        // bookmarks: "t|text" separated by \u001f
        List<string[]> Bms()
        {
            var r = new List<string[]>();
            foreach (string x in st.Get("bm", "").Split('\u001f')) { int i = x.IndexOf('|'); if (i > 0) r.Add(new string[] { x.Substring(0, i), x.Substring(i + 1) }); }
            return r;
        }

        void SaveBm()
        {
            double t = Pos();
            int w = p.WordAt(t);
            string sn = "";
            if (w >= 0) { string[] l = p.Lines[p.WLine[w]]; sn = string.Join(" ", l, 0, Math.Min(6, l.Length)); }
            var all = Bms();
            all.Add(new string[] { t.ToString("R", System.Globalization.CultureInfo.InvariantCulture), sn });
            var b = new StringBuilder();
            foreach (string[] x in all) { if (b.Length > 0) b.Append('\u001f'); b.Append(x[0]).Append('|').Append(x[1].Replace("\u001f", " ")); }
            st.Set("bm", b.ToString()); st.Save();
            bBm.Text = "✓ اتحفظ";
            var tm = new Timer(); tm.Interval = 1200; tm.Tick += delegate { bBm.Text = "احفظ الموضع"; tm.Stop(); tm.Dispose(); }; tm.Start();
        }

        void ShowBms()
        {
            var m = new ContextMenuStrip(); m.RightToLeft = RightToLeft.Yes;
            var all = Bms();
            if (all.Count == 0) m.Items.Add("مفيش نقاط محفوظة").Enabled = false;
            for (int i = 0; i < all.Count; i++)
            {
                string[] x = all[i];
                double t; double.TryParse(x[0], System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out t);
                var it = new ToolStripMenuItem(Fm(t) + " · " + x[1]);
                double tt = t;
                it.Click += delegate { SeekTo(tt); };
                m.Items.Add(it);
            }
            if (all.Count > 0)
            {
                m.Items.Add(new ToolStripSeparator());
                var clr = new ToolStripMenuItem("مسح كل النقاط");
                clr.Click += delegate { st.Set("bm", ""); st.Save(); };
                m.Items.Add(clr);
            }
            m.Show(bBms, new Point(0, bBms.Height));
        }
    }
}
