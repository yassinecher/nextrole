import { NgTemplateOutlet } from '@angular/common';
import { Component, DestroyRef, ElementRef, OnDestroy, afterNextRender, afterRenderEffect, computed, inject, input, output, signal, viewChild } from '@angular/core';
import { CvItem, CvSection, CvTree, Lang, Text, pick } from './model';
import { designOf, fontCss } from './cv-templates';

const escape = (s: string) => s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!);

/** A text with its **bold** parts, escaped first: only <b> can come out of it. */
export const rich = (s: string) => escape(s).replace(/\*\*(.+?)\*\*/g, '<b>$1</b>');

/** Words written in lower case on purpose (tools, brands): never given a capital. */
const LOWER_NAMES = new Set(['npm', 'pnpm', 'yarn', 'git', 'kubectl', 'webpack', 'vite', 'macos', 'ios', 'ipad', 'iphone', 'ebay', 'jquery', 'bash', 'zsh']);
/** Abbreviations a full stop does not end a sentence after. */
const ABBREVIATIONS = new Set(['etc', 'ex', 'cf', 'env', 'approx', 'e.g', 'i.e', 'vs', 'n°', 'p', 'av', 'apr', 'j.-c', 'm', 'mme', 'dr', 'st']);

/** The word gets a capital: it is all lower case and not a name written that way (« npm », « node.js »). */
function capWord(word: string): string {
  const bare = word.replace(/[^\p{L}\p{N}.]/gu, '');
  if (!bare || bare !== bare.toLowerCase() || !/^\p{Ll}/u.test(bare) || bare.includes('.') || LOWER_NAMES.has(bare)) return word;
  const i = word.search(/\p{Ll}/u);
  return word.slice(0, i) + word[i].toUpperCase() + word.slice(i + 1);
}

/**
 * Each sentence starts with a capital: the first word of the text and the first word after « . »,
 * « ! » or « ? » (not after an abbreviation). Names written in lower case keep their case; the rest
 * of the text is never changed.
 */
