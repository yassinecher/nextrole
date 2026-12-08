/**
 * Text in two directions (Arabic with French, English, numbers, links). The page stays French and
 * left to right; a piece of Arabic inside takes its own direction from its first strong letter
 * (dir="auto", or unicode-bidi: plaintext in styles.css), and values put inside a sentence are isolated
 * so that their own letters and punctuation never move the words around them.
 *
 * Pure functions, no Angular: tested with `node --test web/src/app/core/bidi.test.ts`.
 */

/** Hebrew, Arabic, Syriac, Thaana, NKo… and the Arabic presentation forms. */
const RTL = /[֐-ࣿיִ-﷿ﹰ-﻿]/;
/** A letter that sets a direction: Latin, Greek, Cyrillic… or a right-to-left one. */
const STRONG = /[A-Za-zÀ-ɏͰ-ϿЀ-ӿḀ-ỿ]|[֐-ࣿיִ-﷿ﹰ-﻿]/;

/** Unicode isolates: first strong isolate, left-to-right isolate, pop directional isolate. */
export const FSI = '⁨';
export const LRI = '⁦';
export const PDI = '⁩';

export type Dir = 'rtl' | 'ltr';

/** Does the text hold any right-to-left letter? */
export function hasRtl(text: string | null | undefined): boolean {
  return !!text && RTL.test(text);
}

/**
 * The direction of a text from its first strong letter, as dir="auto" does (rules P2 and P3 of the
 * bidi algorithm). What sits inside isolates is skipped. Null when there is no letter at all (« 42 »).
 */
export function strongDir(text: string | null | undefined): Dir | null {
  if (!text) return null;
  let depth = 0;
  for (const ch of text) {
    if (ch === FSI || ch === LRI || ch === '⁧') depth++;
    else if (ch === PDI) depth = Math.max(0, depth - 1);
    else if (depth === 0 && STRONG.test(ch)) return RTL.test(ch) ? 'rtl' : 'ltr';
  }
  return null;
}

/** The direction, or the fallback when the text has no letter. */
export function dirOf(text: string | null | undefined, fallback: Dir = 'ltr'): Dir {
  return strongDir(text) ?? fallback;
}

/** A value put inside a sentence, in a place where no <bdi> fits (a title, a placeholder, a toast). */
export function isolate(value: string | number | null | undefined): string {
  const v = value === null || value === undefined ? '' : String(value);
  return v ? FSI + v + PDI : '';
}

/** Links, e-mail addresses, numbers with their signs and units: always read left to right. */
const LTR_RUNS = new RegExp(
  [
    String.raw`https?:\/\/[^\s<>"'«»()]+[^\s<>"'«»().,;:!?،؛]`, // a link, without the punctuation that ends a sentence
    String.raw`www\.[^\s<>"'«»()]+[^\s<>"'«»().,;:!?،؛]`,
    String.raw`[\w.+-]+@[\w-]+(?:\.[\w-]+)+`, // an e-mail
    String.raw`[+]?\d[\d\s./:%,-]*\d%?`, // 2024-2026, +216 22 333 444, 10:30, 3,5 %
  ].join('|'),
  'g',
);

/**
 * Text that holds Arabic: each link, address and number becomes a left-to-right island, so that
 * « https://a.tn/x » or « 2024-2026 » never come out reversed. Text without Arabic comes back as it is.
 */
export function protect(text: string | null | undefined): string {
  if (!text) return '';
  if (!hasRtl(text)) return text;
  return text.replace(LTR_RUNS, (run) => (/^\d+$/.test(run) ? run : LRI + run + PDI));
}

/** Takes the isolate marks out again (to copy, to compare, to count letters). */
export function unprotect(text: string): string {
  return text.replace(/[⁦-⁩]/g, '');
}

/** The languages of nextrole read right to left: Arabic (fusha) and Tunisian Derja. */
export function isRtlLang(lang: string | null | undefined): boolean {
  return lang === 'ar' || lang === 'tn' || !!lang?.startsWith('ar-');
}

/** The lang attribute of a language code of nextrole: « tn » is Tunisian Arabic. */
export function langTag(lang: string | null | undefined): string | null {
  if (!lang) return null;
  return lang === 'tn' ? 'ar-TN' : lang;
}
