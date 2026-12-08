// Serves the built Angular app (./browser) without any dependency: files, then index.html for the
// app's own routes. Traefik sends /api to the gateway, so nothing here talks to a service.
// Hashed files are cached for a year; index.html is checked at every visit.
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { readFile, stat } from 'node:fs/promises';
import { extname, join, normalize, sep } from 'node:path';
import { gzipSync } from 'node:zlib';

const ROOT = join(process.cwd(), 'browser');
const PORT = Number(process.env.PORT || 8080);
const TYPES = {
  '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8', '.json': 'application/json; charset=utf-8', '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon', '.png': 'image/png', '.jpg': 'image/jpeg', '.webp': 'image/webp', '.woff2': 'font/woff2',
  '.wasm': 'application/wasm', '.task': 'application/octet-stream', '.txt': 'text/plain; charset=utf-8',
  '.mp4': 'video/mp4', '.webm': 'video/webm',
};
const COMPRESS = new Set(['.html', '.js', '.mjs', '.css', '.json', '.svg', '.txt']);
// The only inline script is the import map Angular writes for subresource integrity: allowed by its
// hash, read from index.html at start, so the policy stays strict.
const INLINE = [...readFileSync(join(ROOT, 'index.html'), 'utf8').matchAll(/<script(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/g)]
  .map((m) => ` 'sha256-${createHash('sha256').update(m[1]).digest('base64')}'`).join('');
const HEADERS = {
  'Content-Security-Policy': [
    "default-src 'self'", `script-src 'self' 'wasm-unsafe-eval'${INLINE}`, "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data: blob:", "media-src 'self' blob:", "connect-src 'self' wss://generativelanguage.googleapis.com", "font-src 'self'",
    "worker-src 'self' blob:", "frame-ancestors 'none'", "base-uri 'self'", "form-action 'self'", "object-src 'none'",
  ].join('; '),
  'X-Content-Type-Options': 'nosniff',
  'Referrer-Policy': 'same-origin',
  'Permissions-Policy': 'camera=(self), microphone=(self), geolocation=()',
  'Cross-Origin-Opener-Policy': 'same-origin',
};
const cache = new Map();

async function load(path) {
  const hit = cache.get(path);
  if (hit) return hit;
  const info = await stat(path);
  if (!info.isFile()) throw new Error('not a file');
  const body = await readFile(path);
  const ext = extname(path);
  const entry = { body, gzip: COMPRESS.has(ext) && body.length > 1024 ? gzipSync(body) : null, type: TYPES[ext] ?? 'application/octet-stream' };
  if (cache.size < 500) cache.set(path, entry);
  return entry;
}

function resolve(url) {
  let pathname;
  try {
    pathname = decodeURIComponent(new URL(url, 'http://x').pathname);
  } catch {
    return null;
  }
  const path = normalize(join(ROOT, pathname));
  return path === ROOT || path.startsWith(ROOT + sep) ? path : null;
}

createServer(async (req, res) => {
  if (req.url === '/healthz') {
    res.writeHead(200, { 'Content-Type': 'text/plain' }).end('ok');
    return;
  }
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    res.writeHead(405, { Allow: 'GET, HEAD' }).end();
    return;
  }
  const path = resolve(req.url);
  if (!path) {
    res.writeHead(400).end();
    return;
  }
  let file = path;
  let entry;
  try {
    entry = await load(file);
  } catch {
    // An app route (no extension): the app decides. A missing file: 404.
    if (extname(path)) {
      res.writeHead(404, { 'Content-Type': 'text/plain', ...HEADERS }).end('Introuvable');
      return;
    }
    file = join(ROOT, 'index.html');
    entry = await load(file);
  }
  const hashed = /-[A-Z0-9]{8}\.[a-z0-9]+$/.test(file);
  const headers = {
    ...HEADERS,
    'Content-Type': entry.type,
    'Cache-Control': hashed ? 'public, max-age=31536000, immutable' : 'no-cache',
    Vary: 'Accept-Encoding',
  };
  const gzip = entry.gzip && /\bgzip\b/.test(req.headers['accept-encoding'] ?? '');
  if (gzip) headers['Content-Encoding'] = 'gzip';
  const body = gzip ? entry.gzip : entry.body;
  if (!gzip) headers['Accept-Ranges'] = 'bytes';
  // A part of the file (video players ask for it; Safari needs it to play and seek)
  const range = !gzip && /^bytes=(\d*)-(\d*)$/.exec(req.headers.range ?? '');
  if (range && (range[1] || range[2])) {
    const size = body.length;
    let start = range[1] ? Number(range[1]) : Math.max(0, size - Number(range[2]));
    let end = range[1] && range[2] ? Math.min(Number(range[2]), size - 1) : size - 1;
    if (start >= size || start > end) {
      res.writeHead(416, { ...HEADERS, 'Content-Range': `bytes */${size}` }).end();
      return;
    }
    headers['Content-Range'] = `bytes ${start}-${end}/${size}`;
    headers['Content-Length'] = end - start + 1;
    res.writeHead(206, headers);
    res.end(req.method === 'HEAD' ? undefined : body.subarray(start, end + 1));
    return;
  }
  headers['Content-Length'] = body.length;
  res.writeHead(200, headers);
  res.end(req.method === 'HEAD' ? undefined : body);
}).listen(PORT, () => console.log(`web on :${PORT}`));
