const { app, BrowserWindow, ipcMain, session, desktopCapturer, shell, Menu, dialog } = require('electron');
const fs = require('fs');
const path = require('path');
const { createEngine } = require('./engine');

let win, engine, cfg = {};
const cfgPath = () => path.join(app.getPath('userData'), 'config.json');
function loadCfg() { try { cfg = JSON.parse(fs.readFileSync(cfgPath(), 'utf8')); } catch (e) { cfg = {}; } }
function saveCfg() { try { fs.writeFileSync(cfgPath(), JSON.stringify(cfg)); } catch (e) {} }

function createWindow() {
  win = new BrowserWindow({
    width: 1200, height: 860, backgroundColor: '#0e1621', autoHideMenuBar: true, title: 'Audio Story Generator',
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: false, backgroundThrottling: false }
  });
  Menu.setApplicationMenu(null);
  win.loadFile(path.join(__dirname, 'web', 'app.html'));
  win.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:/.test(url)) shell.openExternal(url); return { action: 'deny' }; });
  // الميكروفون / التقاط صوت الشاشة
  session.defaultSession.setPermissionRequestHandler((_wc, perm, cb) => cb(['media', 'display-capture', 'clipboard-read', 'clipboard-sanitized-write'].includes(perm)));
  session.defaultSession.setDisplayMediaRequestHandler((_req, cb) => {
    desktopCapturer.getSources({ types: ['screen'] }).then(src => cb({ video: src[0], audio: 'loopback' })).catch(() => cb({}));
  });
}

app.whenReady().then(() => {
  loadCfg();
  engine = createEngine({ userData: app.getPath('userData'), resources: process.resourcesPath, getGpu: () => !!cfg.gpu });
  ipcMain.on('cfg:getGpu', e => { e.returnValue = !!cfg.gpu; });
  ipcMain.on('cfg:setGpu', (_e, v) => { cfg.gpu = !!v; saveCfg(); });
  ipcMain.handle('asr:ensure', async (e, modelId) => {
    await engine.ensureModel(modelId, p => e.sender.send('asr:progress', p));
    return true;
  });
  ipcMain.handle('asr:run', async (e, bytes, opts) => {
    const u8 = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
    return engine.transcribe(u8, opts, p => e.sender.send('asr:progress', p));
  });
  // 5.3.0: تنزيل المجموعة في مجلدات
  ipcMain.handle('fs:pickDir', async () => {
    const r = await dialog.showOpenDialog(win, { title: 'اختار فين تتنزّل المجموعة', properties: ['openDirectory', 'createDirectory'] });
    return r.canceled || !r.filePaths.length ? null : r.filePaths[0];
  });
  ipcMain.handle('fs:chunk', async (_e, root, rel, bytes, first) => {
    const parts = String(rel).split('/').map(x => x.replace(/[\\/:*?"<>|\u0000-\u001f]/g, '_').trim()).filter(x => x && x !== '.' && x !== '..');
    if (!parts.length) throw new Error('اسم ملف غلط');
    const file = path.join(root, ...parts);
    if (!path.resolve(file).startsWith(path.resolve(root))) throw new Error('مسار غلط');
    await fs.promises.mkdir(path.dirname(file), { recursive: true });
    const buf = Buffer.from(bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes));
    if (first) await fs.promises.writeFile(file, buf); else await fs.promises.appendFile(file, buf);
    return true;
  });
  createWindow();
  app.on('activate', () => { if (!BrowserWindow.getAllWindows().length) createWindow(); });
});
app.on('window-all-closed', () => app.quit());
