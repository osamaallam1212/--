import React, { useRef, useCallback, useEffect, useState } from 'react';
import { View, StatusBar, StyleSheet, Platform } from 'react-native';
import { WebView } from 'react-native-webview';
import * as FS from 'expo-file-system/legacy';
import { File, Paths } from 'expo-file-system';
import * as Sharing from 'expo-sharing';
import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { initWhisper } from 'whisper.rn';
import { requireOptionalNativeModule } from 'expo-modules-core';
import APP_HTML from './src/appHtml';
import BRIDGE_JS from './src/bridge';

const HF = 'https://huggingface.co/ggerganov/whisper.cpp/resolve/main/';
const MODEL_FILES = {
  'Xenova/whisper-tiny.en': 'ggml-tiny.en.bin',
  'Xenova/whisper-tiny': 'ggml-tiny.bin',
  'tiny-q5': 'ggml-tiny-q5_1.bin', // «أسرع جداً»: بيحدد مكان الأبيات بس
  'Xenova/whisper-base.en': 'ggml-base.en.bin',
  'Xenova/whisper-base': 'ggml-base.bin',
  'Xenova/whisper-small.en': 'ggml-small.en.bin',
  'Xenova/whisper-small': 'ggml-small.bin',
  'Xenova/whisper-large-v3-turbo': 'ggml-large-v3-turbo-q5_0.bin',
};

const contexts = {};   // modelId -> whisper context
const saves = {};      // sid -> حالة الحفظ الجاري
let busy = Promise.resolve(); // نشغّل تفريغ واحد في كل مرة

async function ensureModel(modelId, onP) {
  const f = MODEL_FILES[modelId];
  if (!f) throw new Error('نموذج غير معروف: ' + modelId);
  const dir = FS.documentDirectory + 'models/';
  try { await FS.makeDirectoryAsync(dir, { intermediates: true }); } catch (e) {}
  const uri = dir + f;
  const info = await FS.getInfoAsync(uri);
  if (info.exists && info.size > 1e6) return uri;
  const dl = FS.createDownloadResumable(HF + f, uri + '.part', {}, p => {
    if (p.totalBytesExpectedToWrite > 0) onP && onP(p.totalBytesWritten / p.totalBytesExpectedToWrite);
  });
  const r = await dl.downloadAsync();
  if (!r || r.status !== 200) throw new Error('فشل تنزيل النموذج (' + (r && r.status) + ')');
  await FS.moveAsync({ from: uri + '.part', to: uri });
  return uri;
}

async function getCtx(modelId, onP, npu) {
  if (contexts[modelId]) return contexts[modelId];
  const uri = await ensureModel(modelId, onP);
  // 5.4.0 «وضع NPU»: نطلب تسريع GPU صراحةً. whisper.rn على أندرويد بيرجّع gpu=false مع السبب لو مش متاح،
  // فالموديل بيشتغل على المعالج العادي زي ما هو (من غير ما يقع)
  contexts[modelId] = npu ? await initWhisper({ filePath: uri, useGpu: true }) : await initWhisper({ filePath: uri });
  return contexts[modelId];
}
const ctxAccel = c => ({ gpu: !!(c && c.gpu), reasonNoGPU: String((c && c.reasonNoGPU) || '') });

