import { Component, ElementRef, computed, inject, input, output, signal } from '@angular/core';
import { Icon } from '../../core/icons';

export interface FilterOption { value: string; label: string; count: number }

/**
 * One filter of the offers page, as job sites show it: a button « Contrat ▾ » that opens a short
 * list of the values that have offers, with their number. When a value is picked, the button shows
 * it and a ✕ takes it away.
 */
@Component({
  selector: 'nr-filter-menu',
  imports: [Icon],
  host: { '(document:click)': 'outside($event)', '(document:keydown.escape)': 'open.set(false)' },
  styles: `
    :host { position: relative; display: inline-flex; }
    .pill { display: inline-flex; align-items: center; gap: 6px; height: 36px; padding: 0 12px; border: 1px solid var(--border-strong);
      border-radius: var(--r-full); background: var(--bg-surface, #fff); font: 600 13px/16px var(--font); color: var(--text-primary);
      cursor: pointer; white-space: nowrap; }
    .pill:hover { border-color: var(--text-secondary); }
    .pill:focus-visible, .x:focus-visible, .menu button:focus-visible { outline: none; box-shadow: var(--ring); }
    .pill.on { background: var(--bg-brand-soft); border-color: var(--border-brand); color: var(--text-brand); padding-inline-end: 34px; }
    .x { position: absolute; inset-inline-end: 6px; top: 6px; display: inline-flex; align-items: center; justify-content: center; width: 24px; height: 24px;
      border: 0; border-radius: var(--r-full); background: none; color: var(--text-brand); cursor: pointer; }
    .x:hover { background: rgba(0, 0, 0, .06); }
    .menu { position: absolute; top: calc(100% + 6px); inset-inline-start: 0; z-index: 30; min-width: 220px; max-height: 320px; overflow-y: auto; padding: 6px;
      background: var(--bg-surface, #fff); border: 1px solid var(--border-default); border-radius: var(--r-md); box-shadow: var(--sh-overlay); }
    .menu button { display: flex; align-items: center; justify-content: space-between; gap: 16px; width: 100%; padding: 9px 10px; border: 0;
      border-radius: var(--r-sm); background: none; font: 400 13px/18px var(--font); color: var(--text-primary); text-align: start; cursor: pointer; }
    .menu button:hover { background: var(--bg-muted); }
    .menu button[aria-selected='true'] { font-weight: 600; color: var(--text-brand); background: var(--bg-brand-soft); }
    .n { color: var(--text-secondary); font-variant-numeric: tabular-nums; }
    .none { margin: 0; padding: 9px 10px; font: 400 13px/18px var(--font); color: var(--text-secondary); }
  `,
  template: `
    <button type="button" class="pill" [class.on]="!!value()" aria-haspopup="listbox" [attr.aria-expanded]="open()" (click)="open.set(!open())">
      {{ value() ? current() : label() }}@if (!value()) { <svg nrIcon="chevron-down" class="ic-12"></svg> }</button>
    @if (value()) {
      <button type="button" class="x" [attr.aria-label]="'Enlever le filtre ' + label() + ' : ' + current()" (click)="pick('')">
        <svg nrIcon="x" class="ic-12"></svg></button>
    }
    @if (open()) {
      <div class="menu" role="listbox" [attr.aria-label]="label()">
        <button type="button" role="option" [attr.aria-selected]="!value()" (click)="pick('')"><span>{{ allLabel() }}</span></button>
        @for (o of options(); track o.value) {
          <button type="button" role="option" [attr.aria-selected]="o.value === value()" (click)="pick(o.value)">
            <span>{{ o.label }}</span><span class="n">{{ o.count }}</span></button>
        } @empty {
          <p class="none">Aucune offre avec ces filtres</p>
        }
      </div>
    }
  `,
})
export class FilterMenu {
  readonly label = input.required<string>();
  readonly allLabel = input('Toutes');
  readonly options = input<FilterOption[]>([]);
  readonly value = input('');
  readonly picked = output<string>();
  protected readonly open = signal(false);
  private readonly el = inject(ElementRef<HTMLElement>);
  protected readonly current = computed(() => this.options().find((o) => o.value === this.value())?.label ?? this.value());

  protected pick(v: string): void {
    this.open.set(false);
    if (v !== this.value()) this.picked.emit(v);
  }

  protected outside(e: Event): void {
    if (this.open() && !this.el.nativeElement.contains(e.target as Node)) this.open.set(false);
  }
}
