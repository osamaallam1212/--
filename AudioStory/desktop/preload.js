const { contextBridge, ipcRenderer, webUtils } = require('electron');
let gpu = false; try { gpu = ipcRenderer.sendSync('cfg:getGpu'); } catch (e) {}
let progCb = null;
ipcRenderer.on('asr:progress', (_e, p) => { try { progCb && progCb(p); } catch (e) {} });
contextBridge.exposeInMainWorld('sajelNative', {
  platform: 'electron',
  getGpu: () => gpu,
  setGpu: v => { gpu = !!v; ipcRenderer.send('cfg:setGpu', gpu); },
  async ensureModel(modelId, cb) { progCb = cb; try { await ipcRenderer.invoke('asr:ensure', modelId); } finally { progCb = null; } },
  async transcribe(bytes, opts) { return ipcRenderer.invoke('asr:run', bytes, opts); },
  // 5.3.0: تنزيل المجموعة في مجلدات: تختار فين، والملفات بتتكتب حتة حتة
  pickDir: () => ipcRenderer.invoke('fs:pickDir'),
  // 5.3.1: مكان الملف الأصلي على الكمبيوتر (عشان الملف الناتج يتحفظ جنبه)
  pathOf: (f) => { try { return (webUtils && webUtils.getPathForFile(f)) || ''; } catch (e) { return ''; } },
  writeChunk: (root, rel, bytes, first) => ipcRenderer.invoke('fs:chunk', root, rel, bytes, first)
});
