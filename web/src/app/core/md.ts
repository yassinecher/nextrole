import { NgTemplateOutlet } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { langTag } from './bidi';
import { parse } from './markdown';

/**
 * An AI answer in markdown, in any language: each block takes its own direction (Arabic right to
 * left, code left to right), lists and tables follow it. Drawn with bindings only, never innerHTML.
 *   <nr-md [text]="answer" lang="ar" />
 */
@Component({
  selector: 'nr-md',
  imports: [NgTemplateOutlet],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'md', '[attr.lang]': 'tag()' },
  styles: `
    :host { display: flex; flex-direction: column; gap: 10px; min-width: 0; overflow-wrap: anywhere; font: 400 13px/20px var(--font); color: var(--text-primary) }
    p, h2, h3, h4, h5, ul, ol, blockquote, pre, table { margin: 0 }
    h2 { font: 700 16px/22px var(--font) } h3 { font: 700 14px/20px var(--font) } h4, h5 { font: 600 13px/20px var(--font) }
    ul, ol { padding-inline-start: 20px; display: flex; flex-direction: column; gap: 4px }
    blockquote { padding-inline-start: 12px; border-inline-start: 3px solid var(--border-strong); color: var(--text-secondary) }
    pre { direction: ltr; unicode-bidi: isolate; text-align: left; overflow-x: auto; padding: 10px 12px; border-radius: 8px; background: #f3f5f3;
      font: 400 12px/18px ui-monospace, SFMono-Regular, Consolas, monospace; white-space: pre }
    code { direction: ltr; unicode-bidi: isolate; padding: 1px 4px; border-radius: 4px; background: #f3f5f3; font: 400 12px/18px ui-monospace, SFMono-Regular, Consolas, monospace }
    pre code { padding: 0; background: none }
    .tw { max-width: 100%; overflow-x: auto }
    table { border-collapse: collapse; min-width: 50% }
    th, td { padding: 6px 10px; border: 1px solid var(--border-default); text-align: start; vertical-align: top }
    th { background: var(--bg-subtle); font-weight: 600 }
    .c { text-align: center } .e { text-align: end }
    hr { width: 100%; border: 0; border-top: 1px solid var(--border-default); margin: 4px 0 }
    a { overflow-wrap: anywhere }
  `,
  template: `
    <ng-template #inl let-nodes>
      @for (n of nodes; track $index) {
        @switch (n.k) {
          @case ('text') {{{ n.t }}}
          @case ('b') {<strong><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: n.c }" /></strong>}
          @case ('i') {<em><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: n.c }" /></em>}
          @case ('code') {<code dir="ltr">{{ n.t }}</code>}
          @case ('a') {<a [href]="n.href" target="_blank" rel="noopener noreferrer nofollow"><bdi><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: n.c }" /></bdi></a>}
        }
      }
    </ng-template>
    <ng-template #blocks let-list>
      @for (b of list; track $index) {
        @switch (b.k) {
          @case ('p') { <p [dir]="b.dir"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: b.c }" /></p> }
          @case ('h') {
            @switch (b.level) {
              @case (1) { <h2 [dir]="b.dir"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: b.c }" /></h2> }
              @case (2) { <h3 [dir]="b.dir"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: b.c }" /></h3> }
              @case (3) { <h4 [dir]="b.dir"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: b.c }" /></h4> }
              @default { <h5 [dir]="b.dir"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: b.c }" /></h5> }
            }
          }
          @case ('list') {
            @if (b.ordered) {
              <ol [dir]="b.dir" [start]="b.start">@for (it of b.items; track $index) { <li dir="auto"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: it }" /></li> }</ol>
            } @else {
              <ul [dir]="b.dir">@for (it of b.items; track $index) { <li dir="auto"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: it }" /></li> }</ul>
            }
          }
          @case ('quote') { <blockquote [dir]="b.dir"><ng-container [ngTemplateOutlet]="blocks" [ngTemplateOutletContext]="{ $implicit: b.c }" /></blockquote> }
          @case ('code') { <pre dir="ltr" [attr.data-lang]="b.lang || null"><code>{{ b.t }}</code></pre> }
          @case ('table') {
            <div class="tw"><table [dir]="b.dir">
              <thead><tr>@for (h of b.head; track $index) { <th [class.c]="b.align[$index] === 'center'" [class.e]="b.align[$index] === 'end'"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: h }" /></th> }</tr></thead>
              <tbody>@for (r of b.rows; track $index) { <tr>@for (c of r; track $index) { <td [class.c]="b.align[$index] === 'center'" [class.e]="b.align[$index] === 'end'"><ng-container [ngTemplateOutlet]="inl" [ngTemplateOutletContext]="{ $implicit: c }" /></td> }</tr> }</tbody>
            </table></div>
          }
          @case ('hr') { <hr /> }
        }
      }
    </ng-template>
    <ng-container [ngTemplateOutlet]="blocks" [ngTemplateOutletContext]="{ $implicit: tree() }" />
  `,
})
export class Md {
  readonly text = input<string | null | undefined>('');
  /** The language the text is written in, when known (fr, en, ar, tn…). */
  readonly lang = input<string | null>(null);
  protected readonly tree = computed(() => parse(this.text()));
  protected readonly tag = computed(() => langTag(this.lang()));
}
