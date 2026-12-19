// يُحقن داخل الصفحة قبل التحميل: يعرّف window.sajelNative ويعترض تنزيل الملفات (blob:).
export default `(function(){
  if (window.sajelNative) return;
  var pend = {}, seq = 0, progCb = null;
  function send(type, payload){
    return new Promise(function(res, rej){
      var id = ++seq; pend[id] = { res: res, rej: rej };
      var msg = JSON.stringify(Object.assign({ id: id, type: type }, payload || {}));
      // القناة المباشرة (شغالة والتطبيق في الخلفية)، ولو مش موجودة: القناة العادية
      if (window.AsBridge && window.AsBridge.post) window.AsBridge.post(msg); else window.ReactNativeWebView.postMessage(msg);
    });
  }
  window.__rnReply = function(m){
    if (m.type === 'progress') { try { progCb && progCb(m.p, m.t); } catch (e) {} return; }
    if (m.type === 'bgStop') { try { window.__onBgStop && window.__onBgStop(); } catch (e) {} return; }
    var p = pend[m.id]; if (!p) return; delete pend[m.id];
    if (m.error) { var er = new Error(m.error); if (m.code) er.code = m.code; p.rej(er); } else p.res(m.result);
  };
  function b64(blob){
    return new Promise(function(res, rej){
      var r = new FileReader();
      r.onload = function(){ var u = r.result; res(u.slice(u.indexOf(',') + 1)); };
      r.onerror = function(){ rej(r.error); };
      r.readAsDataURL(blob);
    });
  }
  function wavBlob(bytes){
    var n = bytes.length, h = new DataView(new ArrayBuffer(44));
    function s(o, t){ for (var i = 0; i < t.length; i++) h.setUint8(o + i, t.charCodeAt(i)); }
    s(0,'RIFF'); h.setUint32(4, 36 + n, true); s(8,'WAVEfmt '); h.setUint32(16,16,true); h.setUint16(20,1,true); h.setUint16(22,1,true);
    h.setUint32(24,16000,true); h.setUint32(28,32000,true); h.setUint16(32,2,true); h.setUint16(34,16,true); s(36,'data'); h.setUint32(40,n,true);
    return new Blob([h.buffer, bytes], { type: 'audio/wav' });
  }
  window.sajelNative = {
    platform: 'android',
    getGpu: function(){ return false; },
    setGpu: function(){},
    ensureModel: function(modelId, cb, npu){
      progCb = cb;
      return send('ensure', { modelId: modelId, npu: !!npu }).then(function(r){ progCb = null; return r; }, function(e){ progCb = null; throw e; });
    },
    transcribe: function(bytes, o){
      return b64(wavBlob(bytes)).then(function(data){ return send('run', { b64: data, modelId: o.modelId, language: o.language, threads: o.threads, hq: !!o.hq }); });
    },
    abort: function(){ return send('abort'); }, // 5.3.5: قطع التفريغ الشغّال فوراً
    // 5.4.0 «وضع NPU»: محرك الكلام اللي في النظام (على الجهاز) + اختبار NPU
    npu: {
      setMode: function(on){ return send('npuMode', { on: !!on }); },
      info: function(lang){ return send('npuInfo', { lang: lang || 'ar' }); },
      mic: function(){ return send('npuMic'); },
      download: function(lang){ return send('npuDownload', { lang: lang || 'ar' }); },
      // bytes = PCM 16kHz mono int16 ⇒ { words: [{w, s, e, t}], text, wordTiming, accepted, ... }
      transcribe: function(bytes, o){ o = o || {}; return b64(new Blob([bytes])).then(function(data){ return send('npuRun', { b64: data, lang: o.lang || 'ar', timing: o.timing !== false, chunkSec: o.chunkSec || 30 }); }); },
      file: function(path, o){ o = o || {}; return send('npuFile', { path: path, start: o.start || 0, count: o.count == null ? -1 : o.count, lang: o.lang || 'ar', timing: o.timing !== false, chunkSec: o.chunkSec || 30 }); },
      whisperBench: function(o){ return send('whisperBench', o || {}); },
      faBench: function(o){ return send('faBench', o || {}); }
    },
    copyText: function(text){ return send('copyText', { text: String(text || '') }); },
    notify: function(title, text){ return send('notify', { title: String(title || ''), text: String(text || '') }); },
    // الشغل في الخلفية: إشعار ثابت فيه التقدم وزرار إيقاف
    bg: {
      start: function(title, text){ return send('bgStart', { title: title, text: text }); },
      update: function(text, pct){ return send('bgUpdate', { text: text, pct: pct }); },
      stop: function(){ return send('bgStop'); }
    },
    battery: {
      status: function(){ return send('battery'); },
      ask: function(){ return send('batteryAsk'); }
    },
    // نوم من غير ما يتأثر بتبطئة الصفحة وهي في الخلفية
    nap: function(ms){ return send('nap', { ms: ms }); },
    // الملفات الكبيرة: نسخ الملف للتطبيق ⇒ أندرويد يفكه لـ PCM ⇒ الصفحة تقرا منه حتة حتة
    pcm: {
      path: function(key){ return send('pcmPath', { key: key }); },
      size: function(path){ return send('pcmSize', { path: path }); },
      del: function(path){ return send('pcmDelete', { path: path }); },
      put: function(file, key, cb){
        var sid = 'f' + (++seq), ext = (file.name.split('.').pop() || 'bin'), CH = 3 * 1048576, pos = 0;
        return send('fileBegin', { sid: sid, key: key, ext: ext }).then(function next(){
          if (pos >= file.size) return send('fileEnd', { sid: sid });
          var e = Math.min(file.size, pos + CH);
          return b64(file.slice(pos, e)).then(function(d){ pos = e; if (cb) try { cb(pos / file.size); } catch (x) {} return send('fileChunk', { sid: sid, b64: d }); }).then(next);
        });
      },
      prepare: function(src, out, threads, cb){ progCb = cb; return send('pcmPrepare', { src: src, out: out, threads: threads }).then(function(r){ progCb = null; return r; }, function(e){ progCb = null; throw e; }); },
      read: function(path, start, count){ return send('pcmRead', { path: path, start: start, count: count }).then(function(b){ var s = atob(b), n = s.length >> 1, o = new Int16Array(n); for (var i = 0; i < n; i++) { var v = s.charCodeAt(2 * i) | (s.charCodeAt(2 * i + 1) << 8); o[i] = v > 32767 ? v - 65536 : v; } return o; }); },
      energy: function(path, mean, gain, f0, nf){ return send('pcmEnergy', { path: path, mean: mean, gain: gain, f0: f0, nf: nf }).then(function(b){ var s = atob(b), u = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) u[i] = s.charCodeAt(i); return new Float32Array(u.buffer); }); }
    },
    // موديل المحاذاة الكبير (بيشتغل مباشرة على الموبايل)
    fa: {
      info: function(){ return send('faInfo'); },
      load: function(cb, threads, model, ep){
        progCb = cb;
        return send('faLoad', { threads: threads, model: model === 'ar' ? 'ar' : 'mms', ep: ['gpu', 'gpu16'].indexOf(ep) >= 0 ? ep : 'cpu' }).then(function(r){ progCb = null; return r; }, function(e){ progCb = null; throw e; });
      },
      run: function(pcm16){ return b64(new Blob([pcm16])).then(function(data){ return send('faRun', { b64: data }); }); },
      unload: function(){ return send('faUnload'); }
    }
  };
  // حفظ الملفات الناتجة: في WebView الأندرويد روابط blob: لا تُنزَّل وحدها، فنبعتها للتطبيق على شرائح
  async function saveData(blob, name, dir, doc){
    var SL = 1572864, sid = 's' + (++seq);
    await send('saveStart', { sid: sid, name: name, dir: dir || '' });
    for (var pos = 0; pos < blob.size; pos += SL) { await send('saveChunk', { sid: sid, b64: await b64(blob.slice(pos, pos + SL)) }); }
    return await send('saveEnd', { sid: sid, mime: blob.type || mimeOf(name), dir: dir || '', doc: doc || '' });
  }
  async function saveBlob(url, name){ return saveData(await (await fetch(url)).blob(), name, ''); }
  function mimeOf(n){ var e = (String(n).split('.').pop() || '').toLowerCase();
    return ({ html: 'text/html', htm: 'text/html', txt: 'text/plain', zip: 'application/zip', mp3: 'audio/mpeg', m4a: 'audio/mp4', wav: 'audio/wav', ogg: 'audio/ogg', opus: 'audio/ogg', flac: 'audio/flac', aac: 'audio/aac', mp4: 'video/mp4', mkv: 'video/x-matroska', webm: 'video/webm', mov: 'video/quicktime' })[e] || 'application/octet-stream'; }
  // 5.3.0: حفظ في مجلد جوه Download/AudioStory، واختيار مجلد كامل وقراية ملفاته حتة حتة
  window.sajelNative.saveIn = function(blob, name, dir){ return saveData(blob, name, dir); };
  // 5.3.1: جنب الصوتية في المجلد اللي اتاختار بـ «مجلد كامل»
  window.sajelNative.saveBeside = function(blob, name, dirUri){ return saveData(blob, name, '', dirUri); };
  window.sajelNative.files = {
    pickFolder: function(){ return send('pickFolder'); },
    pickDir: function(){ return send('pickDir'); },
    dirHas: function(dir, name){ return send('dirHas', { dir: dir, name: name }); },
    read: function(uri, pos, len){ return send('readUri', { uri: uri, pos: pos, len: len }).then(function(b){ if (!b) return new Uint8Array(0); var s = atob(b), u = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) u[i] = s.charCodeAt(i); return u; }); }
  };
  var orig = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function(){
    if (this.download && /^blob:/.test(this.href)) {
      var nm = this.download;
      saveBlob(this.href, nm).then(function(r){ try { window.__onSaved && window.__onSaved(r, nm); } catch (e) {} },
        function(e){ if (window.__onSaved) window.__onSaved({ error: e.message }, nm); else alert('تعذّر حفظ الملف: ' + e.message); });
      return;
    }
    return orig.apply(this, arguments);
  };
})(); true;`;
