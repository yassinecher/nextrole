// Turns physical CSS directions (left/right) into logical ones (inline-start/end) in the web app's
// styles, so that a right-to-left block (Arabic) mirrors by itself. In a left-to-right page nothing moves.
// Usage: node scripts/logical-css.mjs [--check]   (--check: only lists what is left, exit 1 if any)
import { readFileSync, writeFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../web/src/', import.meta.url));
const check = process.argv.includes('--check');

const files = [];
(function walk(dir) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p);
    else if (/\.(css|ts)$/.test(name) && !/\.spec\.ts$|\.test\.ts$/.test(name)) files.push(p);
  }
})(root);

const side = (s) => (s === 'left' ? 'start' : 'end');
const value = String.raw`(?:-?[\d.]+(?:px|%|em|rem|vw|vh)?|auto|calc\([^;"}]*\)|var\([^;"}]*\)|min\([^;"}]*\)|max\([^;"}]*\))`;

const rules = [
  // margin-left / padding-right / border-left-color …
  [/\b(margin|padding|border)-(left|right)\b/g, (_, p, s) => `${p}-inline-${side(s)}`],
  [/\bborder-(top|bottom)-(left|right)-radius\b/g, (_, v, s) => `border-${v === 'top' ? 'start' : 'end'}-${side(s)}-radius`],
  [/\btext-align:\s*(left|right)\b/g, (_, s) => `text-align: ${side(s)}`],
  [/\bfloat:\s*(left|right)\b/g, (_, s) => `float: inline-${side(s)}`],
  [/\bclear:\s*(left|right)\b/g, (_, s) => `clear: inline-${side(s)}`],
  // left: 0; right: -4px  (CSS only: a value with a unit, and a ; " or } after it)
  [new RegExp(String.raw`(^|[\s;{"'])(left|right):\s*(${value})(\s*(?:!important)?\s*[;"}'])`, 'gm'),
    (_, pre, s, v, post) => `${pre}inset-inline-${side(s)}: ${v}${post}`],
];

// Kept physical on purpose: an element pushed off screen to be measured.
const keep = [/left:\s*-10000px/];

let changed = 0;
const left = [];
for (const file of files) {
  const src = readFileSync(file, 'utf8');
  let out = src;
  for (const [re, fn] of rules) {
    out = out.replace(re, (...m) => (keep.some((k) => k.test(m[0])) ? m[0] : fn(...m)));
  }
  if (out !== src) {
    changed++;
    if (!check) writeFileSync(file, out);
    else left.push(file);
  }
}
if (check) {
  if (left.length) {
    console.log('Physical left/right still in:\n' + left.join('\n'));
    process.exit(1);
  }
  console.log('No physical left/right left.');
} else {
  console.log(`${changed} files changed.`);
}