/* ══ 5.4.0 «وضع NPU»: محرك الكلام اللي في النظام + MMS على NNAPI ══ */
let npuOn = false;
let setNpu = () => {};
async function modelPath(modelId) {
  const f = MODEL_FILES[modelId]; if (!f) return null;
  const uri = FS.documentDirectory + 'models/' + f, info = await FS.getInfoAsync(uri);
  return info.exists && info.size > 1e6 ? uri : null;
}
// Whisper العادي على نفس الصوت (للمقارنة في «اختبار NPU») — بس لو الموديل متنزّل قبل كده (مابننزّلش حاجة)
async function whisperBench(m) {
  let id = m.modelId && MODEL_FILES[m.modelId] ? m.modelId : null;
  if (!id || !(await modelPath(id))) { id = null; for (const k of Object.keys(MODEL_FILES)) { if (await modelPath(k)) { id = k; break; } } }
  if (!id) return { skipped: 'مفيش موديل Whisper متنزّل على الموبايل' };
  const wav = noScheme(FS.cacheDirectory + 'npu_bench.wav');
  const sec = await AsNative.pcmToWav(m.raw, m.start, m.count, wav);
  const tl = Date.now(); const ctx = await getCtx(id); const loadMs = Date.now() - tl;
  const opts = { maxLen: 1, tokenTimestamps: true, maxThreads: Math.max(1, Math.min(8, m.threads | 0 || 6)) };
  if (m.language && m.language !== 'auto') opts.language = m.language;
  const t0 = Date.now(); const job = ctx.transcribe(wav, opts); const r = await job.promise; const ms = Date.now() - t0;
  try { await FS.deleteAsync('file://' + wav, { idempotent: true }); } catch (e) {}
  const text = (r.segments || []).map(x => x.text).join('').trim();
  return { modelId: id, ms, loadMs, sec, words: text ? text.split(/\s+/).length : 0, text: text.slice(0, 300), ...ctxAccel(ctx) };
}
// MMS على CPU وعلى NNAPI بنفس الصوت (لو الموديل متنزّل)
async function faBench(m) {
  if (!OnnxFa || !OnnxFa.loadEp) return { skipped: 'المحرّك الأصلي مش موجود' };
  const model = m.model === 'ar' ? 'ar' : 'mms', M = FA_MODELS[model], uri = M.dir + M.file; // 5.4.0: العربي ⇐ العربي الكبير، الإنجليزي ⇐ MMS
  if (!(await FS.getInfoAsync(uri)).exists || !(await FS.getInfoAsync(uri + '.ok')).exists) return { model, skipped: 'موديل ' + (model === 'ar' ? 'العربي الكبير' : 'MMS') + ' مش متنزّل (بيتنزّل أول مرة تستخدم «دقيقة» أو «الموديل فقط»)' };
  const b64 = await AsNative.pcmRead(m.raw, m.start, m.count);
  const out = { model };
  const path = noScheme(uri), threads = Math.max(1, m.threads | 0 || 4);
  if (m.unblockGpu && OnnxFa.gpuUnblock) { try { await OnnxFa.gpuUnblock(); } catch (e) {} }
  if (OnnxFa.gpuInfo) { try { out.gpuInfo = await OnnxFa.gpuInfo(); } catch (e) { out.gpuInfo = { error: String((e && e.message) || e) }; } }
  // 5.4.2: المعالج المركزي، ثم كرت الشاشة بدقة 32، ثم بدقة 16
  for (const ep of ['cpu', 'gpu', 'gpu16']) {
    try {
      const tl = Date.now();
      const io = ep === 'cpu' ? await OnnxFa.loadEp(path, threads, 'cpu') : await faGpu(path, model, threads, ep === 'gpu16');
      const loadMs = Date.now() - tl;
      if (ep !== 'cpu' && io.ep !== 'gpu') { out[ep] = { ok: false, error: io.epError || 'رجع إلى المعالج المركزي', loadMs }; try { await OnnxFa.unload(); } catch (e) {} continue; }
      if (ep === 'gpu16' && io.precision !== 'fp16') { out[ep] = { ok: false, error: io.fp16Error || 'هذا الكرت لا يدعم دقة 16', loadMs }; try { await OnnxFa.unload(); } catch (e) {} continue; }
      const t0 = Date.now(); const r = await withTimeout(OnnxFa.run(b64), 180000, 'وقت أطول من اللازم'); const ms = Date.now() - t0;
      const t1 = Date.now(); await withTimeout(OnnxFa.run(b64), 180000, 'وقت أطول من اللازم'); const ms2 = Date.now() - t1; // التانية: من غير تجهيز أول مرة
      const want = ep === 'cpu' ? 'cpu' : 'gpu';
      out[ep] = { ok: r.ep === want && !r.fp16Error, loadMs, ms, ms2, ep: r.ep || io.ep, epError: r.epError || io.epError || '', T: r.T, K: r.K, gpuName: io.gpuName || '', made: !!io.gpuMade };
      if (r.ep !== want) out[ep].error = r.epError || 'رجع إلى المعالج المركزي أثناء العمل';
      else if (r.fp16Error) out[ep].error = 'دقة 16 أعطت أرقاماً غير صالحة: ' + r.fp16Error;
      if (ep === 'cpu') out.ref = r.b64;
      else if (out.ref && r.b64) out[ep].agree = logitAgree(out.ref, r.b64, r.K);
    } catch (e) { out[ep] = { ok: false, error: String((e && e.message) || e) }; }
    try { await OnnxFa.unload(); } catch (e) {}
  }
  delete out.ref;
  return out;
}
// نسبة الإطارات اللي أعلى رمز فيها واحد بين CPU والمعالج التاني (مقياس سريع إن النتيجة نفسها)
function logitAgree(a64, b64v, K) {
  try {
    const fa = new Float32Array(b64ToBytes(a64).buffer), fb = new Float32Array(b64ToBytes(b64v).buffer);
    const T = Math.min(fa.length, fb.length) / K | 0; let same = 0;
    for (let t = 0; t < T; t++) { let ia = 0, ib = 0; for (let k = 1; k < K; k++) { if (fa[t * K + k] > fa[t * K + ia]) ia = k; if (fb[t * K + k] > fb[t * K + ib]) ib = k; } if (ia === ib) same++; }
    return T ? same / T : null;
  } catch (e) { return null; }
}

