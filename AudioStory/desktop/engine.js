// محرّك التفريغ الأصلي: يشغّل whisper-cli (whisper.cpp) كعملية منفصلة.
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn } = require('child_process');
const { execFile } = require('child_process');

const HF = 'https://huggingface.co/ggerganov/whisper.cpp/resolve/main/';
const MODEL_FILES = {
  'Xenova/whisper-tiny.en': 'ggml-tiny.en.bin',
  'Xenova/whisper-tiny': 'ggml-tiny.bin',
  'Xenova/whisper-base.en': 'ggml-base.en.bin',
  'Xenova/whisper-base': 'ggml-base.bin',
  'Xenova/whisper-small.en': 'ggml-small.en.bin',
  'Xenova/whisper-small': 'ggml-small.bin',
  'Xenova/whisper-large-v3-turbo': 'ggml-large-v3-turbo-q5_0.bin'
};
const UA = { 'User-Agent': 'audio-story-generator' };
// اسم إعداد DTW لكل نموذج (توقيت الكلمات بمحاذاة انتباه النموذج)
const DTW = {
  'ggml-tiny.en.bin': 'tiny.en', 'ggml-tiny.bin': 'tiny', 'ggml-base.en.bin': 'base.en', 'ggml-base.bin': 'base',
  'ggml-small.en.bin': 'small.en', 'ggml-small.bin': 'small', 'ggml-large-v3-turbo-q5_0.bin': 'large.v3.turbo'
};

