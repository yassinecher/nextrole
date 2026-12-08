/**
 * The little markdown the AI writes (paragraphs, titles, lists, tables, quotes, code, bold, italic,
 * inline code, links) as a tree. No HTML is ever produced from the text: the component <nr-md> draws
 * the tree with Angular bindings, so a model's answer cannot inject anything.
 *
 * Each block carries its direction from its own first strong letter (Arabic → rtl), except code,
 * always left to right. Pure functions: tested with `node --test web/src/app/core/markdown.test.ts`.
 */
import { type Dir, dirOf, protect } from './bidi';

export type Inline =
  | { k: 'text'; t: string }
  | { k: 'b'; c: Inline[] }
  | { k: 'i'; c: Inline[] }
  | { k: 'code'; t: string }
  | { k: 'a'; href: string; c: Inline[] };

export type Block =
  | { k: 'p'; dir: Dir; c: Inline[] }
  | { k: 'h'; level: 1 | 2 | 3 | 4; dir: Dir; c: Inline[] }
  | { k: 'list'; ordered: boolean; start: number; dir: Dir; items: Inline[][] }
  | { k: 'quote'; dir: Dir; c: Block[] }
  | { k: 'code'; lang: string; t: string }
  | { k: 'table'; dir: Dir; head: Inline[][]; align: ('start' | 'center' | 'end')[]; rows: Inline[][][] }
  | { k: 'hr' };

/** A text's letters only, to find its direction. */
function plain(c: Inline[]): string {
  return c.map((n) => (n.k === 'text' || n.k === 'code' ? n.t : plain(n.c))).join('');
}