export function sentenceCase(s: string): string {
  const out = s.replace(/^(\s*(?:\*\*)?["«(\s]*)(\S+)/u, (_, lead: string, w: string) => lead + capWord(w));
  return out.replace(/(\S+)( ?[.!?])(\s+(?:\*\*)?["«(]?)(\S+)/gu, (all, before: string, mark: string, gap: string, w: string) => {
    const prev = (before + (mark === '.' ? '' : mark)).replace(/^\W+/u, '').toLowerCase();
    if (mark === '.' && (ABBREVIATIONS.has(prev) || /^\p{L}$/u.test(prev) || /\d$/.test(prev))) return all;
    return before + mark + gap + capWord(w);
  });
}

/** One A4 page at 96 dpi: 794 × 1123 px. */
export const A4_WIDTH = 794;
export const A4_HEIGHT = 1123;
/** The height pages are filled to: a little under A4, so a printed page never spills onto a blank one. */
const PAGE_FILL = 1118;

/** Small line icons (24 × 24, stroke), drawn in the sheet so they print as they show. */
const ICONS: Record<string, string> = {
  mail: 'M4 6h16v12H4z M4 7l8 6 8-6',
  phone: 'M6 3h4l2 5-3 2a11 11 0 0 0 5 5l2-3 5 2v4a2 2 0 0 1-2 2A17 17 0 0 1 4 5a2 2 0 0 1 2-2z',
  pin: 'M12 21s-7-6.2-7-11a7 7 0 0 1 14 0c0 4.8-7 11-7 11z M9.5 10a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0',
  link: 'M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1 M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1',
  jobs: 'M4 8h16v11H4z M9 8V5h6v3 M4 13h16',
  projects: 'M8 8l-4 4 4 4 M16 8l4 4-4 4',
  education: 'M2 9l10-5 10 5-10 5z M6 11v5c3 2 9 2 12 0v-5',
  skills: 'M12 3l2.8 5.7 6.2.9-4.5 4.4 1 6.2L12 17.3 6.5 20.2l1-6.2L3 9.6l6.2-.9z',
  lines: 'M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0 M3 12h18 M12 3c3 3 3 15 0 18 M12 3c-3 3-3 15 0 18',
  other: 'M8 6h12 M8 12h12 M8 18h12 M4 6h.01 M4 12h.01 M4 18h.01',
};

/** What pages are cut between: the summary, one item (the first of a section carries its title), the footnote. */
interface Block { key: string; side: boolean; kind: 'sum' | 'item' | 'fn'; s?: CvSection; i?: CvItem; head: boolean }
/** One page: its blocks in the main column and on the side; wide: the main column takes the whole width. */
interface Page { main: Block[]; side: Block[]; wide: boolean }
interface Cut { main: string[]; side: string[]; wide: boolean }

/**
 * The CV as it prints: one language, one of 12 templates (lot CV-2) with its colour, font, size,
 * margins, spacing, columns, icons and photo. Hidden items and empty sections are left out.
 *
 * The CV is laid out in real A4 pages: every block is measured, then pages are filled block by block.
 * A page is cut between two items, never inside one, and a section title stays with its first item.
 * The same pages show in the preview and print (one sheet per page), so the PDF is the preview.
 */
@Component({
  selector: 'nr-cv-sheet',
  imports: [NgTemplateOutlet],
  template: `
    @let t = tree();
    @let d = design();
    <div class="doc">
      @for (pg of pages(); track $index; let k = $index) {
        <article [class]="classes()" [style]="vars()" [attr.lang]="lang()" [attr.aria-label]="pages().length > 1 ? 'Page ' + (k + 1) : null">
          @if (k === 0) { <ng-container *ngTemplateOutlet="head" /> } @else { <ng-container *ngTemplateOutlet="running; context: { $implicit: k }" /> }
          @if (two() && !pg.wide) {
            <div class="two">
              <div class="cs">@for (b of pg.side; track b.key; let f = $first) { <ng-container *ngTemplateOutlet="blk; context: { $implicit: b, first: f }" /> }</div>
              <div class="cm">@for (b of pg.main; track b.key; let f = $first) { <ng-container *ngTemplateOutlet="blk; context: { $implicit: b, first: f }" /> }</div>
            </div>
          } @else {
            <div class="one">@for (b of pg.main; track b.key; let f = $first) { <ng-container *ngTemplateOutlet="blk; context: { $implicit: b, first: f }" /> }</div>
          }
        </article>
      }
    </div>

    <!-- The same blocks, out of sight, to measure them; never printed. -->
    <div class="measure" aria-hidden="true">
      <article #ruler [class]="classes() + ' ruler'" [style]="vars()" [attr.lang]="lang()">
        <div data-m="head"><ng-container *ngTemplateOutlet="head" /></div>
        <div data-m="running"><ng-container *ngTemplateOutlet="running; context: { $implicit: 1 }" /></div>
        @if (two()) {
          <div class="two">
            <div class="cs" data-m="side">@for (b of sideBlocks(); track b.key) { <ng-container *ngTemplateOutlet="blk; context: { $implicit: b, first: false }" /> }</div>
            <div class="cm" data-m="main">@for (b of mainBlocks(); track b.key) { <ng-container *ngTemplateOutlet="blk; context: { $implicit: b, first: false }" /> }</div>
          </div>
        }
        <div class="one" data-m="wide">@for (b of mainBlocks(); track b.key) { <ng-container *ngTemplateOutlet="blk; context: { $implicit: b, first: false }" /> }</div>
      </article>
    </div>

    <ng-template #head>
      <header class="hd">
        @if (showPhoto()) { <img class="photo" [src]="photo()" alt="" /> }
        <div class="hx">
          <h1>{{ p(t.header.name) || 'Votre nom' }}</h1>
          @if (p(t.header.title)) { <p class="ti">{{ cap(t.header.title) }}</p> }
          @if (contact().length) {
            <p class="ct">
              @for (c of contact(); track $index) {
                <span class="ci">@if (d.icons) {<svg viewBox="0 0 24 24" aria-hidden="true"><path [attr.d]="icon(c.k)" /></svg>}{{ c.t }}</span>
              }
            </p>
          }
        </div>
      </header>
    </ng-template>

    <ng-template #running let-k>
      <p class="rh"><span>{{ p(t.header.name) }}</span><span>{{ k + 1 }} / {{ pages().length }}</span></p>
    </ng-template>

    <ng-template #blk let-b let-first="first">
      <div class="blk" [class.sec]="b.head || b.kind !== 'item'" [class.first]="first" [class.cont]="!b.head && b.kind === 'item'" [class.line]="isLine(b)" [attr.data-k]="b.key">
        @switch (b.kind) {
          @case ('sum') { <p class="sum" [innerHTML]="html(t.summary)"></p> }
          @case ('fn') { <p class="fn">{{ p(t.footnote) }}</p> }
          @default {
            @let s = b.s;
            @let i = b.i;
            @if (b.head) {
              <h2>@if (d.icons) {<svg viewBox="0 0 24 24" aria-hidden="true"><path [attr.d]="icon(s.type)" /></svg>}<span>{{ cap(s.title) }}</span></h2>
            }
            <div class="bd">
              @switch (s.type) {
                @case ('skills') {
                  <p class="skl">@if (p(i.label)) {<b>{{ cap(i.label) + " :" }}</b>}<span class="tl">{{ (p(i.label) ? " " : "") + terms(i) }}</span></p>
                }
                @case ('lines') { <p class="ln" [innerHTML]="html(i.text)"></p> }
                @case ('paragraph') { <p class="ln" [innerHTML]="html(i.text)"></p> }
                @case ('bullets') { <ul class="ul1"><li [innerHTML]="html(i.text)"></li></ul> }
                @case ('education') {
                  <div class="it">
                    <div class="rw"><b class="nm">{{ cap(i.degree) || cap(i.title) }}</b><span class="dt">{{ p(i.date) }}</span></div>
                    @if (where(i)) { <div class="wh">{{ where(i) }}</div> }
                    @if (p(i.text)) { <p class="tx" [innerHTML]="html(i.text)"></p> }
                  </div>
                }
                @default {
                  <div class="it">
                    <div class="rw"><b class="nm">{{ cap(i.title) || cap(i.name) }}</b><span class="dt">{{ p(i.date) }}</span></div>
                    @if (p(i.where)) { <div class="wh">{{ p(i.where) }}</div> }
                    @if (p(i.text)) { <p class="tx" [innerHTML]="html(i.text)"></p> }
                    @if (bullets(i).length) {
                      <ul>@for (bl of bullets(i); track bl.id) { <li [innerHTML]="html(bl.text)"></li> }</ul>
                    }
                    @if (terms(i)) { <div class="tm">{{ terms(i) }}</div> }
                  </div>
                }
              }
            </div>
          }
        }
      </div>
    </ng-template>
  `,
  styles: `
    :host { display: block; }
    /* Text colours: --ink 15:1 and --muted 7.5:1 on white, still above 6:1 on the tints; the accent is 5:1 at least (cv-templates.ts). */
    .sheet { --accent: #2f7053; --font: Inter, system-ui, sans-serif; --fs: 14.67px; --px: 54px; --py: 46px; --sp: 1;
      --ink: #1b2420; --muted: #48544e; --rule: color-mix(in srgb, var(--accent) 45%, #fff); --tint: color-mix(in srgb, var(--accent) 7%, #fff);
      position: relative; width: 794px; height: 1123px; overflow: hidden; box-sizing: border-box; padding: var(--py) var(--px); background: #fff;
      color: var(--ink); font: 400 var(--fs)/1.42 var(--font); text-align: start; -webkit-print-color-adjust: exact; print-color-adjust: exact;
      font-kerning: normal; hyphens: manual; overflow-wrap: break-word; }
    .doc { display: flex; flex-direction: column; gap: 20px; }
    .doc .sheet { box-shadow: 0 1px 2px rgba(24, 44, 37, .08), 0 8px 20px rgba(24, 44, 37, .1); }
    /* Body text 10.5, 11 or 11.5 pt once printed. */
    .sz-s { --fs: 14px; } .sz-l { --fs: 15.33px; }
    .mg-narrow { --px: 40px; --py: 34px; } .mg-wide { --px: 72px; --py: 60px; }
    .sp-tight { --sp: .7; } .sp-airy { --sp: 1.35; }
    p { margin: 0; }
    svg { width: 1em; height: 1em; flex: none; fill: none; stroke: currentColor; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }

    /* Header */
    .hd { display: flex; align-items: center; gap: 20px; padding-bottom: calc(12px * var(--sp) + 4px); }
    .hx { flex: 1; min-width: 0; }
    .photo { flex: none; width: 96px; height: 96px; object-fit: cover; border-radius: 50%; }
    .hd h1 { margin: 0; font: 700 2.05em/1.1 var(--font); letter-spacing: -0.01em; color: var(--ink); }
    .hd .ti { margin-top: 4px; font-size: 1.12em; line-height: 1.3; font-weight: 600; color: var(--accent); }
    .hd .ct { display: flex; flex-wrap: wrap; align-items: center; row-gap: 2px; margin-top: 7px; font-size: .9em; color: var(--muted); }
    .ci { display: inline-flex; align-items: center; gap: 5px; white-space: nowrap; }
    .ci svg { color: var(--accent); }
    .ci + .ci::before { content: '|'; margin: 0 9px; color: var(--rule); }
    .sheet.icons .ci + .ci::before { content: ''; margin: 0 7px; }
    .rh { display: flex; justify-content: space-between; padding-bottom: 6px; margin-bottom: calc(6px * var(--sp)); border-bottom: 1px solid var(--rule);
      font-size: .85em; color: var(--muted); }

    /* Blocks: a section starts with more room above it; the first block of a column has none. */
    .blk { display: flow-root; padding-top: calc(9px * var(--sp)); }
    .blk.sec { padding-top: calc(16px * var(--sp) + 2px); }
    .blk.cont.line { padding-top: calc(3px * var(--sp)); }
    .blk.first { padding-top: 0; }
    h2 { display: flex; align-items: center; gap: 7px; margin: 0 0 calc(6px * var(--sp) + 2px); padding-bottom: 3px; font: 700 1.1em/1.25 var(--font);
      color: var(--accent); border-bottom: 1px solid var(--rule); }
    .rw { display: flex; justify-content: space-between; gap: 14px; align-items: baseline; }
    .nm { font-weight: 700; font-size: 1.02em; }
    .dt { flex: none; font-size: .88em; color: var(--muted); white-space: nowrap; }
    .wh { margin-top: 1px; font-size: .94em; font-style: italic; color: var(--muted); }
    .tx { margin-top: 2px; }
    .tm { margin-top: 3px; font-size: .88em; color: var(--muted); }
    ul { margin: calc(3px * var(--sp)) 0 0; padding-inline-start: 1.15em; }
    li { margin-top: calc(2px * var(--sp)); padding-inline-start: 2px; }
    li::marker { color: var(--accent); }
    .ul1 { margin: 0; }
    .ul1 li { margin: 0; }
    .skl b { font-weight: 700; }
    .sum b, .tx b, li b, .ln b { font-weight: 700; color: var(--ink); }
    .fn { font-size: .85em; color: var(--muted); }

    /* Two columns: skills and languages on the side. */
    .two { display: grid; grid-template-columns: 214px minmax(0, 1fr); gap: 26px; }
    .cs { align-self: start; padding: 14px; border-radius: 8px; background: var(--tint); }
    .cs .skl b { display: block; }
    .cs .skl .tl { display: block; }

    /* The ruler: the same sheet, laid out without a page height, out of sight. */
    .measure { position: absolute; left: -10000px; top: 0; width: 794px; visibility: hidden; pointer-events: none; }
    .ruler { height: auto; overflow: visible; }
    .ruler > [data-m] { display: flow-root; }

    /* Minimal: no rule, the text first. */
    .tpl-minimal h2 { border: 0; padding: 0; color: var(--ink); font-size: 1.14em; }
    .tpl-minimal .hd h1 { font-weight: 600; }
    .tpl-minimal .hd .ti { color: var(--muted); font-weight: 500; }
    .tpl-minimal .blk.sec { padding-top: calc(20px * var(--sp) + 2px); }
    .tpl-minimal .cs { background: none; padding: 0; }

    /* Entreprise: a bar under the name, titles on a light band. */
    .tpl-corporate .hd { margin-bottom: calc(4px * var(--sp)); border-bottom: 3px solid var(--accent); }
    .tpl-corporate h2 { padding: 4px 9px; border: 0; border-inline-start: 3px solid var(--accent); background: var(--tint); }

    /* Direction: centred header, serif. */
    .tpl-executive .hd { text-align: center; }
    .tpl-executive .hd .ct { justify-content: center; }
    .tpl-executive .hd .ti { color: var(--ink); font-style: italic; font-weight: 400; }
    .tpl-executive h2 { color: var(--ink); border-bottom: 1.5px solid var(--accent); letter-spacing: .02em; }

    /* Créatif: a colour band, white text on the accent (5:1 at least). */
    .tpl-creative .hd { margin: calc(-1 * var(--py)) calc(-1 * var(--px)) calc(14px * var(--sp)); padding: calc(var(--py) - 6px) var(--px) 22px; background: var(--accent); color: #fff; }
    .tpl-creative .hd h1, .tpl-creative .hd .ti, .tpl-creative .hd .ct, .tpl-creative .ci svg { color: #fff; }
    .tpl-creative .ci + .ci::before { color: #fff; }
    .tpl-creative .photo { border: 3px solid #fff; }
    .tpl-creative h2 { display: block; border: 0; padding: 0; }
    .tpl-creative h2 svg { vertical-align: -2px; margin-inline-end: 6px; }
    .tpl-creative h2::after { content: ''; display: block; width: 32px; height: 3px; margin-top: 4px; background: var(--accent); }

    /* Technique: a bar under the header, tools in a fixed font. */
    .tpl-technical .hd { margin-bottom: calc(4px * var(--sp)); border-bottom: 3px solid var(--accent); }
    .tpl-technical .tm, .tpl-technical .skl .tl { font-family: ui-monospace, Consolas, 'Liberation Mono', Menlo, monospace; font-size: .84em; }

    /* Académique: centred header, serif, plain rules. */
    .tpl-academic .hd { text-align: center; }
    .tpl-academic .hd .ct { justify-content: center; }
    .tpl-academic .hd .ti { color: var(--ink); font-weight: 400; }
    .tpl-academic h2 { border-bottom-color: var(--ink); }

    /* ATS: black titles, nothing else. */
    .tpl-ats .hd .ti { color: var(--ink); }
    .tpl-ats h2 { color: var(--ink); border-bottom-color: var(--ink); }
    .tpl-ats .wh { font-style: normal; }
    .tpl-ats li::marker { color: var(--ink); }

    /* Hôtellerie et restauration: titles in a pill, white on the accent. */
    .tpl-hospitality h2 { display: inline-flex; padding: 3px 12px; border: 0; border-radius: 999px; background: var(--accent); color: #fff; font-size: 1em; }
    .tpl-hospitality .cs { border-radius: 14px; }

    /* Commerce et service client: a bar before titles, results in colour. */
    .tpl-sales h2 { padding: 0 0 0 9px; border: 0; border-inline-start: 4px solid var(--accent); }
    .tpl-sales .sum b, .tpl-sales li b { color: var(--accent); }

    /* International: contact details on the right, one per line. */
    .tpl-international .hx { display: grid; grid-template-columns: minmax(0, 1fr) auto; column-gap: 24px; align-items: start; }
    .tpl-international .hx > :not(.ct) { grid-column: 1; }
    .tpl-international .hd .ct { grid-column: 2; grid-row: 1 / span 2; flex-direction: column; align-items: flex-end; margin-top: 2px; text-align: end; }
    .tpl-international .ci + .ci::before { display: none; }
    .tpl-international h2::before { content: ''; width: 8px; height: 8px; flex: none; background: var(--accent); }

    /* Européen: section titles in a column on the left. */
    .tpl-european .hd { padding-inline-start: 14px; border-inline-start: 5px solid var(--accent); margin-bottom: calc(6px * var(--sp)); }
    .tpl-european .photo { border-radius: 4px; width: 88px; height: 108px; }
    .tpl-european .one .blk { padding-inline-start: 168px; position: relative; }
    .tpl-european .one h2 { position: absolute; inset-inline-start: 0; width: 150px; margin: 0; padding: 0; border: 0; justify-content: flex-end; text-align: end; font-size: 1em; }
    .tpl-european .one h2 svg { display: none; }

    @media print {
      .doc { gap: 0; }
      .doc .sheet { width: 210mm; height: 297mm; box-shadow: none; break-after: page; }
      .doc .sheet:last-child { break-after: auto; }
      .measure { display: none; }
    }
  `,
})
export class CvSheet {
  readonly tree = input.required<CvTree>();
  readonly lang = input<Lang>('fr');
  /** The candidate's photo as a data URL; shown only when the design asks for it. */
  readonly photo = input<string | null>(null);

  private readonly ruler = viewChild<ElementRef<HTMLElement>>('ruler');

  /** The design as the server keeps it: an old or partial design gets its defaults. */
  protected readonly design = computed(() => designOf(this.tree().design));
  protected readonly classes = computed(() => {
    const d = this.design();
    return `sheet tpl-${d.template} c${this.two() ? 2 : 1} sz-${d.size} mg-${d.margins} sp-${d.spacing}${d.icons ? ' icons' : ''}`;
  });
  protected readonly vars = computed(() => ({ '--accent': this.design().color, '--font': fontCss(this.design().font) }));
  protected readonly showPhoto = computed(() => this.design().photo && !!this.photo()?.startsWith('data:image/'));

  protected readonly visible = computed(() => this.tree().sections.filter((s) => !this.hidden(s.id) && this.items(s).length));
  private readonly isSide = (s: CvSection) => s.type === 'skills' || s.type === 'lines';
  /** Two columns only when there is something for each. */
  protected readonly two = computed(() => this.design().columns === 2 && this.visible().some(this.isSide) && this.visible().some((s) => !this.isSide(s)));

  protected readonly blocks = computed<Block[]>(() => {
    const t = this.tree();
    const two = this.two();
    const out: Block[] = [];
    if (this.p(t.summary)) out.push({ key: 'sum', side: false, kind: 'sum', head: false });
    for (const s of this.visible()) {
      this.items(s).forEach((i, n) => out.push({ key: `${s.id}:${i.id}`, side: two && this.isSide(s), kind: 'item', s, i, head: n === 0 }));
    }
    if (this.p(t.footnote)) out.push({ key: 'fn', side: false, kind: 'fn', head: false });
    return out;
  });
  protected readonly mainBlocks = computed(() => this.blocks().filter((b) => !b.side));
  protected readonly sideBlocks = computed(() => this.blocks().filter((b) => b.side));

  /** Where the pages are cut, from the last measure; null before the first one. */
  private readonly cuts = signal<Cut[] | null>(null);
  protected readonly pages = computed<Page[]>(() => {
    const byKey = new Map(this.blocks().map((b) => [b.key, b]));
    const cuts = this.cuts();
    if (!cuts?.length) return [{ main: this.mainBlocks(), side: this.sideBlocks(), wide: false }];
    const placed = new Set<string>();
    const pages = cuts.map((c) => {
      const take = (keys: string[]) => keys.map((k) => byKey.get(k)).filter((b): b is Block => !!b && !placed.has(b.key) && !!placed.add(b.key));
      return { main: take(c.main), side: take(c.side), wide: c.wide };
    });
    // A block not measured yet goes on the last page until the next measure.
    const last = pages[pages.length - 1];
    for (const b of this.blocks()) if (!placed.has(b.key)) (b.side ? last.side : last.main).push(b);
    return pages;
  });
  /** How many A4 pages the CV takes, after each measure. */
  readonly pagesChange = output<number>();
  private told = 0;

  protected readonly contact = computed(() => {
    const h = this.tree().header;
    const links = (h.links ?? []).map((l) => ({ k: 'link', t: this.p(l.label) || l.url.replace(/^https?:\/\//, '') }));
    return [{ k: 'pin', t: this.p(h.location) }, { k: 'mail', t: this.p(h.email) }, { k: 'phone', t: this.p(h.phone) }, ...links]
      .filter((x) => x.t.trim());
  });

  constructor() {
    // Measures after each render where the content or the look changed, and once the fonts are there.
    afterRenderEffect(() => {
      this.blocks();
      this.classes();
      this.vars();
      this.showPhoto();
      this.measure();
    });
    const destroyed = inject(DestroyRef);
    afterNextRender(() => {
      void document.fonts?.ready.then(() => this.measure());
      // A sheet first shown in a hidden tab has no height yet: measured when it appears.
      const ruler = this.ruler()?.nativeElement;
      if (!ruler) return;
      const seen = new ResizeObserver(() => this.measure());
      seen.observe(ruler);
      destroyed.onDestroy(() => seen.disconnect());
    });
  }

  /** Fills the pages block by block from the ruler's heights; a block too tall for a page stays whole. */
  private measure(): void {
    const ruler = this.ruler()?.nativeElement;
    if (!ruler?.offsetWidth) return;
    const style = getComputedStyle(ruler);
    const room = PAGE_FILL - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom);
    const part = (name: string) => ruler.querySelector(`[data-m="${name}"]`) as HTMLElement | null;
    const heights = (name: string) => {
      const out = new Map<string, { h: number; gap: number }>();
      part(name)?.querySelectorAll<HTMLElement>(':scope > [data-k]').forEach((el) =>
        out.set(el.dataset['k']!, { h: el.offsetHeight + 0.5, gap: parseFloat(getComputedStyle(el).paddingTop) || 0 }));
      return out;
    };
    const head = part('head')?.offsetHeight ?? 0;
    const running = part('running')?.offsetHeight ?? 0;
    const roomOf = (k: number) => room - (k === 0 ? head : running);

    const fill = (keys: string[], size: (key: string, k: number) => { h: number; gap: number }) => {
      const pages: string[][] = [[]];
      let used = 0;
      for (const key of keys) {
        const k = pages.length - 1;
        const m = size(key, k);
        const h = pages[k].length ? m.h : m.h - m.gap;
        if (pages[k].length && used + h > roomOf(k) + 0.5) {
          pages.push([key]);
          used = m.h - m.gap;
        } else {
          pages[k].push(key);
          used += h;
        }
      }
      return pages;
    };
    const two = this.two();
    const wide = heights('wide');
    const narrow = two ? heights('main') : wide;
    const sideHeights = two ? heights('side') : new Map<string, { h: number; gap: number }>();
    const side = two ? fill(this.sideBlocks().map((b) => b.key), (key) => sideHeights.get(key) ?? { h: 0, gap: 0 }) : [[]];
    // The main column is narrow on pages with a side column, and takes the whole width on the others.
    const isWide = (k: number) => !two || (k > 0 && !(side[k]?.length));
    const main = fill(this.mainBlocks().map((b) => b.key), (key, k) => (isWide(k) ? wide : narrow).get(key) ?? { h: 0, gap: 0 });
    const count = Math.max(main.length, two ? side.length : 0);
    const cuts: Cut[] = Array.from({ length: count }, (_, k) => ({ main: main[k] ?? [], side: two ? side[k] ?? [] : [], wide: two && isWide(k) }));
    if (JSON.stringify(cuts) !== JSON.stringify(this.cuts())) this.cuts.set(cuts);
    if (cuts.length !== this.told) {
      this.told = cuts.length;
      this.pagesChange.emit(cuts.length);
    }
  }

  /** A one-line item (a skill line, a language, a list entry): close to the one above. */
  protected isLine(b: Block): boolean {
    return !!b.s && b.s.type !== 'jobs' && b.s.type !== 'projects' && b.s.type !== 'education';
  }

  protected icon(k: string): string {
    return ICONS[k] ?? ICONS['other'];
  }

  protected p(t: Text | undefined): string {
    // French spacing: « 40 % », « Outils : », « 1 200 » never break across two lines.
    return pick(t, this.lang()).trim()
      .replace(/ +([%:;!?»])/g, ' $1').replace(/« +/g, '« ').replace(/(\d) (\d{3})(?!\d)/g, '$1 $2');
  }

  /** A title or a sentence, starting with a capital. */
  protected cap(t: Text | undefined): string {
    return sentenceCase(this.p(t));
  }

  /** A text with its **bold** parts, each sentence starting with a capital. */
  protected html(t: Text | undefined): string {
    return rich(sentenceCase(this.p(t)));
  }

  protected hidden(id: string): boolean {
    return !!this.tree().hidden?.[id];
  }

  protected items(s: CvSection): CvItem[] {
    return s.items.filter((i) => !this.hidden(i.id) && this.hasContent(i));
  }

  protected bullets(i: CvItem) {
    return (i.bullets ?? []).filter((b) => !this.hidden(b.id) && this.p(b.text));
  }

  protected terms(i: CvItem): string {
    return (i.terms ?? []).map((t) => this.p(t)).filter(Boolean).join(', ');
  }

  protected where(i: CvItem): string {
    return [this.p(i.school), this.p(i.place)].filter(Boolean).join(', ') || this.p(i.where);
  }

  private hasContent(i: CvItem): boolean {
    const texts = [i.title, i.name, i.degree, i.label, i.text, i.where, i.school].map((t) => this.p(t)).join('');
    return !!texts.trim() || !!i.terms?.length || !!i.bullets?.length;
  }
}

/** The pages scaled to the width of their box, one under the other, as they print. */
@Component({
  selector: 'nr-cv-preview',
  imports: [CvSheet],
  template: `
    <div class="box" [style.height.px]="height()">
      <div class="in" [style.transform]="'scale(' + scale() + ')'">
        <nr-cv-sheet [tree]="tree()" [lang]="lang()" [photo]="photo()" (pagesChange)="pages.set($event)" />
      </div>
    </div>
  `,
  styles: `
    :host { display: block; }
    .box { position: relative; overflow: hidden; }
    .in { width: 794px; transform-origin: top left; }
  `,
})
export class CvPreview implements OnDestroy {
  readonly tree = input.required<CvTree>();
  readonly lang = input<Lang>('fr');
  readonly photo = input<string | null>(null);

  private readonly host = inject(ElementRef<HTMLElement>);
  protected readonly scale = signal(0.4);
  private readonly docHeight = signal(A4_HEIGHT);
  protected readonly height = computed(() => Math.ceil(this.docHeight() * this.scale()) + 2);
  /** How many A4 pages the CV takes. */
  readonly pages = signal(1);
  private observer: ResizeObserver | null = null;

  constructor() {
    afterNextRender(() => {
      const el = this.host.nativeElement as HTMLElement;
      const measure = () => {
        const width = el.clientWidth;
        if (width) this.scale.set(width / A4_WIDTH);
        const doc = el.querySelector('.doc') as HTMLElement | null;
        if (doc) this.docHeight.set(doc.offsetHeight);
      };
      this.observer = new ResizeObserver(measure);
      this.observer.observe(el);
      const doc = el.querySelector('.doc');
      if (doc) this.observer.observe(doc);
      measure();
    });
  }

  ngOnDestroy(): void {
    this.observer?.disconnect();
  }
}
