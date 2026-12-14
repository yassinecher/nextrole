import { Component, inject, input, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { ApiError, toApiError } from '../../core/api';
import { Auth } from '../../core/auth';
import { Icon } from '../../core/icons';
import { CodeStep } from './code-step';
import { SocialSignIn } from './social';

/** The two halves of the login and register pages (Main, S08b): brand panel, then the form. */
@Component({
  selector: 'nr-auth-frame',
  imports: [RouterLink, Icon],
  styleUrl: '../../../design/boards/Main.css',
  template: `
    <div class="ds" style="display: flex; flex-wrap: wrap; min-height: 100vh; background: #ffffff">
      <section class="auth-aside" [attr.aria-label]="asideLabel()"
               style="flex: 0 1 620px; min-width: 0; background: #173a2c; color: #ffffff; padding: 56px 64px; display: flex; flex-direction: column; justify-content: space-between; gap: 48px">
        <a class="brand" routerLink="/">nextrole<svg nrIcon="arrow-up-right"></svg></a>
        <ng-content select="[aside]" />
        <div style="display: flex; flex-direction: column; gap: 10px">
          <p class="b12m" style="display: flex; align-items: center; gap: 8px"><svg nrIcon="shield" class="c-lime"></svg>{{ promise() }}</p>
          <p class="c11 c-onbf">© 2026 nextrole</p>
        </div>
      </section>
      <section class="auth-form" [attr.aria-label]="formLabel()"
               style="flex: 999 1 560px; min-width: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 32px; padding: 32px 48px">
        <ng-content />
      </section>
    </div>
  `,
})
export class AuthFrame {
  readonly asideLabel = input('nextrole');
  readonly formLabel = input('Formulaire');
  readonly promise = input('Rien d’inventé. Rien n’est envoyé sans vous.');
}

/** Main · 08 Connexion. */
@Component({
  selector: 'nr-login',
  imports: [AuthFrame, FormsModule, RouterLink, Icon, SocialSignIn, CodeStep],
  styleUrl: '../../../design/boards/Main.css',
  template: `
    <nr-auth-frame asideLabel="À propos de nextrole" formLabel="Connexion">
      <div aside style="display: flex; flex-direction: column; gap: 40px">
        <div style="display: flex; flex-direction: column; gap: 16px">
          <span class="ov c-lime">Votre prochain poste</span>
          <h1 class="d40" style="color: #ffffff">Bon retour.<span class="srf" style="display: block; color: #d7f968; font-size: 48px; line-height: 52px">La suite vous attend.</span></h1>
        </div>
        <ol class="chl" aria-label="Le parcours">
          <li><span class="n">I</span>Votre profil</li>
          <li><span class="n">II</span>Les offres</li>
          <li><span class="n">III</span>La candidature</li>
          <li><span class="n">IV</span>La salle d’entraînement</li>
          <li><span class="n">V</span>L’entretien</li>
        </ol>
      </div>
      @if (step() === 'code') {
        <nr-code-step style="width: 100%; max-width: 400px" [email]="email" [busy]="busy()" [error]="error()?.message ?? ''"
          (entered)="submit($event)" (again)="submit()" (back)="step.set('form'); error.set(null)" />
      } @else {
      <form style="width: 100%; max-width: 400px; display: flex; flex-direction: column; gap: 24px" (ngSubmit)="submit()" novalidate>
        <div style="display: flex; flex-direction: column; gap: 8px">
          <h2 class="d28">Connexion</h2>
          <p class="b14 c-sec">Retrouvez vos nouvelles offres et vos candidatures.</p>
        </div>
        @if (error(); as e) {
          <p class="callout danger" role="alert">{{ e.message }}</p>
        }
        <div style="display: flex; flex-direction: column; gap: 16px">
          <label class="field"><span class="lbl">Adresse e-mail</span>
            <span class="input" [class.is-invalid]="error()?.fields?.['email']"><svg nrIcon="mail"></svg>
              <input type="email" name="email" [(ngModel)]="email" autocomplete="email" required /></span>
            @if (error()?.fields?.['email']; as m) { <span class="hint err">{{ m }}</span> }
          </label>
          <label class="field"><span class="lbl">Mot de passe</span>
            <span class="input" [class.is-invalid]="error()?.fields?.['password']"><svg nrIcon="lock"></svg>
              <input type="password" name="password" [(ngModel)]="password" autocomplete="current-password" required /></span>
            @if (error()?.fields?.['password']; as m) { <span class="hint err">{{ m }}</span> }
          </label>
          <a class="t13" style="align-self: flex-end" routerLink="/mot-de-passe-oublie" [state]="{ email }">Mot de passe oublié&nbsp;?</a>
        </div>
        <button class="btn btn-primary btn-lg btn-block" type="submit" [disabled]="busy()">
          {{ busy() ? 'Connexion…' : 'Se connecter' }}</button>
        <nr-social below />
        <hr class="divider" />
        <p class="b13 c-sec" style="text-align: center">Pas encore de compte&nbsp;? <a class="t13" routerLink="/inscription">Créer un compte</a></p>
        <p class="c11 c-sec" style="text-align: center; margin: 0">Un nouveau compte par Google, Microsoft ou GitHub accepte la notice de confidentialité.</p>
      </form>
      }
      <p class="c11 c-sec" style="text-align: center; max-width: 440px">Vos données servent uniquement à trouver des offres et à préparer vos documents.
        <a class="c11m" routerLink="/confidentialite">Notice de confidentialité</a></p>
    </nr-auth-frame>
  `,
})
export class Login {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly codeStep = viewChild(CodeStep);
  protected email = '';
  protected password = '';
  /** « code »: the password is right, and the address still has to be confirmed. */
  protected readonly step = signal<'form' | 'code'>('form');
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);

  /** Without a code on the second step: a new one leaves. */
  protected async submit(code?: string): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      const me = await this.auth.login(this.email, this.password, code);
      const next = this.route.snapshot.queryParamMap.get('suite');
      // Only a path of this app, never another site
      await this.router.navigateByUrl(next && /^\/(?!\/)/.test(next) ? next : this.auth.home(me.role));
    } catch (e) {
      const error = toApiError(e);
      if (error.code === 'email_not_verified') {
        this.step.set('code');
        this.codeStep()?.restart();
      } else {
        this.error.set(error);
      }
    } finally {
      this.busy.set(false);
    }
  }
}