/** Only http(s) and mailto links are kept: « javascript: » and the like stay plain text. */
export function safeHref(href: string): string | null {
  const h = href.trim();
  return /^(https?:\/\/|mailto:)[^\s"'<>]+$/i.test(h) ? h : null;
}

const INLINE = /(`+)([\s\S]*?[^`])\1(?!`)|\*\*([\s\S]+?)\*\*|__([\s\S]+?)__|\*([^\s*][\s\S]*?)\*|_([^\s_][\s\S]*?)_(?![\p{L}\p{N}])|\[([^\]]+)\]\(([^)\s]+)\)|(https?:\/\/[^\s<>()]+[^\s<>().,;:!?،؛»])/u;

export function inline(src: string): Inline[] {
  const out: Inline[] = [];
  let rest = src;
  const text = (t: string) => {
    if (!t) return;
    const last = out[out.length - 1];
    const p = protect(t);
    if (last?.k === 'text') last.t += p;
    else out.push({ k: 'text', t: p });
  };
  while (rest) {
    const m = INLINE.exec(rest);
    if (!m) {
      text(rest);
      break;
    }
    // « l_index_de » : an underscore inside a word is not italic
    if (m[6] !== undefined && m.index > 0 && /[\p{L}\p{N}]/u.test(rest[m.index - 1])) {
      text(rest.slice(0, m.index + 1));
      rest = rest.slice(m.index + 1);
      continue;
    }
    text(rest.slice(0, m.index));
    if (m[2] !== undefined) out.push({ k: 'code', t: m[2].replace(/^ (.*) $/s, '$1') });
    else if (m[3] !== undefined || m[4] !== undefined) out.push({ k: 'b', c: inline(m[3] ?? m[4]) });
    else if (m[5] !== undefined || m[6] !== undefined) out.push({ k: 'i', c: inline(m[5] ?? m[6]) });
    else if (m[7] !== undefined) {
      const href = safeHref(m[8]);
      if (href) out.push({ k: 'a', href, c: inline(m[7]) });
      else text(m[0]);
    } else if (m[9] !== undefined) out.push({ k: 'a', href: m[9], c: [{ k: 'text', t: m[9] }] });
    rest = rest.slice(m.index + m[0].length);
  }
  return out;
}

const FENCE = /^ {0,3}(`{3,}|~{3,})\s*([\w+#.-]*)\s*$/;
const HEADING = /^ {0,3}(#{1,6})\s+(.*?)\s*#*\s*$/;
const BULLET = /^ {0,3}[-*+•]\s+(.*)$/;
const NUMBER = /^ {0,3}(\d{1,3})[.)]\s+(.*)$/;
const RULE = /^ {0,3}([-*_])(\s*\1){2,}\s*$/;
const QUOTE = /^ {0,3}>\s?(.*)$/;
const ROW = /^\s*\|?(.*?)\|?\s*$/;
const DIVIDER = /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/;

function cells(line: string): string[] {
  const inner = ROW.exec(line)?.[1] ?? line;
  return inner.split(/(?<!\\)\|/).map((c) => c.trim().replace(/\\\|/g, '|'));
}

export function parse(src: string | null | undefined): Block[] {
  const lines = (src ?? '').replace(/\r\n?/g, '\n').split('\n');
  const blocks: Block[] = [];
  let i = 0;
  const isStart = (l: string) =>
    FENCE.test(l) || HEADING.test(l) || BULLET.test(l) || NUMBER.test(l) || RULE.test(l) || QUOTE.test(l);
  while (i < lines.length) {
    const line = lines[i];
    if (!line.trim()) {
      i++;
      continue;
    }
    const fence = FENCE.exec(line);
    if (fence) {
      const body: string[] = [];
      i++;
      while (i < lines.length && !lines[i].trimStart().startsWith(fence[1])) body.push(lines[i++]);
      i++; // the closing fence, or the end
      blocks.push({ k: 'code', lang: fence[2], t: body.join('\n') });
      continue;
    }
    const heading = HEADING.exec(line);
    if (heading) {
      const c = inline(heading[2]);
      blocks.push({ k: 'h', level: Math.min(4, heading[1].length) as 1 | 2 | 3 | 4, dir: dirOf(plain(c)), c });
      i++;
      continue;
    }
    if (RULE.test(line)) {
      blocks.push({ k: 'hr' });
      i++;
      continue;
    }
    if (line.includes('|') && i + 1 < lines.length && DIVIDER.test(lines[i + 1])) {
      const head = cells(line);
      const align = cells(lines[i + 1]).map((c) =>
        c.startsWith(':') && c.endsWith(':') ? 'center' : c.endsWith(':') ? 'end' : 'start',
      ) as ('start' | 'center' | 'end')[];
      i += 2;
      const rows: Inline[][][] = [];
      while (i < lines.length && lines[i].includes('|') && lines[i].trim()) {
        const r = cells(lines[i++]);
        rows.push(head.map((_, n) => inline(r[n] ?? '')));
      }
      const all = [head.join(' '), ...rows.map((r) => r.map(plain).join(' '))].join(' ');
      blocks.push({ k: 'table', dir: dirOf(all), head: head.map(inline), align: head.map((_, n) => align[n] ?? 'start'), rows });
      continue;
    }
    if (QUOTE.test(line)) {
      const body: string[] = [];
      while (i < lines.length && QUOTE.test(lines[i])) body.push(QUOTE.exec(lines[i++])![1]);
      const c = parse(body.join('\n'));
      blocks.push({ k: 'quote', dir: dirOf(body.join(' ')), c });
      continue;
    }
    const bullet = BULLET.exec(line);
    const number = NUMBER.exec(line);
    if (bullet || number) {
      const ordered = !bullet;
      const re = ordered ? NUMBER : BULLET;
      const items: string[] = [];
      while (i < lines.length) {
        const m = re.exec(lines[i]);
        if (m) {
          items.push(ordered ? m[2] : m[1]);
          i++;
        } else if (lines[i].trim() && /^\s{2,}/.test(lines[i]) && items.length) {
          items[items.length - 1] += ' ' + lines[i++].trim(); // the rest of an item, indented
        } else break;
      }
      const c = items.map(inline);
      blocks.push({ k: 'list', ordered, start: ordered ? Number(number![1]) : 1, dir: dirOf(items.join(' ')), items: c });
      continue;
    }
    const body: string[] = [];
    while (i < lines.length && lines[i].trim() && !isStart(lines[i]) && !(lines[i].includes('|') && DIVIDER.test(lines[i + 1] ?? ''))) {
      body.push(lines[i++].trim());
    }
    const c = inline(body.join('\n'));
    blocks.push({ k: 'p', dir: dirOf(plain(c)), c });
  }
  return blocks;
}