function createEngine({ userData, resources, getGpu }) {
  const modelsDir = path.join(userData, 'models');
  const binRoots = { cpu: [path.join(resources, 'bin', 'cpu'), path.join(userData, 'bin', 'cpu')], gpu: [path.join(userData, 'bin', 'gpu')] };
  fs.mkdirSync(modelsDir, { recursive: true });

  function findExe(dir) {
    if (!fs.existsSync(dir)) return null;
    for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
      const p = path.join(dir, e.name);
      if (e.isDirectory()) { const r = findExe(p); if (r) return r; }
      else if (e.name.toLowerCase() === 'whisper-cli.exe') return p;
    }
    return null;
  }
  function locate(kind) { for (const d of binRoots[kind]) { const r = findExe(d); if (r) return r; } return null; }

  async function download(url, dest, onProg) {
    const res = await fetch(url, { headers: UA, redirect: 'follow' });
    if (!res.ok) throw new Error('HTTP ' + res.status + ' for ' + url);
    const total = +res.headers.get('content-length') || 0;
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    const part = dest + '.part', out = fs.createWriteStream(part);
    let got = 0;
    try {
      const reader = res.body.getReader();
      for (;;) {
        const { done, value } = await reader.read(); if (done) break;
        got += value.length;
        if (!out.write(Buffer.from(value))) await new Promise(r => out.once('drain', r));
        if (total && onProg) onProg(got / total);
      }
      await new Promise((r, j) => { out.end(); out.on('finish', r); out.on('error', j); });
      fs.renameSync(part, dest);
    } catch (e) { try { out.destroy(); fs.rmSync(part, { force: true }); } catch (_) {} throw e; }
  }
  function unzip(zip, dest) {
    return new Promise((res, rej) => execFile('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command',
      `Expand-Archive -Force -LiteralPath '${zip}' -DestinationPath '${dest}'`], { windowsHide: true }, e => e ? rej(e) : res()));
  }
  // آخر إصدارات whisper.cpp (v1.9.x) بطّلت تنشر ملفات ويندوز الجاهزة، فنبحث في الإصدارات الأخيرة
  // عن أول واحد فيه الملف، وإن لم نجد (أو GitHub رفض الطلب) نستخدم إصدار v1.8.2 المضمون.
  const PINNED = {
    cpu: 'https://github.com/ggml-org/whisper.cpp/releases/download/v1.8.2/whisper-bin-x64.zip',
    gpu: 'https://github.com/ggml-org/whisper.cpp/releases/download/v1.8.2/whisper-cublas-12.4.0-bin-x64.zip'
  };
  async function pickAsset(kind) {
    const re = kind === 'gpu' ? /^whisper-cublas-12.*-bin-x64\.zip$/i : /^whisper-bin-x64\.zip$/i;
    try {
      const res = await fetch('https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=30', { headers: { ...UA, Accept: 'application/vnd.github+json' } });
      const list = await res.json();
      if (Array.isArray(list)) for (const r of list) { const a = (r.assets || []).find(x => re.test(x.name)); if (a) return { url: a.browser_download_url, name: a.name }; }
    } catch (e) { console.warn('release lookup failed:', e.message); }
    return { url: PINNED[kind], name: PINNED[kind].split('/').pop() };
  }
  async function installBin(kind, onProg) {
    const a = await pickAsset(kind);
    const dest = binRoots[kind][binRoots[kind].length - 1], zip = path.join(userData, 'bin', a.name);
    await download(a.url, zip, onProg);
    fs.mkdirSync(dest, { recursive: true });
    await unzip(zip, dest); fs.rmSync(zip, { force: true });
    const exe = findExe(dest); if (!exe) throw new Error('whisper-cli.exe لم يظهر بعد فك الضغط');
    return exe;
  }

  async function ensureModel(modelId, onProg) {
    const f = MODEL_FILES[modelId]; if (!f) throw new Error('نموذج غير معروف: ' + modelId);
    const p = path.join(modelsDir, f);
    if (!fs.existsSync(p) || fs.statSync(p).size < 1e6) await download(HF + f, p, onProg);
    return p;
  }
  async function ensureCli(wantGpu, onProg) {
    if (wantGpu) {
      try { return { exe: locate('gpu') || await installBin('gpu', onProg), gpu: true }; }
      catch (e) { console.warn('GPU engine unavailable:', e.message); }
    }
    return { exe: locate('cpu') || await installBin('cpu', onProg), gpu: false };
  }

  function wavFromPcm(bytes) {
    const h = Buffer.alloc(44), n = bytes.length;
    h.write('RIFF', 0); h.writeUInt32LE(36 + n, 4); h.write('WAVEfmt ', 8); h.writeUInt32LE(16, 16);
    h.writeUInt16LE(1, 20); h.writeUInt16LE(1, 22); h.writeUInt32LE(16000, 24); h.writeUInt32LE(32000, 28);
    h.writeUInt16LE(2, 32); h.writeUInt16LE(16, 34); h.write('data', 36); h.writeUInt32LE(n, 40);
    return Buffer.concat([h, Buffer.from(bytes.buffer, bytes.byteOffset, n)]);
  }
  // يحوّل مخرجات JSON الخاصة بـ whisper-cli إلى مقاطع بالثواني.
  // لو فيه توقيت DTW للكلمات (t_dtw بوحدات 10ms) بنستخدمه لبداية الكلمة: أدق بكتير من توقيت النموذج العادي.
  function parseJson(txt) {
    const j = JSON.parse(txt.replace(/^\uFEFF/, ''));
    const segs = (j.transcription || []).map(s => {
      const t0 = (s.offsets ? s.offsets.from : 0) / 1000, t1 = (s.offsets ? s.offsets.to : 0) / 1000;
      let d = null;
      for (const tk of (s.tokens || [])) {
        const tx = String(tk.text || '').trim();
        if (!tx || /^\[_|^<\|/.test(tx)) continue;
        if (typeof tk.t_dtw === 'number' && tk.t_dtw >= 0) d = tk.t_dtw / 100;
        break;
      }
      return { text: s.text, t0, t1, d };
    });
    const withD = segs.filter(x => x.d != null).length;
    if (segs.length && withD >= segs.length * 0.6) {
      segs.forEach(x => { if (x.d != null && x.d >= x.t0 - 1.5 && x.d <= x.t1 + 1.5) x.t0 = x.d; });
      for (let i = 0; i < segs.length; i++) {
        const x = segs[i], nx = segs[i + 1];
        if (nx && nx.t0 > x.t0 && x.t1 > nx.t0) x.t1 = nx.t0;
        if (x.t1 < x.t0 + 0.05) x.t1 = x.t0 + 0.05;
      }
    }
    return segs.map(x => ({ text: x.text, t0: x.t0, t1: x.t1 }));
  }
  function run(exe, args, cwd) {
    return new Promise((res, rej) => {
      const p = spawn(exe, args, { cwd, windowsHide: true });
      let err = ''; p.stderr.on('data', d => { err += d; if (err.length > 20000) err = err.slice(-10000); });
      p.stdout.on('data', () => {});
      p.on('error', rej);
      p.on('close', code => code === 0 ? res() : rej(new Error('whisper-cli exit ' + code + '\n' + err.slice(-1500))));
    });
  }

  let dtwOk = true; // لو نسخة whisper-cli مش بتدعم DTW نوقف المحاولة ونرجع للطريقة العادية
  async function transcribe(bytes, { modelId, language }, onProg) {
    const model = await ensureModel(modelId, onProg);
    const threads = Math.max(4, Math.min(16, Math.floor(os.cpus().length * 0.75)));
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'asg-'));
    const wav = path.join(tmp, 'in.wav'), base = path.join(tmp, 'out');
    try {
      fs.writeFileSync(wav, wavFromPcm(bytes));
      const args = ['-m', model, '-f', wav, '-l', language || 'auto', '-ml', '1', '-sow', '-oj', '-of', base, '-t', String(threads), '-bs', '1', '-bo', '1', '-mc', '0', '-np'];
      const preset = DTW[MODEL_FILES[modelId]];
      let cli = await ensureCli(!!getGpu(), onProg);
      const once = async (a) => {
        try { fs.rmSync(base + '.json', { force: true }); } catch (_) {}
        try { await run(cli.exe, a, path.dirname(cli.exe)); }
        catch (e) {
          if (!cli.gpu) throw e;
          console.warn('GPU run failed, falling back to CPU:', e.message);
          cli = await ensureCli(false, onProg); await run(cli.exe, a, path.dirname(cli.exe));
        }
        return parseJson(fs.readFileSync(base + '.json', 'utf8'));
      };
      if (preset && dtwOk) {
        try { return { segments: await once(args.concat(['-ojf', '-dtw', preset, '-nfa'])) }; }
        catch (e) { dtwOk = false; console.warn('DTW timestamps unavailable, using normal timestamps:', e.message); }
      }
      return { segments: await once(args) };
    } finally { try { fs.rmSync(tmp, { recursive: true, force: true }); } catch (_) {} }
  }
  return { ensureModel, transcribe, parseJson, wavFromPcm, pickAsset, MODEL_FILES };
}
module.exports = { createEngine, MODEL_FILES };
