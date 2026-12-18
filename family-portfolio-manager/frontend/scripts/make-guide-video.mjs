#!/usr/bin/env node
/**
 * Makes the Help page's guide video (public/help/family-wealth-guide.webm) from the running app.
 *
 *   1. Start the app with DEMO data only (never a real family): backend on :8080, `npm run dev` on :5173.
 *   2. DEMO_EMAIL=... DEMO_PASSWORD=... node scripts/make-guide-video.mjs
 *
 * It opens a hidden Edge or Chrome (CHROME_PATH to choose), signs in, takes a 1280x720 screenshot of each chapter's
 * screens (src/help/guide.json), then draws title cards, captions and a progress bar over them on a canvas and records
 * that canvas with the browser's MediaRecorder (VP9 WebM). No other tools or packages are needed. The recording lacks a
 * duration, which players need for seeking, so the script writes one into the file's header before saving it.
 */
import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, '..');
const guide = JSON.parse(readFileSync(join(root, 'src/help/guide.json'), 'utf8'));
const APP = process.env.APP_URL ?? 'http://localhost:5173';
const OUT = join(root, 'public', guide.video.replace(/^\//, ''));
const { DEMO_EMAIL, DEMO_PASSWORD } = process.env;
if (!DEMO_EMAIL || !DEMO_PASSWORD) { console.error('Set DEMO_EMAIL and DEMO_PASSWORD for a demo family (never a real one).'); process.exit(1); }
const W = 1280, H = 720, FPS = 15, PORT = 9339;

const browserPath = process.env.CHROME_PATH ?? ['C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', 'C:/Program Files/Google/Chrome/Application/chrome.exe',
  '/usr/bin/google-chrome', '/usr/bin/chromium', '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'].find((p) => existsSync(p));
if (!browserPath) { console.error('No Edge or Chrome found: set CHROME_PATH.'); process.exit(1); }

const profile = mkdtempSync(join(tmpdir(), 'fw-guide-'));
const browser = spawn(browserPath, [`--remote-debugging-port=${PORT}`, `--user-data-dir=${profile}`, '--headless=new', `--window-size=${W},${H}`,
  '--hide-scrollbars', '--mute-audio', '--no-first-run', '--no-default-browser-check', '--disable-extensions',
  '--disable-background-timer-throttling', '--disable-renderer-backgrounding', '--disable-backgrounding-occluded-windows', 'about:blank'], { stdio: 'ignore' });

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function pageSocket() {
  for (let i = 0; i < 60; i++) {
    try {
      const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
      const p = list.find((t) => t.type === 'page');
      if (p) return p.webSocketDebuggerUrl;
    } catch { /* not up yet */ }
    await sleep(250);
  }
  throw new Error('The browser did not start');
}

let ws, seq = 0;
const waiting = new Map();
function cdp(method, params = {}) {
  const id = ++seq;
  ws.send(JSON.stringify({ id, method, params }));
  return new Promise((ok, fail) => waiting.set(id, { ok, fail, method }));
}
async function js(expression, awaitPromise = true) {
  const r = await cdp('Runtime.evaluate', { expression, awaitPromise, returnByValue: true });
  if (r.exceptionDetails) throw new Error(`${r.exceptionDetails.text}: ${r.exceptionDetails.exception?.description ?? ''}`);
  return r.result.value;
}
async function go(url) {
  await cdp('Page.navigate', { url });
  // Wait for the app to finish loading: no spinner, then a moment for charts to draw.
  for (let i = 0; i < 80; i++) {
    await sleep(250);
    const busy = await js(`document.readyState !== 'complete' || !!document.querySelector('[role=progressbar].MuiCircularProgress-root')`);
    if (!busy && i > 3) break;
  }
  await sleep(1200);
}

try {
  ws = new WebSocket(await pageSocket());
  await new Promise((ok) => ws.addEventListener('open', ok, { once: true }));
  ws.addEventListener('message', (e) => {
    const m = JSON.parse(e.data);
    const w = m.id && waiting.get(m.id);
    if (!w) return;
    waiting.delete(m.id);
    if (m.error) w.fail(new Error(`${w.method}: ${m.error.message}`)); else w.ok(m.result);
  });
  await cdp('Page.enable');
  await cdp('Runtime.enable');
  await cdp('Emulation.setDeviceMetricsOverride', { width: W, height: H, deviceScaleFactor: 1, mobile: false });
  // The app's default look (a headless browser may otherwise ask for dark mode).
  await cdp('Emulation.setEmulatedMedia', { features: [{ name: 'prefers-color-scheme', value: process.env.GUIDE_THEME ?? 'light' }] });

  // Sign in through the app's own API (the refresh cookie lands on the app's origin, as in normal use).
  await go(`${APP}/login`);
  const signedIn = await js(`fetch('/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, credentials: 'include',
    body: JSON.stringify({ email: ${JSON.stringify(DEMO_EMAIL)}, password: ${JSON.stringify(DEMO_PASSWORD)} }) }).then((r) => r.status)`);
  if (signedIn !== 200) throw new Error(`Sign-in failed (${signedIn})`);

  // 1. Screenshots of every chapter's screens.
  const shots = [];
  for (const c of guide.chapters) {
    const routes = c.shots ?? (c.route ? [c.route] : []);
    const list = [];
    for (const r of routes) {
      await go(APP + r);
      const { data } = await cdp('Page.captureScreenshot', { format: 'jpeg', quality: 88, clip: { x: 0, y: 0, width: W, height: H, scale: 1 } });
      list.push(`data:image/jpeg;base64,${data}`);
      process.stdout.write(`shot ${r}\n`);
    }
    shots.push(list);
  }

  // 2. Compose and record on a canvas in a blank page.
  await go('about:blank');
  await js(`window.__shots = []; true`);
  for (const list of shots) await js(`window.__shots.push(${JSON.stringify(list)}); true`);
  const total = guide.chapters.reduce((s, c) => s + c.seconds, 0);
  console.log(`recording ${total} s ...`);
  await js(`(${record.toString()})(${JSON.stringify(guide)}, ${W}, ${H}, ${FPS})`);

  // 3. Read the video out in slices (a single huge message is fragile).
  const size = await js('window.__video.size');
  const parts = [];
  for (let at = 0; at < size; at += 1_000_000) {
    const b64 = await js(`window.__video.slice(${at}, ${Math.min(size, at + 1_000_000)}).arrayBuffer().then((b) => {
      let s = ''; const u = new Uint8Array(b); for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode.apply(null, u.subarray(i, i + 0x8000)); return btoa(s); })`);
    parts.push(Buffer.from(b64, 'base64'));
  }
  const webm = withDuration(Buffer.concat(parts), total * 1000);
  writeFileSync(OUT, webm);
  console.log(`wrote ${OUT} (${(webm.length / 1048576).toFixed(1)} MB, ${total} s)`);
} finally {
  try { await cdp('Browser.close'); } catch { /* already closed */ }
  ws?.close();
  await sleep(500);
  if (!browser.killed) browser.kill();
  rmSync(profile, { recursive: true, force: true });
}

/** Runs in the page: draws each chapter (title card or screenshots, captions, progress) and records it. */
function record(guide, W, H, FPS) {
  const canvas = Object.assign(document.createElement('canvas'), { width: W, height: H });
  document.body.appendChild(canvas);
  const g = canvas.getContext('2d');
  const load = (src) => new Promise((ok) => { const i = new Image(); i.onload = () => ok(i); i.src = src; });
  return Promise.all(window.__shots.map((l) => Promise.all(l.map(load)))).then((imgs) => new Promise((done) => {
    const starts = [];
    let t0 = 0;
    for (const c of guide.chapters) { starts.push(t0); t0 += c.seconds; }
    const total = t0;
    const font = '"Segoe UI", Roboto, Arial, sans-serif';
    const wrap = (text, max) => {
      const words = text.split(' '), lines = [];
      let line = '';
      for (const w of words) { const t = line ? line + ' ' + w : w; if (g.measureText(t).width > max && line) { lines.push(line); line = w; } else line = t; }
      if (line) lines.push(line);
      return lines;
    };
    const titleCard = (c, a) => {
      const grad = g.createLinearGradient(0, 0, W, H);
      grad.addColorStop(0, '#0f766e'); grad.addColorStop(1, '#134e4a');
      g.fillStyle = grad; g.fillRect(0, 0, W, H);
      g.globalAlpha = a;
      g.fillStyle = '#ffffff'; g.font = `700 64px ${font}`; g.textAlign = 'center';
      g.fillText(c.id === 'intro' ? 'Family Wealth' : c.title, W / 2, H / 2 - 60);
      g.font = `400 30px ${font}`;
      c.caption.forEach((line, i) => wrap(line, W - 240).forEach((l, j) => g.fillText(l, W / 2, H / 2 + 10 + (i * 2 + j) * 42)));
      g.globalAlpha = 1; g.textAlign = 'left';
    };
    const frame = (t) => {
      const i = Math.max(0, starts.findLastIndex((s) => t >= s));
      const c = guide.chapters[i], local = t - starts[i];
      const fade = Math.min(1, local / 0.6);
      const list = imgs[i];
      g.clearRect(0, 0, W, H);
      if (!list.length) titleCard(c, fade);
      else {
        const k = Math.min(list.length - 1, Math.floor(local / (c.seconds / list.length)));
        const kLocal = local - k * (c.seconds / list.length);
        if (k > 0 && kLocal < 0.5) { g.drawImage(list[k - 1], 0, 0, W, H); g.globalAlpha = kLocal / 0.5; }
        g.drawImage(list[k], 0, 0, W, H);
        g.globalAlpha = 1;
        // Chapter label, top left.
        g.font = `600 20px ${font}`;
        const label = `${i + 1} / ${guide.chapters.length}  ·  ${c.title}`;
        const lw = g.measureText(label).width + 32;
        g.fillStyle = 'rgba(15, 23, 42, 0.82)'; g.beginPath(); g.roundRect(20, 18, lw, 40, 20); g.fill();
        g.fillStyle = '#ffffff'; g.fillText(label, 36, 45);
        // "Sample data" badge, top right.
        g.font = `600 16px ${font}`;
        g.fillStyle = 'rgba(180, 83, 9, 0.92)'; g.beginPath(); g.roundRect(W - 176, 22, 156, 32, 16); g.fill();
        g.fillStyle = '#ffffff'; g.fillText('Sample data only', W - 160, 44);
        // Captions, bottom.
        g.font = `500 26px ${font}`;
        const lines = c.caption.flatMap((l) => wrap(l, W - 200));
        const boxH = 28 + lines.length * 36;
        g.globalAlpha = fade;
        g.fillStyle = 'rgba(15, 23, 42, 0.86)'; g.beginPath(); g.roundRect(60, H - boxH - 34, W - 120, boxH, 14); g.fill();
        g.fillStyle = '#ffffff'; g.textAlign = 'center';
        lines.forEach((l, j) => g.fillText(l, W / 2, H - boxH - 34 + 40 + j * 36));
        g.textAlign = 'left'; g.globalAlpha = 1;
      }
      // Progress bar.
      g.fillStyle = 'rgba(255,255,255,0.25)'; g.fillRect(0, H - 6, W, 6);
      g.fillStyle = '#14b8a6'; g.fillRect(0, H - 6, W * Math.min(1, t / total), 6);
    };
    frame(0);
    const stream = canvas.captureStream(FPS);
    const mime = MediaRecorder.isTypeSupported('video/webm;codecs=vp9') ? 'video/webm;codecs=vp9' : 'video/webm';
    const rec = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 450_000 });
    const chunks = [];
    rec.ondataavailable = (e) => { if (e.data.size) chunks.push(e.data); };
    rec.onstop = () => { window.__video = new Blob(chunks, { type: 'video/webm' }); done(true); };
    rec.start(1000);
    const begin = performance.now();
    const tick = () => {
      const t = (performance.now() - begin) / 1000;
      if (t >= total) { frame(total - 0.001); setTimeout(() => rec.stop(), 300); return; }
      frame(t);
      setTimeout(tick, 1000 / FPS);
    };
    tick();
  }));
}

