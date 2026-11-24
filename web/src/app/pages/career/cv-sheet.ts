import { NgTemplateOutlet } from '@angular/common';
import { Component, ElementRef, OnDestroy, afterNextRender, computed, inject, input, signal } from '@angular/core';
import { CvItem, CvSection, CvTree, Lang, Text, pick } from './model';

const escape = (s: string) => s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]!);

/** A text with its **bold** parts, escaped first: only <b> can come out of it. */
export const rich = (s: string) => escape(s).replace(/\*\*(.+?)\*\*/g, '<b>$1</b>');

/** One A4 page at 96 dpi: 794 × 1123 px. */
export const A4_WIDTH = 794;
export const A4_HEIGHT = 1123;

/**
 * The CV as it prints: one language, one of three templates (Original, Classique, Compact). Hidden
 * items and empty sections are left out. The same sheet serves the preview and the PDF.
 */
@Component({
  selector: 'nr-cv-sheet',
  imports: [NgTemplateOutlet],
  template: `
    @let t = tree();
    @let l = lang();
    <article [class]="'sheet tpl-' + t.design.template" [attr.lang]="l">
      <header class="hd">
        <h1>{{ p(t.header.name) || 'Votre nom' }}</h1>
        @if (p(t.header.title)) { <p class="ti">{{ p(t.header.title) }}</p> }
        @if (contact()) { <p class="ct">{{ contact() }}</p> }
      </header>
      @if (t.design.template === 'compact') {
        <div class="two">
          <div class="side">
            @for (s of sideSections(); track s.id) { <ng-container *ngTemplateOutlet="sec; context: { $implicit: s }" /> }
          </div>
          <div class="body">
            @if (p(t.summary)) { <p class="sum" [innerHTML]="rich(p(t.summary))"></p> }
            @for (s of mainSections(); track s.id) { <ng-container *ngTemplateOutlet="sec; context: { $implicit: s }" /> }
          </div>
        </div>
      } @else {
        @if (p(t.summary)) { <p class="sum" [innerHTML]="rich(p(t.summary))"></p> }
        @for (s of visible(); track s.id) { <ng-container *ngTemplateOutlet="sec; context: { $implicit: s }" /> }
      }
      @if (p(t.footnote)) { <p class="fn">{{ p(t.footnote) }}</p> }
      @if (pageLine()) { <i class="pg" aria-hidden="true"></i> }
    </article>

    <ng-template #sec let-s>
      <section>
        <h2>{{ p(s.title) }}</h2>
        @switch (s.type) {
          @case ('skills') {
            @for (i of items(s); track i.id) {
              <p class="sk">@if (p(i.label)) {<b>{{ p(i.label) }} :</b>}{{ (p(i.label) ? ' ' : '') + terms(i) }}</p>
            }
          }
          @case ('lines') {
            @for (i of items(s); track i.id) { <p class="ln" [innerHTML]="rich(p(i.text))"></p> }
          }
          @case ('paragraph') {
            @for (i of items(s); track i.id) { <p class="ln" [innerHTML]="rich(p(i.text))"></p> }
          }
          @case ('bullets') {
            <ul>@for (i of items(s); track i.id) { <li [innerHTML]="rich(p(i.text))"></li> }</ul>
          }
          @case ('education') {
            @for (i of items(s); track i.id) {
              <div class="it">
                <div class="rw"><b>{{ p(i.degree) || p(i.title) }}</b><span class="dt">{{ p(i.date) }}</span></div>
                @if (where(i)) { <div class="wh">{{ where(i) }}</div> }
                @if (p(i.text)) { <p class="tx" [innerHTML]="rich(p(i.text))"></p> }
              </div>
            }
          }
          @default {
            @for (i of items(s); track i.id) {
              <div class="it">
                <div class="rw"><b>{{ p(i.title) || p(i.name) }}</b><span class="dt">{{ p(i.date) }}</span></div>
                @if (p(i.where)) { <div class="wh">{{ p(i.where) }}</div> }
                @if (p(i.text)) { <p class="tx" [innerHTML]="rich(p(i.text))"></p> }
                @if (i.bullets?.length) {
                  <ul>@for (b of i.bullets; track b.id) { @if (!hidden(b.id)) { <li [innerHTML]="rich(p(b.text))"></li> } }</ul>
                }
                @if (terms(i)) { <div class="tm">{{ terms(i) }}</div> }
              </div>
            }
          }
        }
      </section>
    </ng-template>
  `,
  styles: `
    :host { display: block; }
    .sheet { position: relative; width: 794px; min-height: 1123px; box-sizing: border-box; padding: 48px 56px; background: #fff;
      color: #182c25; font: 400 13px/1.45 Inter, system-ui, sans-serif; text-align: left; }
    p { margin: 0; }
    .hd h1 { margin: 0; font: 700 26px/1.15 Inter, system-ui, sans-serif; letter-spacing: -0.01em; }
    .hd .ti { margin-top: 4px; font-size: 15px; font-weight: 500; color: #2f7053; }
    .hd .ct { margin-top: 8px; font-size: 12px; color: #4a5751; }
    .sum { margin-top: 16px; }
    section { margin-top: 18px; break-inside: avoid-page; }
    h2 { margin: 0 0 8px; padding-bottom: 4px; font: 700 12px/1.2 Inter, system-ui, sans-serif; letter-spacing: .08em; text-transform: uppercase;
      color: #2f7053; border-bottom: 1px solid #dfe6e1; }
    .it { margin-top: 10px; break-inside: avoid; }
    .it:first-of-type { margin-top: 0; }
    .rw { display: flex; justify-content: space-between; gap: 12px; align-items: baseline; }
    .rw b { font-weight: 600; }
    .dt { flex: none; font-size: 12px; color: #4a5751; }
    .wh, .tm { font-size: 12px; color: #4a5751; }
    .tm { margin-top: 3px; font-size: 11.5px; }
    .tx { margin-top: 2px; }
    ul { margin: 4px 0 0; padding-left: 18px; }
    li { margin: 2px 0; }
    .sk, .ln { margin: 2px 0; }
    .fn { margin-top: 18px; font-size: 11px; color: #4a5751; }
    .pg { position: absolute; left: 0; right: 0; top: 1123px; border-top: 2px dashed #e3c27a; }
    .tpl-classique { font-family: Georgia, 'Times New Roman', serif; color: #111; }
    .tpl-classique .hd { text-align: center; }
    .tpl-classique .hd h1 { font-family: Georgia, 'Times New Roman', serif; font-weight: 700; }
    .tpl-classique .hd .ti { color: #111; font-style: italic; }
    .tpl-classique .hd .ct, .tpl-classique .dt, .tpl-classique .wh, .tpl-classique .tm { color: #333; }
    .tpl-classique h2 { font-family: Georgia, 'Times New Roman', serif; color: #111; letter-spacing: .12em; border-bottom: 1.5px solid #111; }
    .tpl-compact { padding: 36px 40px; font-size: 12px; }
    .tpl-compact .hd { padding-bottom: 12px; border-bottom: 3px solid #2f7053; }
    .tpl-compact .two { display: grid; grid-template-columns: 210px minmax(0, 1fr); gap: 26px; margin-top: 16px; }
    .tpl-compact .side { align-self: start; padding: 14px; border-radius: 8px; background: #f3f6f4; }
    .tpl-compact .side section:first-child, .tpl-compact .body > :first-child { margin-top: 0; }
    .tpl-compact .side .sk b { display: block; }
    @media print { .pg { display: none; } .sheet { min-height: 0; padding-top: 0; padding-bottom: 0; } }
  `,
})
export class CvSheet {
  readonly tree = input.required<CvTree>();
  readonly lang = input<Lang>('fr');
  /** The dashed line where the first page ends (preview only). */
  readonly pageLine = input(false);

