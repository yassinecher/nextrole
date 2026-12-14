// node --test web/src/app/core/*.test.mts
// Mino, the little character: the public pages for visitors, and in the candidate space only the practice room and the
// interview preparation (user, 2026-12-11). Never in /pro or /admin, nor on the other protected pages.
// Fails if another route gets his flag, if anything but the host can load his file, or if that file grows past 25 KB.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';

const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, '..');
const routes = readFileSync(join(app, 'app.routes.ts'), 'utf8');

/** The public pages and their flag (the scope board of the approved design). */
const PUBLIC = {
  '': 'accueil',
  connexion: 'dort',
  inscription: 'dort',
  'a-propos': 'calme',
  aide: 'calme',
  confidentialite: 'calme',
  'devenir-coach': 'accueil',
  '**': 'perdu',
};
/** In /app, signed in: the practice room and the interview preparation, nothing else. */
const APP = {
  'candidatures/:id/preparer': 'entrainement',
  entrainement: 'entrainement',
  'entrainement/seances/:id': 'entrainement',
  'entrainement/seances/:id/rapport': 'entrainement',
  'entrainement/comparer': 'entrainement',
  'entrainement/progres': 'entrainement',
  'entrainement/questions': 'entrainement',
};
const PROTECTED = ['compte-ferme', 'aide/demandes/:id', 'notifications', 'pro/releve', 'cv/imprimer', 'paiement/retour'];

test('Mino: the flag is on the public pages and the practice pages, and only there', () => {
  const found: Record<string, string> = {};
  for (const line of routes.split('\n')) {
    const flag = line.match(/companion:\s*'(\w+)'/);
    if (!flag) continue;
    const path = line.match(/path:\s*'([^']*)'/);
    assert.ok(path, 'a flag without its path on the same line: ' + line.trim());
    found[path[1]] = flag[1];
  }
  assert.deepEqual(found, { ...PUBLIC, ...APP });
});

test('Mino: in /app only on the practice pages; never in /pro, /admin, nor on the protected pages', () => {
  const block = (space: string) => {
    const start = routes.indexOf(`path: '${space}',`);
    assert.ok(start > 0, `the ${space} space`);
    return routes.slice(start, routes.indexOf('\n  },', start));
  };
  for (const space of ['pro', 'admin']) assert.ok(!block(space).includes('companion'), `the ${space} space has no flag`);
  const inApp = block('app').split('\n').filter((l) => l.includes('companion')).map((l) => l.match(/path:\s*'([^']*)'/)?.[1]);
  assert.deepEqual(inApp.sort(), Object.keys(APP).sort());
  assert.ok(Object.values(APP).every((m) => m === 'entrainement'));
  const from = routes.indexOf('const everyone');
  assert.ok(!routes.slice(from, routes.indexOf('];', from)).includes('companion'), 'help and notifications in the spaces');
  for (const p of PROTECTED) {
    const line = routes.split('\n').find((l) => l.includes(`path: '${p}'`));
    assert.ok(line, p);
    assert.ok(!line.includes('companion'), p);
  }
});

test('Mino: one host; public flags for visitors, the practice flag for the person signed in; his file loaded apart', () => {
  const host = readFileSync(join(here, 'companion.ts'), 'utf8');
  assert.match(host, /@defer/);
  assert.match(host, /const SPACE: readonly CompanionMode\[\] = \['entrainement'\];/);
  assert.match(host, /!!this\.auth\.user\(\) === SPACE\.includes\(at\.mode\) \? at : null/);
  // no other file of the app imports his files: they stay out of the main bundle and of the spaces
  const users: string[] = [];
  const walk = (dir: string) => {
    for (const f of readdirSync(dir)) {
      const p = join(dir, f);
      if (statSync(p).isDirectory()) {
        if (f !== 'companion') walk(p);
      } else if (p.endsWith('.ts') && p !== join(here, 'companion.ts') && /from '[./]*\/?companion\//.test(readFileSync(p, 'utf8'))) users.push(p);
    }
  };
  walk(app);
  assert.deepEqual(users, []);
});

test('Mino: in the build, his own chunk (under 25 KB compressed), named only by the host’s @defer', (t) => {
  const dist = join(app, '..', '..', 'dist', 'web', 'browser');
  const index = join(dist, 'index.html');
  if (!existsSync(index) || statSync(index).mtimeMs < statSync(join(app, 'companion', 'mino.ts')).mtimeMs) {
    t.skip('no fresh build: npm run build first');
    return;
  }
  const files = readdirSync(dist).filter((f) => f.endsWith('.js'));
  const text = (f: string) => readFileSync(join(dist, f), 'utf8');
  // a word only his scenes use
  const mino = files.filter((f) => text(f).includes('chevalet-portrait'));
  assert.equal(mino.length, 1, 'one chunk: ' + mino.join(', '));
  const chunk = mino[0];
  assert.ok(!chunk.startsWith('main'), 'not in the main bundle');
  // index.html lists every chunk in its import map (integrity hashes), but must not load or preload this one
  const html = readFileSync(index, 'utf8');
  assert.ok(!new RegExp(`(src|href)="[^"]*${chunk.replace(/[.-]/g, '\\$&')}"`).test(html), 'not loaded or preloaded by index.html');
  const size = gzipSync(readFileSync(join(dist, chunk))).length;
  assert.ok(size < 25 * 1024, `${size} bytes compressed`);
  const refs = files.filter((f) => f !== chunk && text(f).includes(chunk));
  assert.ok(refs.length > 0, 'loaded by someone');
  for (const f of refs) {
    const s = text(f);
    const all = s.split(chunk).length - 1;
    const dynamic = (s.match(new RegExp(`import\\(["'\`]\\./${chunk.replace(/[.-]/g, '\\$&')}["'\`]\\)`, 'g')) || []).length;
    assert.equal(dynamic, all, `${f} loads it only on demand`);
    assert.ok(s.includes('nr-companion'), `${f} is the host`);
  }
});