// وحدة الزمن: whisper.cpp بيرجّع t0/t1 بوحدات 10ms (يعني 1234 = 12.34 ثانية).
// النسخة القديمة كانت بتقسم على 1000 في المقاطع الطويلة ⇒ كل الأزمنة أصغر 10 مرات ⇒ التتبع بيجري بسرعة جنونية.
// نتأكد من الوحدة بطول الكلمة المعتاد (0.05–2 ثانية) وبإن آخر زمن ما يعدّيش مدة المقطع.
function toSeconds(segs, durSec) {
  let mx = 0; const ds = [];
  segs.forEach(s => { if (s.t1 > mx) mx = s.t1; const d = s.t1 - s.t0; if (d > 0) ds.push(d); });
  ds.sort((a, b) => a - b);
  const med = ds.length ? ds[ds.length >> 1] : 0;
  const fits = d => mx / d <= durSec * 1.1 + 1 && (!med || (med / d >= 0.03 && med / d <= 2.5));
  let div = 100;
  if (!fits(100)) div = [1000, 1, 10].find(fits) || 100;
  return segs.map(s => ({ text: s.text, t0: s.t0 / div, t1: s.t1 / div }));
}

let curStop = null; // 5.3.5: دالة إيقاف التفريغ الشغّال (whisper.rn بترجّع { stop, promise })
async function runAsr(m) {
  const ctx = await getCtx(m.modelId);
  const wavUri = FS.cacheDirectory + 'seg.wav';
  await FS.writeAsStringAsync(wavUri, m.b64, { encoding: FS.EncodingType.Base64 });
  const durSec = Math.max(1, (m.b64.length * 0.75 - 44) / 32000);
  const opts = { maxLen: 1, tokenTimestamps: true, maxThreads: Math.max(1, Math.min(8, m.threads | 0 || 6)) }; // من إعداد «أنوية المعالج» (الوضع الخفيف: 2)
  if (m.language && m.language !== 'auto') opts.language = m.language;
  if (m.hq) { opts.temperature = 0; opts.temperatureInc = 0.2; } // 5.3.5: من غير beam search (أسرع)؛ بس إعادة محاولة بحرارة أعلى لو الجملة فشلت
  const job = ctx.transcribe(wavUri, opts);
  curStop = job && job.stop ? job.stop : null;
  let r; try { r = await job.promise; } finally { curStop = null; }
  const segs = (r.segments || []).map(s => ({ text: s.text, t0: s.t0, t1: s.t1 }));
  return { segments: toSeconds(segs, durSec), aborted: !!(r && r.isAborted) };
}

/* ══ موديل المحاذاة الكبير (MMS-300M) — بيشتغل مباشرة على الموبايل (ONNX Runtime) ══
   حدود عشان التطبيق مايهنجش ولا يتقفل: 4 أنوية بس، بيت واحد في المرة، فحص الذاكرة قبل التحميل،
   والموديل بيتشال من الذاكرة أول ما المحاذاة تخلص. التنزيل بيكمّل لو النت قطع، وبيتأكد من بصمة الملف. */
