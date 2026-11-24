// Creates or completes .env from .env.example. Existing values are kept; secrets are never printed.
//   <random>      24 random bytes, base64url (passwords, keys)
//   <random32>    32 random bytes, base64 (AES-256 key)
//   <ec-private>  EC P-256 private key, PKCS#8 DER in base64 } made together: if one of them is
//   <ec-public>   the matching public key, X.509 DER in base64 } missing, both are made again
import { generateKeyPairSync, randomBytes } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const examplePath = join(root, '.env.example');
const envPath = join(root, '.env');
const LINE = /^([A-Z0-9_]+)=(.*)$/;

const parse = (text) => {
  const map = new Map();
  for (const line of text.split(/\r?\n/)) {
    const m = LINE.exec(line);
    if (m) map.set(m[1], m[2]);
  }
  return map;
};

const example = readFileSync(examplePath, 'utf8');
const current = existsSync(envPath) ? parse(readFileSync(envPath, 'utf8')) : new Map();

const ecKeys = [...example.matchAll(/^([A-Z0-9_]+)=<ec-(?:private|public)>$/gm)].map((m) => m[1]);
const ecComplete = ecKeys.every((key) => current.get(key));
let pair;
const ec = (part) => {
  pair ??= generateKeyPairSync('ec', {
    namedCurve: 'prime256v1',
    publicKeyEncoding: { type: 'spki', format: 'der' },
    privateKeyEncoding: { type: 'pkcs8', format: 'der' },
  });
  return (part === 'private' ? pair.privateKey : pair.publicKey).toString('base64');
};

const fill = (value) => {
  if (value === '<random>') return randomBytes(24).toString('base64url');
  if (value === '<random32>') return randomBytes(32).toString('base64');
  if (value === '<ec-private>') return ec('private');
  if (value === '<ec-public>') return ec('public');
  return value;
};

const out = [];
let added = 0;
for (const line of example.split(/\r?\n/)) {
  const m = LINE.exec(line);
  if (!m) { out.push(line); continue; }
  const [, key, value] = m;
  const keep = current.has(key) && current.get(key) !== '' && (!ecKeys.includes(key) || ecComplete);
  if (keep) { out.push(`${key}=${current.get(key)}`); continue; }
  out.push(`${key}=${fill(value)}`);
  if (value !== '' || !current.has(key)) added++;
}
// Keep keys that exist only in .env
for (const [key, value] of current) {
  if (!out.some((l) => l.startsWith(`${key}=`))) out.push(`${key}=${value}`);
}
writeFileSync(envPath, out.join('\n') + '\n', { mode: 0o600 });
console.log(`.env ready (${added} value(s) added). Secrets are not shown.`);
