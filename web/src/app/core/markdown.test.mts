// node --test web/src/app/core/*.test.mts
import { registerHooks } from 'node:module';
import { test } from 'node:test';
import assert from 'node:assert/strict';

registerHooks({
  resolve(spec, ctx, next) {
    try {
      return next(spec, ctx);
    } catch (e) {
      if (spec.startsWith('.')) return next(spec + '.ts', ctx);
      throw e;
    }
  },
});

const { parse, inline, safeHref } = await import('./markdown');
const { LRI, PDI } = await import('./bidi');

const AR_ANSWER = [
  '## نصائح للمقابلة',
  '',
  'يمكنك تحسين CV الخاص بك باستخدام AI.',
  '',
  '- اذكر مشروع **Spring Boot** الذي أنجزته في 2025.',
  '- راجع الرابط https://thenextrole.tech/app/cv قبل المقابلة.',
  '',
  '1. قدّم نفسك',
  '2. Parlez de vos projets',
  '',
  '```java',
  'int score = 42; // يبقى من اليسار إلى اليمين',
  '```',
  '',
  '| المهارة | المستوى |',
  '|---|:---:|',
  '| Angular | 4/5 |',
  '| Docker | 3/5 |',
].join('\n');

test('an Arabic answer: every block right to left, code left to right', () => {
  const b = parse(AR_ANSWER);
  assert.deepEqual(b.map((x) => x.k), ['h', 'p', 'list', 'list', 'code', 'table']);
  const [h, p, ul, ol, code, table] = b as any[];
  assert.equal(h.dir, 'rtl');
  assert.equal(h.level, 2);
  assert.equal(p.dir, 'rtl');
  assert.equal(p.c[0].t, 'يمكنك تحسين CV الخاص بك باستخدام AI.');
  assert.equal(ul.dir, 'rtl');
  assert.equal(ul.ordered, false);
  assert.equal(ul.items.length, 2);
  assert.equal(ul.items[0][1].k, 'b');
  assert.equal(ol.ordered, true);
  assert.equal(ol.dir, 'rtl', 'a list takes the direction of its first item');
  assert.equal(code.k, 'code');
  assert.equal(code.lang, 'java');
  assert.ok(code.t.includes('int score = 42;'));
  assert.equal(table.dir, 'rtl');
  assert.deepEqual(table.align, ['start', 'center']);
  assert.equal(table.rows.length, 2);
  assert.equal(table.rows[0][0][0].t, 'Angular');
});

test('links in Arabic text: a real link, without the full stop', () => {
  const [ul] = parse('- راجع الرابط https://thenextrole.tech/app/cv. شكرا') as any[];
  const link = ul.items[0].find((n: any) => n.k === 'a');
  assert.equal(link.href, 'https://thenextrole.tech/app/cv');
});

test('numbers and e-mails are isolated inside Arabic text', () => {
  const [p] = parse('من 2024-2026 راسل contact@nextrole.tn') as any[];
  assert.ok(p.c[0].t.includes(LRI + '2024-2026' + PDI));
  assert.ok(p.c[0].t.includes(LRI + 'contact@nextrole.tn' + PDI));
});

test('French text stays left to right and untouched', () => {
  const [p] = parse('Votre **CV** est prêt : voir `cv.pdf` et _la lettre_.') as any[];
  assert.equal(p.dir, 'ltr');
  assert.deepEqual(p.c.map((n: any) => n.k), ['text', 'b', 'text', 'code', 'text', 'i', 'text']);
});

test('a French sentence that starts with Arabic words takes their direction', () => {
  const [p] = parse('« مرحبا » veut dire bonjour.') as any[];
  assert.equal(p.dir, 'rtl');
});

test('no unsafe link survives', () => {
  assert.equal(safeHref('javascript:alert(1)'), null);
  assert.equal(safeHref('data:text/html,x'), null);
  assert.equal(safeHref('https://ok.tn/a'), 'https://ok.tn/a');
  const n = inline('[clic](javascript:alert(1))');
  assert.ok(n.every((x: any) => x.k === 'text'));
});

test('snake_case words are not italic', () => {
  const n = inline('la variable user_id_key reste');
  assert.equal(n.length, 1);
  assert.equal((n[0] as any).t, 'la variable user_id_key reste');
});

test('an unclosed code block runs to the end', () => {
  const b = parse('```\nnpm run build') as any[];
  assert.equal(b[0].k, 'code');
  assert.equal(b[0].t, 'npm run build');
});

test('empty input', () => {
  assert.deepEqual(parse(''), []);
  assert.deepEqual(parse(null), []);
});
