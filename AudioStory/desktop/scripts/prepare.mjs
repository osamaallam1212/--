// يجهّز مجلد desktop قبل التشغيل/البناء:
//  1) ينسخ واجهة الويندوز المجمّدة (desktop/app-windows.html) إلى desktop/web
//     (واجهة الأندرويد web/app.html بقت مستقلة — أي تعديل فيها ما يوصلش للويندوز)
//  2) ينزّل محرّك whisper.cpp الجاهز (whisper-cli.exe) داخل desktop/bin ليدخل في الـ installer
// لو التنزيل فشل: البناء يكمل، والبرنامج ينزّل المحرّك أول تشغيل.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';

const here = path.dirname(fileURLToPath(import.meta.url));
const desk = path.resolve(here, '..');
const noBin = process.argv.includes('--no-bin');

// 1) الواجهة
const src = path.resolve(desk, 'app-windows.html');
fs.mkdirSync(path.join(desk, 'web'), { recursive: true });
fs.copyFileSync(src, path.join(desk, 'web', 'app.html'));
console.log('[prepare] web/app.html copied');

// 2) المحرّك
const binDir = path.join(desk, 'bin', 'cpu');
fs.mkdirSync(binDir, { recursive: true });
fs.writeFileSync(path.join(desk, 'bin', 'README.txt'), 'whisper.cpp CPU build is placed here at build time.\n');

function findExe(dir) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) { const r = findExe(p); if (r) return r; }
    else if (e.name.toLowerCase() === 'whisper-cli.exe') return p;
  }
  return null;
}
if (noBin || findExe(binDir)) { console.log('[prepare] engine step skipped/already present'); process.exit(0); }

try {
  console.log('[prepare] looking up a whisper.cpp Windows release...');
  let asset = null;
  try {
    const list = await (await fetch('https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=30', { headers: { 'User-Agent': 'audio-story-build', Accept: 'application/vnd.github+json' } })).json();
    if (Array.isArray(list)) for (const r of list) { const a = (r.assets || []).find(x => /^whisper-bin-x64\.zip$/i.test(x.name)); if (a) { asset = { name: a.name, browser_download_url: a.browser_download_url }; break; } }
  } catch (e) { console.warn('[prepare] release lookup failed: ' + e.message); }
  if (!asset) asset = { name: 'whisper-bin-x64.zip', browser_download_url: 'https://github.com/ggml-org/whisper.cpp/releases/download/v1.8.2/whisper-bin-x64.zip' };
  console.log('[prepare] downloading ' + asset.browser_download_url);
  const res = await fetch(asset.browser_download_url, { headers: { 'User-Agent': 'audio-story-build' }, redirect: 'follow' });
  if (!res.ok) throw new Error('HTTP ' + res.status);
  const zip = path.join(desk, 'bin', 'whisper-bin-x64.zip');
  fs.writeFileSync(zip, Buffer.from(await res.arrayBuffer()));
  execFileSync('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command',
    `Expand-Archive -Force -LiteralPath '${zip}' -DestinationPath '${binDir}'`], { stdio: 'inherit' });
  fs.rmSync(zip, { force: true });
  console.log('[prepare] engine ready: ' + findExe(binDir));
} catch (e) {
  console.warn('[prepare] WARNING: could not bundle the engine now (' + e.message + '). The app will download it on first run.');
}