/**
 * Writes the duration (ms, float64) into the WebM Segment Info element. MediaRecorder leaves it out, and without it
 * players show no length and cannot seek, so the chapter links would not work.
 */
function withDuration(buf, ms) {
  const readVint = (at) => {
    const first = buf[at];
    let len = 1;
    while (len <= 8 && !(first & (0x80 >> (len - 1)))) len++;
    let value = first & (0xff >> len);
    for (let i = 1; i < len; i++) value = value * 256 + buf[at + i];
    return { len, value };
  };
  const idLen = (at) => { const b = buf[at]; return b & 0x80 ? 1 : b & 0x40 ? 2 : b & 0x20 ? 3 : 4; };
  const SEGMENT = '18538067', INFO = '1549a966', DURATION = '4489';
  let at = 0;
  // EBML header.
  at += idLen(at); const h = readVint(at); at += h.len + h.value;
  if (buf.subarray(at, at + 4).toString('hex') !== SEGMENT) throw new Error('Not a WebM segment');
  at += 4; const seg = readVint(at); at += seg.len;
  while (at < buf.length) {
    const il = idLen(at);
    const id = buf.subarray(at, at + il).toString('hex');
    const size = readVint(at + il);
    const bodyAt = at + il + size.len;
    if (id === INFO) {
      const body = buf.subarray(bodyAt, bodyAt + size.value);
      if (body.includes(Buffer.from(DURATION, 'hex'))) return buf;                      // already there
      const dur = Buffer.alloc(11);
      dur.write(DURATION, 0, 'hex'); dur[2] = 0x88; dur.writeDoubleBE(ms, 3);
      const newBody = Buffer.concat([body, dur]);
      const sizeBytes = Buffer.alloc(8); sizeBytes[0] = 0x01; sizeBytes.writeUIntBE(newBody.length, 2, 6);
      return Buffer.concat([buf.subarray(0, at), buf.subarray(at, at + il), sizeBytes, newBody, buf.subarray(bodyAt + size.value)]);
    }
    at = bodyAt + size.value;
  }
  throw new Error('No Info element found');
}
