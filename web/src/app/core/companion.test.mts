// node --test web/src/app/core/*.test.mts
// Mino, the little character, is on every page of the platform, signed in or not (user, 2026-12-14). Only the two PDF
// pages go without him: they are documents to print.
// Fails if a page is added without him, if a section of a space has no corner of its own, if anything but the host can load
// his file, or if that file grows past 25 KB.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gzipSync } from 'node:zlib';
import { BEHAVIORS, CORNER, PAGE_CTX, SECTION_CTX } from '../companion/scenes.ts';

const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, '..');
const routes = readFileSync(join(app, 'app.routes.ts'), 'utf8').replace(/\r/g, '');

/** The pages out of the three spaces and how he behaves there (the scope board of the approved design). */
const PUBLIC = {
  '': 'accueil',
  connexion: 'dort',
  inscription: 'dort',
  'mot-de-passe-oublie': 'dort',
  'a-propos': 'calme',
  aide: 'calme',
  confidentialite: 'calme',
  'compte-ferme': 'calme',
  'devenir-coach': 'accueil',
  'paiement/retour': 'calme',
  '**': 'perdu',
};
/** Pages to print: a PDF, never him on it. */
const PAPER = ['cv/imprimer', 'pro/releve'];
const SPACES = { app: 'candidate', pro: 'coach', admin: 'admin' };
/** Their home has the corner of the home page; so have the few sections with nothing better. */
const HERO = ['', 'ia', 'codes'];

/** The block of a space in the routes file: its head, then its pages. */
const block = (space: string) => {
  const start = routes.indexOf(`    path: '${space}',`);
  assert.ok(start > 0, `the ${space} space`);
  const all = routes.slice(start, routes.indexOf('\n  },', start));
  const cut = all.indexOf('children: [');
  return { head: all.slice(0, cut), pages: all.slice(cut) };
};
const pathOf = (line: string) => line.match(/path:\s*'([^']*)'/)?.[1];

test('Mino: on every page out of the spaces, except the two PDF pages', () => {
  const found: Record<string, string | undefined> = {};
  for (const line of routes.split('\n')) {
    // a page of the top level, on its own line; a redirect has no page
    if (!/^  \{ path: /.test(line) || !line.includes('loadComponent') || line.includes('aide/demandes/:id')) continue;
    if (routes.indexOf(line) < routes.indexOf('export const routes')) continue;
    found[pathOf(line)!] = line.match(/companion:\s*'(\w+)'/)?.[1];
  }
  for (const p of PAPER) {
    assert.ok(p in found, p);
    assert.equal(found[p], undefined, p);
    delete found[p];
  }
  assert.deepEqual(found, PUBLIC);
});

test('Mino: the three spaces hand him down to all their pages, each section with its corner', () => {
  for (const [space, name] of Object.entries(SPACES)) {
    const { head, pages } = block(space);
    assert.ok(head.includes(`data: { space: '${name}', companion: 'espace' }`), `${space} has him`);
    assert.ok(!pages.includes('companion:'), `no page of ${space} says otherwise`);
    const sections = pages.split('\n').filter((l) => l.includes('loadComponent')).map((l) => (pathOf(l) ?? '').split('/')[0]);
    assert.ok(sections.length > 5);
    for (const s of sections) assert.ok(SECTION_CTX[s] || HERO.includes(s), `${space}/${s} has no corner: add it to SECTION_CTX`);
  }
  // a page takes the flag of its space because the router hands a parent's data down
  assert.match(readFileSync(join(app, 'app.config.ts'), 'utf8'), /paramsInheritanceStrategy: 'always'/);
});

test('Mino: each part of the platform has its object and at least one scene of its own', () => {
  for (const ctx of new Set([...Object.values(SECTION_CTX), ...Object.values(PAGE_CTX), 'hero'])) {
    const item = CORNER[ctx];
    assert.ok(item, `${ctx} has an object`);
    assert.ok(BEHAVIORS.some((b) => b.need === item && (b.ctx ?? b.only ?? []).includes(ctx)), `${ctx} has a scene with its object (${item})`);
  }
});

test('Mino: one host, the same signed in or not; his file loaded apart', () => {
  const host = readFileSync(join(here, 'companion.ts'), 'utf8');
  assert.match(host, /@defer/);
  assert.ok(!host.includes('./auth'), 'he does not depend on who is signed in');
  // no other file of the app imports his files: they stay out of the main bundle and of the pages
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