  protected readonly rich = rich;

  protected readonly visible = computed(() => this.tree().sections.filter((s) => !this.hidden(s.id) && this.items(s).length));
  protected readonly sideSections = computed(() => this.visible().filter((s) => s.type === 'skills' || s.type === 'lines'));
  protected readonly mainSections = computed(() => this.visible().filter((s) => s.type !== 'skills' && s.type !== 'lines'));
  protected readonly contact = computed(() => {
    const h = this.tree().header;
    const links = (h.links ?? []).map((l) => this.p(l.label) || l.url.replace(/^https?:\/\//, ''));
    return [this.p(h.location), this.p(h.email), this.p(h.phone), ...links].filter((x) => x.trim()).join(' · ');
  });

  protected p(t: Text | undefined): string {
    return pick(t, this.lang()).trim();
  }

  protected hidden(id: string): boolean {
    return !!this.tree().hidden?.[id];
  }

  protected items(s: CvSection): CvItem[] {
    return s.items.filter((i) => !this.hidden(i.id) && this.hasContent(i));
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

/** The sheet scaled to the width of its box, with the end of page 1 marked. */
@Component({
  selector: 'nr-cv-preview',
  imports: [CvSheet],
  template: `
    <div class="box" [style.height.px]="height()">
      <div class="in" [style.transform]="'scale(' + scale() + ')'">
        <nr-cv-sheet [tree]="tree()" [lang]="lang()" [pageLine]="true" />
      </div>
    </div>
  `,
  styles: `
    :host { display: block; }
    .box { position: relative; overflow: hidden; border: 1px solid #e2e8e3; border-radius: 6px; box-shadow: 0 6px 16px rgba(24, 44, 37, .08); background: #fff; }
    .in { width: 794px; transform-origin: top left; }
  `,
})
export class CvPreview implements OnDestroy {
  readonly tree = input.required<CvTree>();
  readonly lang = input<Lang>('fr');

  private readonly host = inject(ElementRef<HTMLElement>);
  protected readonly scale = signal(0.4);
  private readonly sheetHeight = signal(A4_HEIGHT);
  protected readonly height = computed(() => Math.ceil(Math.max(A4_HEIGHT, this.sheetHeight()) * this.scale()));
  private observer: ResizeObserver | null = null;

  constructor() {
    afterNextRender(() => {
      const el = this.host.nativeElement as HTMLElement;
      const measure = () => {
        const width = el.clientWidth;
        if (width) this.scale.set(width / A4_WIDTH);
        const sheet = el.querySelector('.sheet') as HTMLElement | null;
        if (sheet) this.sheetHeight.set(sheet.offsetHeight);
      };
      this.observer = new ResizeObserver(measure);
      this.observer.observe(el);
      const sheet = el.querySelector('.in');
      if (sheet) this.observer.observe(sheet);
      measure();
    });
  }

  ngOnDestroy(): void {
    this.observer?.disconnect();
  }
}
