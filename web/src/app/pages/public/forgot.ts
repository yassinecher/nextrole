import { Component, ElementRef, Injector, afterNextRender, inject, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { ApiError, toApiError } from '../../core/api';
import { Auth } from '../../core/auth';
import { Icon } from '../../core/icons';
import { AuthFrame } from './auth-pages';
import { CodeAgain, digits } from './code-step';

/** « Mot de passe oublié »: the address, then the code received there with the new password. */
@Component({
  selector: 'nr-forgot',
  imports: [AuthFrame, FormsModule, RouterLink, Icon, CodeAgain],
  styles: `.code input { font: 600 22px/28px var(--font); letter-spacing: 6px; }`,
  template: `
    <nr-auth-frame asideLabel="À propos de nextrole" formLabel="Mot de passe oublié">
      <div aside style="display: flex; flex-direction: column; gap: 16px">
        <span class="ov c-lime">Votre prochain poste</span>
        <h1 class="d40" style="color: #ffffff">Ça arrive.<span class="srf" style="display: block; color: #d7f968; font-size: 48px; line-height: 52px">On reprend ici.</span></h1>
      </div>
      <form style="width: 100%; max-width: 400px; display: flex; flex-direction: column; gap: 24px" (ngSubmit)="submit()" novalidate>
        <div style="display: flex; flex-direction: column; gap: 8px">
          <h2 class="d28">Mot de passe oublié</h2>
          @if (sent()) {
            <p class="b14 c-sec">Si un compte existe avec <b dir="ltr" style="overflow-wrap: anywhere">{{ email }}</b>, un code vient de partir. Il marche pendant 10 minutes.</p>
          } @else {
            <p class="b14 c-sec">Donnez votre adresse. Nous vous envoyons un code.</p>
          }
        </div>
        @if (error(); as e) { <p class="callout danger" role="alert">{{ e.message }}</p> }
        <div style="display: flex; flex-direction: column; gap: 16px">
          @if (!sent()) {
            <label class="field"><span class="lbl">Adresse e-mail</span>
              <span class="input" [class.is-invalid]="error()?.fields?.['email']"><svg nrIcon="mail"></svg>
                <input type="email" name="email" [(ngModel)]="email" autocomplete="email" maxlength="254" required /></span>
              @if (error()?.fields?.['email']; as m) { <span class="hint err">{{ m }}</span> }
            </label>
          } @else {
            <label class="field"><span class="lbl">Code à 6 chiffres</span>
              <span class="input code" [class.is-invalid]="error()?.code === 'wrong_code'"><input type="text" name="code" dir="ltr" inputmode="numeric"
                autocomplete="one-time-code" maxlength="7" [(ngModel)]="code" required /></span></label>
            <label class="field"><span class="lbl">Nouveau mot de passe</span>
              <span class="input" [class.is-invalid]="error()?.fields?.['password']"><svg nrIcon="lock"></svg>
                <input type="password" name="password" [(ngModel)]="password" autocomplete="new-password" minlength="10" maxlength="128" required /></span>
              <span class="hint" [class.err]="error()?.fields?.['password']">{{ error()?.fields?.['password'] ?? 'Au moins 10 caractères.' }}</span></label>
          }
        </div>
        <button class="btn btn-primary btn-lg btn-block" type="submit" [disabled]="busy() || !ready()">
          {{ busy() ? 'Un instant…' : sent() ? 'Changer le mot de passe' : 'Recevoir un code' }}</button>
        @if (sent()) {
          <nr-code-again [busy]="busy()" (again)="send()" />
          <p class="c11 c-sec" style="margin: 0">Vos autres appareils seront déconnectés.</p>
        }
        <hr class="divider" />
        <p class="b13 c-sec" style="text-align: center">
          @if (sent()) { <button class="btn btn-ghost btn-sm" type="button" (click)="sent.set(false)">Changer d’adresse</button> }
          <a class="t13" routerLink="/connexion">Retour à la connexion</a></p>
      </form>
    </nr-auth-frame>
  `,
})
export class ForgotPassword {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly injector = inject(Injector);
  private readonly timer = viewChild(CodeAgain);
  /** Typed on the sign-in page already: it comes with the click, never in the address bar. */
  protected email = String((history.state as { email?: unknown } | null)?.email ?? '');
  protected code = '';
  protected password = '';
  protected readonly sent = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);

  protected ready(): boolean {
    return this.sent() ? /^\d{6}$/.test(digits(this.code)) && this.password.length >= 10 : this.email.trim().length > 4;
  }

  protected submit(): Promise<void> {
    return this.sent() ? this.change() : this.send();
  }

  protected async send(): Promise<void> {
    await this.run(async () => {
      await this.auth.forgot(this.email.trim());
      this.sent.set(true);
      this.timer()?.restart();
      afterNextRender(() => this.host.querySelector<HTMLInputElement>('input[name=code]')?.focus(), { injector: this.injector });
    });
  }

  private async change(): Promise<void> {
    await this.run(async () => {
      const me = await this.auth.reset(this.email.trim(), digits(this.code), this.password);
      await this.router.navigateByUrl(this.auth.home(me.role));
    });
  }

  private async run(work: () => Promise<void>): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      await work();
    } catch (e) {
      this.error.set(toApiError(e));
    } finally {
      this.busy.set(false);
    }
  }
}
