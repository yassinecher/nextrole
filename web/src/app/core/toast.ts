import { Component, Injectable, inject, signal } from '@angular/core';
import { Icon } from './icons';

interface Toast {
  id: number;
  text: string;
  error: boolean;
}

/** Short notices at the bottom right: « Enregistré », or an error message. */
@Injectable({ providedIn: 'root' })
export class Toaster {
  readonly items = signal<Toast[]>([]);
  private next = 1;

  ok(text: string): void {
    this.push(text, false);
  }

  error(text: string): void {
    this.push(text, true);
  }

  private push(text: string, error: boolean): void {
    const id = this.next++;
    this.items.update((list) => [...list.slice(-3), { id, text, error }]);
    setTimeout(() => this.items.update((list) => list.filter((t) => t.id !== id)), error ? 7000 : 3500);
  }
}

@Component({
  selector: 'nr-toasts',
  imports: [Icon],
  template: `
    <div class="toasts" aria-live="polite">
      @for (t of toaster.items(); track t.id) {
        <div class="toast" [style.background]="t.error ? '#8f1f18' : null" [attr.role]="t.error ? 'alert' : 'status'">
          <svg [nrIcon]="t.error ? 'info' : 'check'" class="c-lime"></svg>{{ t.text }}</div>
      }
    </div>
  `,
})
export class Toasts {
  protected readonly toaster = inject(Toaster);
}
