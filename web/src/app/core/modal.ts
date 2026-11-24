import { afterNextRender, Component, ElementRef, inject, input, model, output, signal } from '@angular/core';
import { messageOf } from './api';
import { Icon } from './icons';

/**
 * A dialog over the page: Échap, the cross or a click beside it closes it. The first field gets the
 * focus; the element that opened it gets it back on close.
 */
@Component({
  selector: 'nr-modal',
  imports: [Icon],
  host: { '(document:keydown.escape)': 'closed.emit()' },
  template: `
    <div class="scrim fixed" (click)="closed.emit()">
      <div class="modal" role="dialog" aria-modal="true" [attr.aria-label]="title()" [style.max-width.px]="width()"
           (click)="$event.stopPropagation()">
        <div class="row between">
          <h2 class="h18">{{ title() }}</h2>
          <button class="ib ib-ghost ib-sm" type="button" aria-label="Fermer" (click)="closed.emit()"><svg nrIcon="x"></svg></button>
        </div>
        <ng-content />
      </div>
    </div>
  `,
})
export class Modal {
  readonly title = input.required<string>();
  readonly width = input(560);
  readonly closed = output<void>();

  private readonly host = inject(ElementRef<HTMLElement>);
  private readonly opener = document.activeElement as HTMLElement | null;

  constructor() {
    afterNextRender(() => {
      const box = this.host.nativeElement as HTMLElement;
      const first = box.querySelector<HTMLElement>('input:not([type=hidden]), select, textarea')
        ?? box.querySelector<HTMLElement>('.modal button:not([aria-label=Fermer])');
      first?.focus();
    });
  }

  ngOnDestroy(): void {
    this.opener?.focus?.();
  }
}

/** A question before an action that cannot be undone. */
export interface Ask {
  title: string;
  text: string;
  confirm: string;
  danger?: boolean;
  run: () => Promise<unknown>;
}

/** <nr-confirm [(ask)]="ask" />: shows the question while ask() is set, runs it on « confirm ». */
@Component({
  selector: 'nr-confirm',
  imports: [Modal],
  template: `
    @if (ask(); as a) {
      <nr-modal [title]="a.title" [width]="460" (closed)="close()">
        <p class="b13 c-sec">{{ a.text }}</p>
        @if (error()) {
          <p class="callout danger" role="alert">{{ error() }}</p>
        }
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-ghost" type="button" (click)="close()">Annuler</button>
          <button class="btn" [class.btn-danger]="a.danger" [class.btn-primary]="!a.danger" type="button"
                  [disabled]="busy()" (click)="go(a)">{{ a.confirm }}</button>
        </div>
      </nr-modal>
    }
  `,
})
export class Confirm {
  readonly ask = model<Ask | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected close(): void {
    this.error.set('');
    this.ask.set(null);
  }

  protected async go(a: Ask): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      await a.run();
      this.ask.set(null);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