/** S08b Créer un compte. */
@Component({
  selector: 'nr-register',
  imports: [AuthFrame, FormsModule, RouterLink, Icon, SocialSignIn, CodeStep],
  template: `
    <nr-auth-frame asideLabel="Comment ça marche" formLabel="Créer un compte"
                   promise="Rien ne part sans votre accord.">
      <div aside style="display: flex; flex-direction: column; gap: 32px">
        <h1 class="d40" style="color: #ffffff">Trois étapes, puis nextrole cherche pour vous.</h1>
        <ol style="list-style: none; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 22px">
          <li class="info dark"><span class="tile t14">1</span><div class="tx"><b class="t14">Ce que vous cherchez</b>
            <p class="p13 c-onbm">Vos métiers, vos mots-clés, la Tunisie, le monde à distance, ou les deux.</p></div></li>
          <li class="info dark"><span class="tile t14">2</span><div class="tx"><b class="t14">Votre CV</b>
            <p class="p13 c-onbm">Un entretien écrit avec l’IA. Chaque ligne du CV vient de vos réponses.</p></div></li>
          <li class="info dark"><span class="tile t14">3</span><div class="tx"><b class="t14">Vos premières offres</b>
            <p class="p13 c-onbm">Classées selon votre CV, avec un CV d’une page et une lettre prêts pour chacune.</p></div></li>
        </ol>
      </div>
      @if (step() === 'code') {
        <nr-code-step style="width: 100%; max-width: 400px" [email]="email" [busy]="busy()" [error]="error()?.message ?? ''"
          (entered)="open($event)" (again)="open()" (back)="step.set('form'); error.set(null)" />
      } @else {
      <form style="width: 100%; max-width: 400px; display: flex; flex-direction: column; gap: 22px" (ngSubmit)="submit()" novalidate>
        <div style="display: flex; flex-direction: column; gap: 8px">
          <h2 class="d28">Créer un compte</h2>
          <p class="b14 c-sec">Quelques minutes pour commencer. Ensuite, la recherche tourne pour vous.</p>
        </div>
        @if (error(); as e) {
          <p class="callout danger" role="alert">{{ e.message }}</p>
        }
        <div style="display: flex; flex-direction: column; gap: 16px">
          <label class="field"><span class="lbl">Nom affiché</span>
            <span class="input" [class.is-invalid]="error()?.fields?.['displayName']"><input type="text" name="displayName" [(ngModel)]="displayName" autocomplete="name" maxlength="80" required /></span>
            <span class="hint" [class.err]="error()?.fields?.['displayName']">{{ error()?.fields?.['displayName'] ?? 'Il apparaît en haut de votre CV ; vous pourrez le changer.' }}</span>
          </label>
          <label class="field"><span class="lbl">Adresse e-mail</span>
            <span class="input" [class.is-invalid]="error()?.fields?.['email']"><svg nrIcon="mail"></svg><input type="email" name="email" [(ngModel)]="email" autocomplete="email" required /></span>
            @if (error()?.fields?.['email']; as m) { <span class="hint err">{{ m }}</span> }
          </label>
          <label class="field"><span class="lbl">Mot de passe</span>
            <span class="input" [class.is-invalid]="error()?.fields?.['password']"><svg nrIcon="lock"></svg><input type="password" name="password" [(ngModel)]="password" autocomplete="new-password" minlength="10" required /></span>
            <span class="hint" [class.err]="error()?.fields?.['password']">{{ error()?.fields?.['password'] ?? 'Au moins 10 caractères.' }}</span>
          </label>
        </div>
        <label class="check" style="align-items: flex-start; line-height: 18px"><input type="checkbox" name="consent" [(ngModel)]="consent" style="margin-top: 1px" />
          <span class="b13">J’ai lu la <a routerLink="/confidentialite">notice de confidentialité</a> et j’accepte que mes réponses servent à rédiger mon CV.</span></label>
        <button class="btn btn-primary btn-lg btn-block" type="submit" [disabled]="busy() || !consent">
          {{ busy() ? 'Création…' : 'Créer mon compte' }}</button>
        <nr-social [disabled]="!consent" below />
        <hr class="divider" />
        <p class="b13 c-sec" style="text-align: center">Déjà un compte&nbsp;? <a class="t13" routerLink="/connexion">Se connecter</a></p>
      </form>
      }
      <p class="c11 c-sec" style="text-align: center; max-width: 440px">Avec Google, Microsoft ou GitHub, nextrole lit seulement votre nom et votre e-mail.</p>
    </nr-auth-frame>
  `,
})
export class Register {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly codeStep = viewChild(CodeStep);
  protected displayName = '';
  protected email = '';
  protected password = '';
  protected consent = false;
  /** « code »: the account is made, and opens with the code sent by e-mail. */
  protected readonly step = signal<'form' | 'code'>('form');
  protected readonly busy = signal(false);
  protected readonly error = signal<ApiError | null>(null);

  protected async submit(): Promise<void> {
    if (!this.consent) return;
    await this.run(async () => {
      if (await this.auth.register(this.displayName, this.email, this.password)) await this.router.navigateByUrl('/app/premiers-pas');
      else this.step.set('code');
    });
  }

  /** Signs in with the code; without one, a new code leaves. */
  protected async open(code?: string): Promise<void> {
    await this.run(async () => {
      await this.auth.login(this.email, this.password, code);
      await this.router.navigateByUrl('/app/premiers-pas');
    });
  }

  private async run(work: () => Promise<void>): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set(null);
    try {
      await work();
    } catch (e) {
      const error = toApiError(e);
      if (error.code === 'email_not_verified') this.codeStep()?.restart();
      else this.error.set(error);
    } finally {
      this.busy.set(false);
    }
  }
}