let OnnxFa = null;
try { OnnxFa = requireOptionalNativeModule('OnnxFa'); } catch (e) { OnnxFa = null; }
// خدمات أصلية: الشغل في الخلفية بإشعار ثابت، التنزيل في Downloads، البطارية، حماية الصفحة
let AsNative = null;
try { AsNative = requireOptionalNativeModule('AsNative'); } catch (e) { AsNative = null; }
// الموديلات الكبيرة: mms (زي ما كان بالظبط) و ar = XLSR-53 عربي (jonatasgrosman) بصيغة ONNX int8 — نفس الحجم والمعمارية، Apache-2.0
const FA_MODELS = {
  mms: { url: 'https://huggingface.co/stxpan/mms-300m-fa-onnx-int8/resolve/main/', file: 'mms_300m_fa_int8.onnx', sha: '207154a4ba7f05e825c23455ea8df3fe3c98975773f9eddc41c421f1c003ff66', dir: FS.documentDirectory + 'models/mmsfa/', name: 'MMS' },
  ar: { url: 'https://huggingface.co/parseh/aligner-ar/resolve/main/', file: 'model.int8.onnx', sha: 'b9829586625dca46c28eaf6654c7e4d6956738eb3b128c77fcb3ef9df31e5b75', dir: FS.documentDirectory + 'models/arfa/', name: 'العربي' }
};
const sleep = ms => new Promise(r => setTimeout(r, ms));
const noScheme = u => { const p = u.replace(/^file:\/\//, ''); try { return decodeURIComponent(p); } catch (e) { return p; } }; // الأسماء العربي بتيجي مشفّرة (%D9…)
const BLANK_HTML = '<!DOCTYPE html><html><body style="margin:0;background:#0e1621"></body></html>';

async function faEnsure(onP, model) {
  const M = FA_MODELS[model] || FA_MODELS.mms, FA_URL = M.url, FA_FILE = M.file, FA_SHA = M.sha, FA_DIR = M.dir;
  try { await FS.makeDirectoryAsync(FA_DIR, { intermediates: true }); } catch (e) {}
  const vocabUri = FA_DIR + 'vocab.json', uri = FA_DIR + FA_FILE, okUri = uri + '.ok', part = uri + '.part';
  if (!(await FS.getInfoAsync(vocabUri)).exists) {
    const r = await FS.downloadAsync(FA_URL + 'vocab.json', vocabUri + '.part');
    if (!r || r.status !== 200) throw new Error('فشل تنزيل قاموس الموديل (' + (r && r.status) + ')');
    await FS.moveAsync({ from: vocabUri + '.part', to: vocabUri });
  }
  if ((await FS.getInfoAsync(uri)).exists && (await FS.getInfoAsync(okUri)).exists) return { uri, vocab: await FS.readAsStringAsync(vocabUri) };
  try { await FS.deleteAsync(part, { idempotent: true }); } catch (e) {}
  const cb = p => { if (p.totalBytesExpectedToWrite > 0) onP && onP(p.totalBytesWritten / p.totalBytesExpectedToWrite); };
  let dl = FS.createDownloadResumable(FA_URL + FA_FILE, part, {}, cb), r = null, lastErr = null;
  for (let attempt = 0; attempt < 6 && !r; attempt++) {
    try { r = attempt === 0 ? await dl.downloadAsync() : await dl.resumeAsync(); }
    catch (e) {
      lastErr = e; if (AsNative && AsNative.sleep) await AsNative.sleep(3000); else await sleep(3000);
      try { const sv = dl.savable(); dl = FS.createDownloadResumable(FA_URL + FA_FILE, part, {}, cb, sv.resumeData); } catch (e2) {}
    }
  }
  if (!r || (r.status && r.status !== 200 && r.status !== 206)) throw new Error('فشل تنزيل الموديل الكبير' + (lastErr ? ': ' + lastErr.message : r ? ' (' + r.status + ')' : ''));
  const h = await OnnxFa.sha256(noScheme(part));
  if (h !== FA_SHA) { try { await FS.deleteAsync(part, { idempotent: true }); } catch (e) {} throw new Error('ملف الموديل اتنزل ناقص أو بايظ — جرّب تاني'); }
  try { await FS.deleteAsync(uri, { idempotent: true }); } catch (e) {}
  await FS.moveAsync({ from: part, to: uri });
  await FS.writeAsStringAsync(okUri, FA_SHA);
  return { uri, vocab: await FS.readAsStringAsync(vocabUri) };
}
async function faLoad(onP, want, model, ep) {
  if (!OnnxFa) throw new Error('المحرّك الأصلي مش موجود في النسخة دي');
  const m = await OnnxFa.memInfo();
  const M = model === 'ar' ? 'ar' : 'mms';
  const f = await faEnsure(onP, M);
  const threads = Math.max(1, Math.min(m.cores || 8, want | 0 || 6)); // من إعداد «أنوية المعالج» (الوضع الخفيف: 2)
  const io = await faOpen(noScheme(f.uri), M, threads, ep);
  return { vocab: f.vocab, threads, inputs: io.inputs, outputs: io.outputs, ep: io.ep || 'cpu', epError: io.epError || '', npuError: io.npuError || '', gpuName: io.gpuName || '', gpuMade: !!io.gpuMade, precision: io.precision || '' };
}
/* 5.4.0: المعالج اللي يشغّل موديل المحاذاة
   'cpu' ⇒ نفس load القديمة بالظبط
   'gpu' ⇒ نسخة الـ GPU (ncnn + Vulkan) — بتتعمل مرة واحدة من نفس ملف ONNX جوه الموبايل؛ لو فشل ⇒ CPU والسبب في epError
   'nnapi>gpu' / 'nnapi>cpu' ⇒ الموديل كله على الـ NPU (NNAPI)؛ لو مايقدرش ⇒ الاختيار التاني (GPU أو CPU) والسبب في npuError */
async function faGpu(path, M, threads, fp16) {
  if (!OnnxFa.loadGpu || !OnnxFa.gpuPrepare) { const io = await OnnxFa.load(path, threads); return { ...io, ep: 'cpu', epError: 'محتاج بيلد جديد فيه الـ GPU' }; }
  let prep;
  try { prep = await OnnxFa.gpuPrepare(path, M); }
  catch (e) { const io = await OnnxFa.load(path, threads); return { ...io, ep: 'cpu', epError: 'GPU: ' + String((e && e.message) || e) }; }
  const io = await OnnxFa.loadGpu(prep.param, prep.bin, path, threads, !!fp16);
  return { ...io, gpuMade: !!prep.made };
}
async function faOpen(path, M, threads, ep) {
  if (ep === 'gpu' || ep === 'gpu16') return await faGpu(path, M, threads, ep === 'gpu16'); // 5.4.2: دقة 32 أو 16
  if (/^nnapi/.test(ep) && OnnxFa.loadEp) {
    let io;
    try { io = await OnnxFa.loadEp(path, threads, 'nnapi-strict'); } catch (e) { io = { ep: 'cpu', epError: String((e && e.message) || e) }; }
    if (io.ep === 'nnapi') return io;
    const npuError = io.epError || 'الـ NPU مابيدعمش الموديل ده بالكامل';
    if (ep === 'nnapi>gpu') return { ...(await faGpu(path, M, threads)), npuError };
    if (!io.inputs) io = await OnnxFa.load(path, threads);
    return { ...io, ep: 'cpu', npuError };
  }
  return await OnnxFa.load(path, threads);
}
const withTimeout = (p, ms, msg) => Promise.race([p, new Promise((_, rej) => setTimeout(() => rej(new Error(msg)), ms))]);

function b64ToBytes(b) {
  const bin = atob(b), n = bin.length, u = new Uint8Array(n);
  for (let i = 0; i < n; i++) u[i] = bin.charCodeAt(i);
  return u;
}
const safeName = n => (n || 'file.html').replace(/[\\/:*?"<>|]/g, '_');

// ── الملفات الكبيرة: نسخة من الملف في التطبيق ⇒ أندرويد يفكها لـ PCM ──
const srcs = {};
async function fileBegin(m) {
  const f = new File(Paths.cache, 'src_' + (m.key || 'x') + '.' + String(m.ext || 'bin').replace(/[^a-z0-9]/gi, ''));
  if (f.exists) f.delete();
  f.create();
  // فك الـ base64 والكتابة بيتعملوا في أندرويد نفسه (أسرع بكتير)؛ لو البيلد قديم نرجع للطريقة العادية
  const nat = !!(AsNative && AsNative.pcmAppend);
  srcs[m.sid] = nat ? { f, nat, path: noScheme(f.uri), first: true } : { f, h: f.open() };
  return true;
}
async function fileChunk(m) {
  const s = srcs[m.sid];
  if (s.nat) { await AsNative.pcmAppend(s.path, m.b64, s.first); s.first = false; }
  else s.h.writeBytes(b64ToBytes(m.b64));
  return true;
}
async function fileEnd(m) { const s = srcs[m.sid]; delete srcs[m.sid]; if (s.h) s.h.close(); return noScheme(s.f.uri); }
const pcmPath = key => noScheme(new File(Paths.cache, 'pcm_' + key + '.raw').uri);

const nameOf = u => { let d = u; try { d = decodeURIComponent(u); } catch (e) {} const id = d.indexOf('/document/') >= 0 ? d.slice(d.lastIndexOf('/document/') + 10) : d; const last = id.split('/').pop(); return last.indexOf(':') >= 0 && id.indexOf('/') < 0 ? last.slice(last.indexOf(':') + 1) : last; };
// 5.4.2: اختيار مجلد ملف الصوت (إذن دائم) ⇒ الملفات الناتجة تُحفظ بجانبه
async function pickDir() {
  const SAF = FS.StorageAccessFramework;
  if (!SAF) throw new Error('اختيار المجلد غير مدعوم هنا');
  const p = await SAF.requestDirectoryPermissionsAsync();
  return p && p.granted ? p.directoryUri : null;
}
// هل في المجلد (مباشرة) ملف بهذا الاسم؟ (المجلد اتسمح بيه قبل كده)
async function dirHas(m) {
  const SAF = FS.StorageAccessFramework;
  if (!SAF || !m.dir) return false;
  try { const kids = await SAF.readDirectoryAsync(m.dir); return kids.some(k => nameOf(k) === m.name); } catch (e) { return false; }
}
// 5.3.0: مجلد كامل من الموبايل (أندرويد بيسأل عن الإذن مرة) ⇒ كل الملفات اللي فيه وفي المجلدات اللي جواه
async function pickFolder() {
  const SAF = FS.StorageAccessFramework;
  if (!SAF) throw new Error('اختيار المجلد مش مدعوم هنا');
  const p = await SAF.requestDirectoryPermissionsAsync();
  if (!p || !p.granted) return null;
  const out = [];
  async function walk(uri, depth) {
    let kids = [];
    try { kids = await SAF.readDirectoryAsync(uri); } catch (e) { return false; }
    for (const k of kids) {
      if (out.length >= 2000) break;
      const name = nameOf(k);
      let info = null; try { info = await FS.getInfoAsync(k); } catch (e) {}
      if (info && info.isDirectory) { if (depth < 5) await walk(k, depth + 1); continue; }
      if (!/\.[A-Za-z0-9]{1,5}$/.test(name)) { if (depth < 5 && (await walk(k, depth + 1))) continue; }
      out.push({ uri: k, name, size: (info && info.size) || 0, dir: uri });
    }
    return true;
  }
  await walk(p.directoryUri, 0);
  return out;
}
async function readUri(m) {
  try { return await FS.readAsStringAsync(m.uri, { encoding: FS.EncodingType.Base64, position: m.pos, length: m.len }); }
  catch (e) { if (m.pos > 0) return ''; throw e; } // آخر الملف
}

async function saveStart(m) {
  const name = safeName(m.name);
  try {
    const f = new File(Paths.cache, name);
    if (f.exists) f.delete();
    f.create();
    saves[m.sid] = { mode: 'handle', name, f, h: f.open() };
  } catch (e) {
    saves[m.sid] = { mode: 'mem', name, parts: [] };
  }
  return true;
}
async function saveChunk(m) {
  const s = saves[m.sid];
  if (s.mode === 'handle') s.h.writeBytes(b64ToBytes(m.b64)); else s.parts.push(m.b64);
  return true;
}
async function saveEnd(m) {
  const s = saves[m.sid]; delete saves[m.sid];
  let uri;
  if (s.mode === 'handle') { s.h.close(); uri = s.f.uri; }
  else { uri = FS.cacheDirectory + s.name; await FS.writeAsStringAsync(uri, s.parts.join(''), { encoding: FS.EncodingType.Base64 }); }
  // التنزيل في فولدر التنزيلات مباشرة (Download/AudioStory)، ولو ده فشل لأي سبب نرجع لنافذة المشاركة
  // جنب الصوتية في مجلدها: لو ماينفعش بيرجع خطأ (والصفحة بتحفظه في التنزيلات بدل كده)، مش نافذة مشاركة
  if (m.doc) {
    if (!AsNative || !AsNative.saveToDocDir) throw new Error('محتاج بيلد جديد');
    return await AsNative.saveToDocDir(noScheme(uri), s.name, m.mime || 'text/html', String(m.doc));
  }
  if (AsNative) {
    try {
      if (m.dir && AsNative.saveToDownloadsIn) return await AsNative.saveToDownloadsIn(noScheme(uri), s.name, m.mime || 'text/html', String(m.dir));
      return await AsNative.saveToDownloads(noScheme(uri), s.name, m.mime || 'text/html');
    } catch (e) { var why = String(e && e.message || e); }
  }
  if (await Sharing.isAvailableAsync()) await Sharing.shareAsync(uri, { mimeType: m.mime || 'text/html', dialogTitle: s.name });
  return { where: null, shared: true, why: typeof why === 'string' ? why : (AsNative ? '' : 'الجزء الأصلي مش موجود في البيلد') };
}

export default function App() {
  const ref = useRef(null);
  const [, setNpuState] = useState(false); // 5.4.1: مابقاش بيغيّر الشكل
  setNpu = setNpuState;
  const [gen, setGen] = useState(0); // لو أندرويد قفل صفحة التطبيق غصب: نرجّعها من جديد (المشاريع محفوظة)
  // القناة المباشرة (AsBridge/evalJs): بتشتغل والتطبيق في الخلفية، عكس رسايل الـ WebView العادية
  // اللي أندرويد بيوقفها أول ما التطبيق يطلع من قدامك. الصفحة الحقيقية بتتحمّل بعد ما القناة تتركّب.
  const canDirect = !!(AsNative && AsNative.attachWeb && AsNative.evalJs);
  const [ready, setReady] = useState(!canDirect);
  const direct = useRef(false);
  const reply = useCallback(obj => {
    const code = 'window.__rnReply(' + JSON.stringify(obj) + ');true;';
    const viaView = () => { if (ref.current) ref.current.injectJavaScript(code); };
    if (direct.current) AsNative.evalJs(code).then(ok => { if (!ok) viaView(); }, viaView);
    else viaView();
  }, []);

  const handle = useCallback(data => {
    let m; try { m = JSON.parse(data); } catch (e) { return; }
    const done = (result) => reply({ id: m.id, result });
    const fail = (e) => reply({ id: m.id, error: String((e && e.message) || e) });
    if (m.type === 'ensure') {
      let last = 0;
      getCtx(m.modelId, p => { const now = Date.now(); if (now - last > 400) { last = now; reply({ type: 'progress', p }); } }, !!m.npu).then(c => done(m.npu ? ctxAccel(c) : true), fail);
    } else if (m.type === 'npuMode') {
      npuOn = !!m.on; setNpu(npuOn); done(true);
    } else if (m.type === 'npuInfo') {
      (async () => { if (!AsNative || !AsNative.npuInfo) throw new Error('محتاج بيلد جديد (5.4.0)'); return await AsNative.npuInfo(m.lang || 'ar'); })().then(done, fail);
    } else if (m.type === 'npuMic') {
      (async () => (AsNative && AsNative.npuEnsureMic ? await AsNative.npuEnsureMic() : false))().then(done, fail);
    } else if (m.type === 'npuDownload') {
      (async () => (AsNative && AsNative.npuDownload ? await AsNative.npuDownload(m.lang || 'ar') : false))().then(done, fail);
    } else if (m.type === 'npuRun') {
      // قطعة من التفريغ على محرك الكلام اللي في النظام (نفس طابور Whisper: حاجة واحدة في المرة)
      busy = busy.then(async () => {
        await activateKeepAwakeAsync('npu');
        try { if (!AsNative || !AsNative.npuRecognizeB64) throw new Error('محتاج بيلد جديد (5.4.0)');
          done(await AsNative.npuRecognizeB64(m.b64, m.lang || 'ar', m.timing !== false, Math.max(8, Math.min(120, m.chunkSec | 0 || 30)))); }
        catch (e) { reply({ id: m.id, error: String((e && e.message) || e), code: e && e.code ? String(e.code) : '' }); }
        finally { deactivateKeepAwake('npu'); }
      });
    } else if (m.type === 'npuFile') {
      busy = busy.then(async () => {
        await activateKeepAwakeAsync('npu');
        try { done(await AsNative.npuRecognizeFile(m.path, m.start || 0, m.count == null ? -1 : m.count, m.lang || 'ar', m.timing !== false, Math.max(8, Math.min(120, m.chunkSec | 0 || 30)))); }
        catch (e) { reply({ id: m.id, error: String((e && e.message) || e), code: e && e.code ? String(e.code) : '' }); }
        finally { deactivateKeepAwake('npu'); }
      });
    } else if (m.type === 'whisperBench') {
      busy = busy.then(async () => {
        await activateKeepAwakeAsync('bench');
        try { done(await whisperBench(m)); } catch (e) { fail(e); } finally { deactivateKeepAwake('bench'); }
      });
    } else if (m.type === 'faBench') {
      busy = busy.then(async () => {
        await activateKeepAwakeAsync('bench');
        try { done(await faBench(m)); } catch (e) { fail(e); } finally { deactivateKeepAwake('bench'); }
      });
    } else if (m.type === 'notify') {
      (async () => (AsNative && AsNative.notifyAlert ? await AsNative.notifyAlert(String(m.title || ''), String(m.text || '')) : false))().then(done, fail);
    } else if (m.type === 'copyText') {
      (async () => { if (!AsNative || !AsNative.copyText) return false; return await AsNative.copyText(String(m.text || '')); })().then(done, fail);
    } else if (m.type === 'abort') {
      try { if (curStop) Promise.resolve(curStop()).catch(() => {}); } catch (e) {}
      try { if (AsNative && AsNative.npuCancel) AsNative.npuCancel().catch(() => {}); } catch (e) {} // 5.4.0: محرك الكلام كمان
      done(true);
    } else if (m.type === 'run') {
      busy = busy.then(async () => {
        await activateKeepAwakeAsync('asr');
        try { done(await runAsr(m)); } catch (e) { fail(e); } finally { deactivateKeepAwake('asr'); }
      });
    } else if (m.type === 'saveStart') saveStart(m).then(done, fail);
    else if (m.type === 'saveChunk') saveChunk(m).then(done, fail);
    else if (m.type === 'saveEnd') saveEnd(m).then(done, fail);
    else if (m.type === 'pickFolder') pickFolder().then(done, fail);
    else if (m.type === 'pickDir') pickDir().then(done, fail);
    else if (m.type === 'dirHas') dirHas(m).then(done, fail);
    else if (m.type === 'readUri') readUri(m).then(done, fail);
    else if (m.type === 'fileBegin') fileBegin(m).then(done, fail);
    else if (m.type === 'fileChunk') fileChunk(m).then(done, fail);
    else if (m.type === 'fileEnd') fileEnd(m).then(done, fail);
    else if (m.type === 'pcmPath') Promise.resolve().then(() => pcmPath(m.key)).then(done, fail);
    else if (m.type === 'pcmPrepare') {
      (async () => { if (!AsNative || !AsNative.pcmPrepare) throw new Error('الجزء الأصلي مش موجود في البيلد');
        const r = await AsNative.pcmPrepare(m.src, m.out, Math.max(1, Math.min(8, m.threads | 0 || 6))); try { await AsNative.pcmDelete(m.src); } catch (e) {} return r; })().then(done, fail);
    } else if (m.type === 'pcmRead') AsNative.pcmRead(m.path, m.start, m.count).then(done, fail);
    else if (m.type === 'pcmEnergy') AsNative.pcmEnergy(m.path, m.mean, m.gain, m.f0, m.nf).then(done, fail);
    else if (m.type === 'pcmSize') AsNative.pcmSize(m.path).then(done, fail);
    else if (m.type === 'pcmDelete') AsNative.pcmDelete(m.path).then(done, fail);
    else if (m.type === 'bgStart') {
      (async () => { if (!AsNative) return false; await AsNative.bgStart(m.title || 'Audio Story', m.text || ''); return true; })().then(done, fail);
    } else if (m.type === 'bgUpdate') {
      (async () => { if (AsNative) await AsNative.bgUpdate(m.text || '', Math.max(-1, Math.min(100, m.pct | 0))); return true; })().then(done, fail);
    } else if (m.type === 'bgStop') {
      (async () => { if (AsNative) await AsNative.bgStop(); return true; })().then(done, fail);
    } else if (m.type === 'nap') {
      (async () => { if (AsNative) await AsNative.sleep(Math.max(0, Math.min(60000, m.ms | 0))); return true; })().then(done, fail);
    } else if (m.type === 'battery') {
      (async () => ({ supported: !!AsNative, ok: AsNative ? await AsNative.batteryOk() : true }))().then(done, fail);
    } else if (m.type === 'batteryAsk') {
      (async () => { if (AsNative) await AsNative.askBattery(); return true; })().then(done, fail);
    } else if (m.type === 'faInfo') {
      (async () => ({ native: !!OnnxFa, mem: OnnxFa ? await OnnxFa.memInfo() : null }))().then(done, fail);
    } else if (m.type === 'faLoad') {
      busy = busy.then(async () => {
        await activateKeepAwakeAsync('fa');
        let last = 0;
        try { done(await faLoad(p => { const now = Date.now(); if (now - last > 400) { last = now; reply({ type: 'progress', p }); } }, m.threads, m.model, m.ep)); }
        catch (e) { deactivateKeepAwake('fa'); fail(e); }
      });
    } else if (m.type === 'faRun') {
      busy = busy.then(async () => {
        try { done(await withTimeout(OnnxFa.run(m.b64), 120000, 'البيت أخد وقت أطول من اللازم')); } catch (e) { fail(e); }
      });
    } else if (m.type === 'faUnload') {
      busy = busy.then(async () => {
        try { if (OnnxFa) await OnnxFa.unload(); done(true); } catch (e) { fail(e); } finally { deactivateKeepAwake('fa'); }
      });
    }
  }, [reply]);
  const onMessage = useCallback(ev => handle(ev.nativeEvent.data), [handle]);
  useEffect(() => {
    if (!canDirect || !AsNative.addListener) return undefined;
    const sub = AsNative.addListener('onWebMsg', e => handle(e && e.data));
    return () => { try { sub.remove(); } catch (e) {} };
  }, [handle]);

  // زرار «إيقاف» في الإشعار ⇒ الصفحة توقف الشغل وتحفظ مكانها
  useEffect(() => {
    if (!AsNative || !AsNative.addListener) return undefined;
    const sub = AsNative.addListener('onBgStop', () => reply({ type: 'bgStop' }));
    const sub2 = AsNative.addListener('onPcmProgress', e => reply({ type: 'progress', p: e && e.p, t: e && e.t }));
    return () => { try { sub.remove(); sub2.remove(); } catch (e) {} };
  }, [reply]);

  // 5.4.1: وضع NPU بنفس شكل التطبيق العادي (شريط الحالة زي ما هو)
  return React.createElement(View, { style: styles.root },
    React.createElement(StatusBar, { barStyle: 'light-content', backgroundColor: '#0e1621' }),
    React.createElement(WebView, {
      key: 'web' + gen,
      ref,
      style: styles.web,
      source: { html: ready ? APP_HTML : BLANK_HTML, baseUrl: 'https://audio-story.local/' },
      originWhitelist: ['*'],
      javaScriptEnabled: true,
      domStorageEnabled: true,
      allowFileAccess: true,
      mediaPlaybackRequiresUserAction: false,
      allowsInlineMediaPlayback: true,
      mixedContentMode: 'always',
      setSupportMultipleWindows: false,
      overScrollMode: 'never', // 5.4.0: من غير توهج الحافة لما توصل لآخر الصفحة (إحساس تطبيق أصلي)
      mediaCapturePermissionGrantType: 'grant',
      injectedJavaScriptBeforeContentLoaded: BRIDGE_JS,
      onMessage,
      onLoadEnd: () => {
        if (!AsNative) return;
        if (!ready) AsNative.attachWeb().then(ok => { direct.current = !!ok; }, () => { direct.current = false; }).finally(() => setReady(true));
        else AsNative.pinWebViews().catch(() => {});
      },
      // أندرويد قفل محرّك الصفحة (ذاكرة) ⇒ بدل ما التطبيق يقع، نفتح الصفحة تاني والمشروع يكمّل من آخر نقطة اتحفظت
      onRenderProcessGone: () => { busy = Promise.resolve(); if (AsNative) AsNative.bgStop().catch(() => {}); direct.current = false; setReady(!canDirect); setGen(g => g + 1); },
    }));
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#0e1621', paddingTop: Platform.OS === 'android' ? StatusBar.currentHeight || 0 : 0 },
  web: { flex: 1, backgroundColor: '#0e1621' },
});
