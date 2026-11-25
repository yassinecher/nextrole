import { Component, computed, input, model } from '@angular/core';
import { Icon } from './icons';

/** The items of one page (pages count from 0). */
export function pageOf<T>(items: readonly T[], page: number, size: number): T[] {
  // A filter may leave fewer pages than the one shown: the last page then.
  const last = Math.max(0, Math.ceil(items.length / size) - 1);
  const p = Math.min(Math.max(0, page), last);
  return items.slice(p * size, p * size + size);
}

/**
 * « Précédent · Page 2 sur 5 · Suivant », under a list. Hidden when everything fits on one page.
 * The page is a two-way binding: [(page)]="page".
 */
@Component({
  selector: 'nr-pager',
  imports: [Icon],
  styles: `
    .pager { display: flex; align-items: center; justify-content: center; gap: 10px; flex-wrap: wrap; padding: 4px 0; }
    .pager .info { font: 500 13px/18px inherit; color: var(--text-secondary, #5f6b63); min-width: 120px; text-align: center; }
  `,
  template: `
    @if (pages() > 1) {
      <nav class="pager" [attr.aria-label]="label()">
        <button class="btn btn-secondary btn-sm" type="button" [disabled]="current() === 0" (click)="go(current() - 1)">
          <svg nrIcon="arrow-left" class="ic-14"></svg>Précédent</button>
        <span class="info" aria-live="polite">Page {{ current() + 1 }} sur {{ pages() }} · {{ total() }} au total</span>
        <button class="btn btn-secondary btn-sm" type="button" [disabled]="current() >= pages() - 1" (click)="go(current() + 1)">
          Suivant<svg nrIcon="arrow-right" class="ic-14"></svg></button>
      </nav>
    }
  `,
})
export class Pager {
  readonly total = input.required<number>();
  readonly size = input(20);
  readonly label = input('Pages');
  readonly page = model(0);
  protected readonly pages = computed(() => Math.max(1, Math.ceil(this.total() / this.size())));
  protected readonly current = computed(() => Math.min(Math.max(0, this.page()), this.pages() - 1));

  protected go(p: number): void {
    this.page.set(Math.max(0, Math.min(p, this.pages() - 1)));
    // Back to the top of the list, not the bottom of the page.
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }
}
