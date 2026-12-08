import { Component, ElementRef, afterRenderEffect, input, model, viewChild } from '@angular/core';
import { Lang, segments } from './model';

/** What the box holds, the bold words written **like this** (spaces stay outside the stars). */
function read(node: Node, bold = false): string {
  let out = '';
  node.childNodes.forEach((c) => {
    if (c.nodeType === Node.TEXT_NODE) {
      const t = c.textContent ?? '';
      out += bold && t.trim() ? t.replace(/^(\s*)([\s\S]*?)(\s*)$/, '$1**$2**$3') : t;
    } else if (c instanceof HTMLElement) {
      out += read(c, bold || c.tagName === 'B' || c.tagName === 'STRONG' || Number(c.style.fontWeight) >= 600);
    }
  });
  return out.replace(/\*{4}/g, '');
}

/** One paragraph of the CV, the bold words in bold. Enter adds no line: a CV text is one paragraph. */
@Component({
  selector: 'nr-rich',
  host: { class: 'rich' },
  styles: `
    :host { display: block; position: relative; flex: 1; min-width: 0 }
    .t { min-height: 40px; outline: 0; white-space: pre-wrap; overflow-wrap: anywhere; font: 400 13px/20px var(--font); color: var(--text-primary); cursor: text }
    .t:empty::before { content: attr(data-hint); color: var(--text-secondary) }
    .g { display: none; position: absolute; inset-inline-end: -4px; top: -40px; align-items: center; gap: 6px; height: 26px; padding: 0 10px; border: 1px solid var(--border-strong);
      border-radius: 6px; background: #fff; color: var(--text-primary); font: 600 12px/1 var(--font); cursor: pointer }
    :host(:focus-within) .g { display: inline-flex }
    .g:hover { background: var(--bg-brand-soft) }
  `,
  template: `
    <div #box class="t" contenteditable="true" role="textbox" aria-multiline="true" spellcheck="true" [attr.lang]="lang()" [attr.aria-label]="label()"
         [attr.data-hint]="hint()" (input)="typed()" (beforeinput)="check($event)" (keydown.enter)="$event.preventDefault()"
         (paste)="paste($event)" (drop)="$event.preventDefault()" (blur)="show()"></div>
    <button class="g" type="button" title="Sélectionnez des mots, puis cliquez ici (ou Ctrl + B)" (mousedown)="$event.preventDefault()" (click)="bold()"><b>G</b>Gras</button>
  `,
})
export class Rich {
  readonly text = model.required<string>();
  readonly label = input('');
  readonly hint = input('');
  readonly max = input(400);
  readonly lang = input<Lang>('fr');
  private readonly box = viewChild.required<ElementRef<HTMLElement>>('box');

  constructor() {
    // Written again only when the text comes from elsewhere: while typing, the caret stays where it is.
    afterRenderEffect(() => {
      if (read(this.box().nativeElement) !== this.text()) this.show();
    });
  }

  protected show(): void {
    this.box().nativeElement.replaceChildren(...segments(this.text()).map((s) => {
      if (!s.b) return document.createTextNode(s.t);
      const b = document.createElement('b');
      b.textContent = s.t;
      return b;
    }));
  }

  protected typed(): void {
    const el = this.box().nativeElement;
    const text = read(el);
    if (!text) el.replaceChildren();
    this.text.set(text);
  }

  /** Only bold is kept, and the text stays within its limit. */
  protected check(e: InputEvent): void {
    const format = e.inputType.startsWith('format') && e.inputType !== 'formatBold';
    if (format || (e.inputType.startsWith('insert') && (e.data?.length ?? 0) > this.room())) e.preventDefault();
  }

  protected paste(e: ClipboardEvent): void {
    e.preventDefault();
    const text = (e.clipboardData?.getData('text/plain') ?? '').replace(/\s+/g, ' ').slice(0, Math.max(0, this.room()));
    if (text) document.execCommand('insertText', false, text);
  }

  protected bold(): void {
    document.execCommand('bold');
    this.typed();
  }

  private room(): number {
    return this.max() - read(this.box().nativeElement).length + (document.getSelection()?.toString().length ?? 0);
  }
}
