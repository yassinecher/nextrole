import { Component, DestroyRef, ElementRef, afterNextRender, computed, inject, input, output, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Icon } from '../../core/icons';

/** A code waits this long before another one can leave (EmailCodes, in account). */
const WAIT_SECONDS = 60;

/** « Renvoyer un code », once a minute. The page that uses it calls `restart()` when a code has just left. */
@Component({
  selector: 'nr-code-again',
  template: `
    <p class="b13 c-sec" style="margin: 0" aria-live="polite">Rien reçu&nbsp;? Regardez dans les courriers indésirables.
      @if (left()) { <span>Nouveau code possible dans {{ left() }}&nbsp;s.</span> }
      @else { <button class="lnk" type="button" [disabled]="busy()" (click)="again.emit()">Renvoyer un code</button> }</p>
  `,
  styles: `.lnk { border: 0; padding: 0; background: none; color: var(--text-brand, #173a2c); font: 600 13px/18px var(--font); text-decoration: underline; cursor: pointer; }`,
})
export class CodeAgain {
  readonly busy = input(false);
  readonly again = output();
  private readonly sentAt = signal(Date.now());
  private readonly now = signal(Date.now());
  protected readonly left = computed(() => Math.max(0, WAIT_SECONDS - Math.floor((this.now() - this.sentAt()) / 1000)));

  constructor() {
    const timer = setInterval(() => this.now.set(Date.now()), 1000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  restart(): void {
    this.sentAt.set(Date.now());
    this.now.set(Date.now());
  }
}

/** The second step of the sign-up, and of a sign-in whose address is not confirmed: the 6 digits sent by e-mail. */
@Component({
  selector: 'nr-code-step',
  imports: [FormsModule, Icon, CodeAgain],
  styles: `.code input { font: 600 22px/28px var(--font); letter-spacing: 6px; }`,
  template: `
    <form style="width: 100%; display: flex; flex-direction: column; gap: 22px" (ngSubmit)="send()" novalidate>
      <div style="display: flex; flex-direction: column; gap: 8px">
        <h2 class="d28">Tapez le code</h2>
        <p class="b14 c-sec">Nous l’avons envoyé à <b dir="ltr" style="overflow-wrap: anywhere">{{ email() }}</b>. Il marche pendant 10 minutes.</p>
      </div>
      @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      <label class="field"><span class="lbl">Code à 6 chiffres</span>
        <span class="input code" [class.is-invalid]="error()"><input type="text" name="code" dir="ltr" inputmode="numeric" autocomplete="one-time-code"
          maxlength="7" [(ngModel)]="code" required /></span></label>
      <button class="btn btn-primary btn-lg btn-block" type="submit" [disabled]="busy() || !ready()">{{ busy() ? 'Un instant…' : 'Ouvrir mon compte' }}</button>
      <nr-code-again [busy]="busy()" (again)="again.emit()" />
      <button class="btn btn-ghost" type="button" (click)="back.emit()"><svg nrIcon="arrow-left" class="ic-14"></svg>Changer d’adresse</button>
    </form>
  `,
})
export class CodeStep {
  readonly email = input.required<string>();
  readonly busy = input(false);
  readonly error = input('');
  /** The six digits, without the spaces a paste may bring. */
  readonly entered = output<string>();
  readonly again = output();
  readonly back = output();
  private readonly timer = viewChild(CodeAgain);
  protected code = '';

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    afterNextRender(() => host.querySelector('input')?.focus());
  }

  /** Another code has just left: the old one is worth nothing any more. */
  restart(): void {
    this.code = '';
    this.timer()?.restart();
  }

  protected ready(): boolean {
    return /^\d{6}$/.test(digits(this.code));
  }

  protected send(): void {
    if (!this.busy() && this.ready()) this.entered.emit(digits(this.code));
  }
}

export function digits(s: string): string {
  return s.replace(/\s/g, '');
}
