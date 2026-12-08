// Real screenshots and a short demo video of the app for the public landing page (§ Phase 2).
// Drives Edge (or Chrome) headless over the DevTools protocol, with Node's own WebSocket: no package to install.
//   node scripts/landing-media.mjs [http://localhost:3400]
// It creates a TEST candidate (random e-mail on nextrole.test, random password, never printed) on the local
// cluster, fills a fictional profile, makes its CV, adds one offer to its applications, then:
//   - captures 5 pages to web/public/landing/*.webp (1440×900);
//   - records a walkthrough (CDP screencast frames) and encodes it in the browser with MediaRecorder:
//     web/public/landing/demo.webm, plus demo-poster.webp.
// Local cluster only: refuses any other host. MediaRecorder gives no data in headless mode: the script runs a
// normal window placed off screen (HEADLESS=1 forces headless, screenshots only work then).
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const BASE = (process.argv[2] ?? 'http://localhost:3400').replace(/\/$/, '');
if (!/^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(BASE)) throw new Error('Local cluster only: ' + BASE);
const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const OUT = join(ROOT, 'web', 'public', 'landing');
const PROFILE_DIR = 'C:\\Users\\Public\\nrjt\\edge-landing';
const PORT = 9333;
const W = 1440;
const H = 900;
const BROWSERS = ['C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe', 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe'];

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
mkdirSync(OUT, { recursive: true });

const exe = BROWSERS.find((p) => existsSync(p));
if (!exe) throw new Error('No Edge or Chrome found');
const browser = spawn(exe, [...(!process.env.HEADLESS ? ['--window-position=-3000,0'] : ['--headless=new']), `--remote-debugging-port=${PORT}`, `--user-data-dir=${PROFILE_DIR}`,
  `--window-size=${W},${H}`, '--hide-scrollbars', '--disable-features=CalculateNativeWinOcclusion', '--disable-background-timer-throttling',
  '--disable-renderer-backgrounding', '--disable-backgrounding-occluded-windows', '--mute-audio', '--no-first-run', '--lang=fr-FR', 'about:blank'], { stdio: 'ignore' });

let ws;
try {
  let target;
  for (let i = 0; i < 50 && !target; i++) {
    await sleep(200);
    try {
      target = (await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json()).find((t) => t.type === 'page');
    } catch { /* not up yet */ }
  }
  if (!target) throw new Error('The browser did not start');
  ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
  let seq = 0;
  const pending = new Map();
  const listeners = [];
  ws.onmessage = (m) => {
    const msg = JSON.parse(m.data);
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result);
    } else if (msg.method) listeners.forEach((l) => l(msg));
  };
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const id = ++seq;
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
  const run = async (expr) => {
    const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true });
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
    return r.result.value;
  };
  const go = async (path, wait = 2500) => {
    await send('Page.navigate', { url: BASE + path });
    await sleep(wait);
    // Wait for the loaders to go
    for (let i = 0; i < 40; i++) {
      if (!(await run(`!!document.querySelector('.loading, .boot, .spin')`))) break;
      await sleep(250);
    }
    await sleep(400);
  };
  const shot = async (name) => {
    const r = await send('Page.captureScreenshot', { format: 'webp', quality: 82, captureBeyondViewport: false });
    writeFileSync(join(OUT, name + '.webp'), Buffer.from(r.data, 'base64'));
    console.log('captured', name);
  };
  const api = (method, path, body) => run(`(async () => {
    const x = decodeURIComponent((document.cookie.match(/XSRF-TOKEN=([^;]+)/) || [])[1] || '');
    const r = await fetch(${JSON.stringify(path)}, { method: ${JSON.stringify(method)}, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': x },
      body: ${body === undefined ? 'undefined' : JSON.stringify(JSON.stringify(body))} });
    const t = await r.text();
    return { status: r.status, body: t.slice(0, 4000) };
  })()`);

  await send('Page.enable');
  await send('Runtime.enable');
  await send('Emulation.setDeviceMetricsOverride', { width: W, height: H, deviceScaleFactor: 1, mobile: false });
  await go('/', 1500);
  await run(`localStorage.setItem('nr_consent', JSON.stringify({ v: 'no', at: new Date().toISOString() })); fetch('/api/csrf').then(() => 1)`);

  // A test candidate: never a real person, the password is not kept anywhere.
  const email = `demo-${randomBytes(4).toString('hex')}@nextrole.test`;
  const reg = await api('POST', '/api/account/auth/register', { email, password: randomBytes(18).toString('base64url'), displayName: 'Sami Ben Salah' });
  if (reg.status !== 201) throw new Error('register answered ' + reg.status + ' ' + reg.body);
  console.log('test candidate created on', BASE);

  const id = () => randomBytes(6).toString('hex');
  const profile = {
    target: 'Développeur full-stack', alsoOpen: 'Développeur front-end', city: 'Tunis', available: 'Tout de suite',
    priorities: 'Une équipe produit, du code relu, des clients réels.', workModes: ['hybrid', 'remote'], contracts: ['cdi', 'sivp'],
    keywords: ['Angular', 'Spring Boot', 'TypeScript', 'Java', 'PostgreSQL'],
    entries: [
      { id: id(), kind: 'education', title: 'Diplôme d’ingénieur en informatique', org: 'École d’ingénieurs', place: 'Tunis', dates: '2021 – 2026', text: '', bullets: [], tools: [], source: 'manual' },
      { id: id(), kind: 'job', title: 'Stage développeur full-stack', org: 'Éditeur de logiciels', place: 'Tunis', dates: 'Févr. – juil. 2026',
        text: '', bullets: ['Écrit un tableau de bord Angular utilisé chaque jour par l’équipe logistique', 'Ajouté des tests à une API Spring Boot'], tools: ['Angular', 'Spring Boot', 'PostgreSQL'], source: 'manual' },
      { id: id(), kind: 'project', title: 'Application de suivi de colis', org: 'Projet de fin d’année', place: '', dates: '2025',
        text: '', bullets: ['API REST et application web, déployées avec Docker'], tools: ['Java', 'Angular', 'Docker'], source: 'manual' },
    ],
    skills: ['Angular', 'TypeScript', 'Spring Boot', 'Java', 'PostgreSQL', 'Docker', 'Git'].map((name) => ({ name, group: '', evidence: '', onCv: true, source: 'manual' })),
    languages: [{ name: 'Arabe', level: 'native' }, { name: 'Français', level: 'fluent' }, { name: 'Anglais', level: 'professional' }],
    links: [], quotes: [], checks: [],
  };
  console.log('profile', (await api('PUT', '/api/career/profile', profile)).status);
  const cv = await api('POST', '/api/career/cv/create', { language: 'fr' });
  console.log('cv', cv.status);
  const search = await api('GET', '/api/career/home');
  try {
    const best = JSON.parse(search.body).best?.[0] ?? JSON.parse(search.body).newest?.[0];
    if (best) console.log('application', (await api('POST', '/api/career/applications', { jobId: best.id })).status);
  } catch { console.log('no offer to add'); }

  // The screenshots
  const pages = [['dashboard', '/app'], ['offres', '/app/offres'], ['cv', '/app/profil/cv'], ['candidatures', '/app/candidatures'], ['entrainement', '/app/entrainement']];
  for (const [name, path] of pages) {
    await go(path);
    await shot(name);
  }

  // The walkthrough: screencast frames while moving through the app
  const frames = [];
  let recording = true;
  listeners.push(async (msg) => {
    if (msg.method !== 'Page.screencastFrame') return;
    const { data, metadata, sessionId } = msg.params;
    if (recording) frames.push({ data, t: metadata.timestamp });
    send('Page.screencastFrameAck', { sessionId }).catch(() => undefined);
  });
  await go('/app', 2000);
  await send('Page.startScreencast', { format: 'jpeg', quality: 80, maxWidth: 1280, maxHeight: 800, everyNthFrame: 1 });
  const scroll = async (y) => { await run(`window.scrollTo({ top: ${y}, behavior: 'smooth' }); document.querySelector('main')?.scrollTo?.({ top: ${y}, behavior: 'smooth' }); 1`); await sleep(1600); };
  await sleep(1800);
  await scroll(500);
  await scroll(0);
  for (const path of ['/app/offres', '/app/profil/cv', '/app/candidatures', '/app/entrainement']) {
    await go(path, 1200);
    await sleep(1400);
    await scroll(400);
    await scroll(0);
  }
  recording = false;
  await send('Page.stopScreencast');
  console.log('frames', frames.length);
  if (frames.length < 10) throw new Error('Too few frames for a video');

  // Encode in the browser: frames drawn on a canvas at their own timing, recorded with MediaRecorder (VP9 WebM).
  await send('Page.navigate', { url: 'about:blank' });
  await send('Page.bringToFront');
  await send('Emulation.setFocusEmulationEnabled', { enabled: true });
  await sleep(500);
  const t0 = frames[0].t;
  const timeline = frames.map((f) => Math.round((f.t - t0) * 1000));
  await run(`window.__frames = []; 1`);
  for (let i = 0; i < frames.length; i += 20) {
    const chunk = frames.slice(i, i + 20).map((f) => f.data);
    await run(`window.__frames.push(...${JSON.stringify(chunk)}); 1`);
  }
  const webm = await run(`(async () => {
    const times = ${JSON.stringify(timeline)};
    const imgs = await Promise.all(window.__frames.map((d) => new Promise((r) => { const i = new Image(); i.onload = () => r(i); i.src = 'data:image/jpeg;base64,' + d; })));
    const c = document.createElement('canvas'); c.width = imgs[0].naturalWidth; c.height = imgs[0].naturalHeight;
    const g = c.getContext('2d');
    g.drawImage(imgs[0], 0, 0);
    const stream = c.captureStream(0); const track = stream.getVideoTracks()[0];
    const type = MediaRecorder.isTypeSupported('video/webm;codecs=vp9') ? 'video/webm;codecs=vp9' : 'video/webm';
    const rec = new MediaRecorder(stream, { mimeType: type, videoBitsPerSecond: 2_500_000 });
    const parts = []; rec.ondataavailable = (e) => e.data.size && parts.push(e.data);
    const done = new Promise((r) => rec.onstop = r);
    rec.start(500);
    const start = performance.now();
    for (let i = 0; i < imgs.length; i++) {
      const wait = times[i] - (performance.now() - start);
      if (wait > 0) await new Promise((r) => setTimeout(r, wait));
      g.drawImage(imgs[i], 0, 0); track.requestFrame();
    }
    g.drawImage(imgs[imgs.length - 1], 0, 0); track.requestFrame();
    await new Promise((r) => setTimeout(r, 800));
    rec.stop(); await done;
    const buf = new Uint8Array(await new Blob(parts, { type: 'video/webm' }).arrayBuffer());
    let s = ''; for (let i = 0; i < buf.length; i += 0x8000) s += String.fromCharCode(...buf.subarray(i, i + 0x8000));
    return btoa(s);
  })()`);
  writeFileSync(join(OUT, 'demo.webm'), Buffer.from(webm, 'base64'));
  console.log('demo.webm', Math.round(Buffer.from(webm, 'base64').length / 1024), 'KB');
  const poster = await run(`(async () => { const i = new Image(); await new Promise((r) => { i.onload = r; i.src = 'data:image/jpeg;base64,' + window.__frames[0]; });
    const c = document.createElement('canvas'); c.width = i.naturalWidth; c.height = i.naturalHeight; c.getContext('2d').drawImage(i, 0, 0);
    return c.toDataURL('image/webp', 0.8).split(',')[1]; })()`);
  writeFileSync(join(OUT, 'demo-poster.webp'), Buffer.from(poster, 'base64'));
  console.log('done');
} finally {
  try { ws?.close(); } catch { /* closed */ }
  browser.kill();
}
