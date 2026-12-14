import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, ApiError, toApiError } from '../../core/api';
import { Auth, Me, Role } from '../../core/auth';
import { initials } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';

/**
 * S16: the signed-in user's name and password, and what nextrole keeps. Changing the
 * password closes every other session; this browser gets a new one. « Fermer mon compte » (lot B)
 * deletes the account for good; a copy of the data is asked of the admin.
 */
@Component({
  selector: 'nr-settings',
  imports: [FormsModule, RouterLink, Icon],
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Paramètres</h1>
        <p class="b13 c-sec">Votre profil, votre mot de passe et ce que nextrole fait de vos données.</p></div>
        <button class="btn btn-secondary" type="button" (click)="logout()"><svg nrIcon="logout" class="ic-14"></svg>Déconnexion</button>
      </div>

      <div class="cols" style="align-items: flex-start">
        <div class="mc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
          <section class="card" aria-labelledby="h-profile">
            <h2 class="h16" id="h-profile">Profil</h2>
            <div class="row" style="gap: 12px">
              <span class="av av-l" aria-hidden="true">{{ initials(auth.user()?.displayName) }}</span>
              <span class="b13"><b>{{ auth.user()?.displayName }}</b><br><span class="c11 c-sec">{{ auth.user()?.email }}</span></span>
            </div>
            <form (ngSubmit)="saveProfile()" style="display: flex; flex-direction: column; gap: 14px">
              <label class="field"><span class="lbl">Nom affiché</span>
                <span class="input" [class.is-invalid]="profileError()?.fields?.['displayName']"><input type="text" name="displayName" [(ngModel)]="displayName" autocomplete="name" maxlength="80" required /></span>
                <span class="hint" [class.err]="profileError()?.fields?.['displayName']">{{ profileError()?.fields?.['displayName'] ?? nameHint[auth.user()?.role ?? 'candidate'] }}</span>
              </label>
              @if (profileError() && !profileError()!.fields['displayName']) { <p class="hint err">{{ profileError()!.message }}</p> }
              <div><button class="btn btn-primary" type="submit" [disabled]="busy() === 'profile'">Enregistrer</button></div>
            </form>
          </section>

          <section class="card" aria-labelledby="h-pw">
            <h2 class="h16" id="h-pw">Mot de passe</h2>
            @if (auth.user()?.hasPassword === false) {
              <p class="b13" style="margin: 0">Vous vous connectez avec Google, Microsoft ou GitHub : ce compte n’a pas de mot de passe nextrole.</p>
            } @else {
            <form (ngSubmit)="changePassword()" style="display: flex; flex-direction: column; gap: 14px">
              <label class="field"><span class="lbl">Mot de passe actuel</span>
                <span class="input" [class.is-invalid]="pwError()?.code === 'wrong_password' || pwError()?.fields?.['current']"><svg nrIcon="lock"></svg><input type="password" name="current" [(ngModel)]="current" autocomplete="current-password" required /></span>
                @if (pwError()?.code === 'wrong_password') { <span class="hint err">{{ pwError()!.message }}</span> }
                @else if (pwError()?.fields?.['current']; as m) { <span class="hint err">{{ m }}</span> }
              </label>
              <label class="field"><span class="lbl">Nouveau mot de passe</span>
                <span class="input" [class.is-invalid]="pwError()?.fields?.['next']"><svg nrIcon="lock"></svg><input type="password" name="next" [(ngModel)]="next" autocomplete="new-password" minlength="10" maxlength="128" required /></span>
                <span class="hint" [class.err]="pwError()?.fields?.['next']">{{ pwError()?.fields?.['next'] ?? 'Au moins 10 caractères.' }}</span>
              </label>
              <label class="field"><span class="lbl">Encore une fois</span>
                <span class="input" [class.is-invalid]="mismatch()"><svg nrIcon="lock"></svg><input type="password" name="again" [(ngModel)]="again" autocomplete="new-password" required /></span>
                @if (mismatch()) { <span class="hint err">Les deux mots de passe ne sont pas les mêmes.</span> }
              </label>
              @if (pwError() && pwError()!.code !== 'wrong_password' && !pwError()!.fields['current'] && !pwError()!.fields['next']) { <p class="hint err">{{ pwError()!.message }}</p> }
              <p class="c11 c-sec" style="margin: 0">Vos autres sessions seront fermées.</p>
              <div><button class="btn btn-primary" type="submit" [disabled]="busy() === 'password'">Changer le mot de passe</button></div>
            </form>
            }
          </section>

          @if (auth.user()?.role !== 'admin') {
          <section class="card" aria-labelledby="h-close">
            <h2 class="h16" id="h-close">Fermer mon compte</h2>
            <p class="b13" style="margin: 0">Votre compte est supprimé pour toujours. Vous ne pourrez plus vous connecter, et on ne peut pas le récupérer.</p>
            <div class="b13"><b>Ce qui est effacé</b>
              @if (auth.user()?.role === 'coach') {
                <span class="li b13"><svg nrIcon="x"></svg>Votre profil public, vos programmes et vos créneaux</span>
                <span class="li b13"><svg nrIcon="x"></svg>Vos messages, notes et exercices</span>
                <span class="li b13"><svg nrIcon="x"></svg>Vos séances à venir : annulées, et le candidat est remboursé</span>
              } @else {
                <span class="li b13"><svg nrIcon="x"></svg>Votre profil, votre CV et les CV adaptés</span>
                <span class="li b13"><svg nrIcon="x"></svg>Vos candidatures, lettres et étapes</span>
                <span class="li b13"><svg nrIcon="x"></svg>Vos entraînements, rapports et messages</span>
                <span class="li b13"><svg nrIcon="x"></svg>Vos séances à venir : annulées et remboursées</span>
              }
              <span class="li b13"><svg nrIcon="x"></svg>Vos connexions Google, GitHub ou Microsoft, et l’accès à votre Gmail</span>
            </div>
            <div class="b13"><b>Ce qui reste</b>
              <span class="li b13"><svg nrIcon="check"></svg>Vos paiements, pour la comptabilité, sans votre nom ni votre e-mail</span>
            </div>
            @if (!closing()) {
              <div><button class="btn btn-secondary" type="button" (click)="closing.set(true)">Fermer mon compte</button></div>
            } @else {
              <form (ngSubmit)="closeAccount()" style="display: flex; flex-direction: column; gap: 14px">
                <label class="field"><span class="lbl">Tapez FERMER pour confirmer</span>
                  <span class="input" [class.is-invalid]="closeError()?.code === 'wrong_word'"><input type="text" name="confirm" [(ngModel)]="confirmWord" autocomplete="off" maxlength="20" required /></span>
                  @if (closeError()?.code === 'wrong_word') { <span class="hint err">{{ closeError()!.message }}</span> }
                </label>
                @if (auth.user()?.hasPassword !== false) {
                  <label class="field"><span class="lbl">Votre mot de passe</span>
                    <span class="input" [class.is-invalid]="closeError()?.code === 'wrong_password'"><svg nrIcon="lock"></svg><input type="password" name="closePassword" [(ngModel)]="closePassword" autocomplete="current-password" required /></span>
                    @if (closeError()?.code === 'wrong_password') { <span class="hint err">{{ closeError()!.message }}</span> }
                  </label>
                }
                @if (closeError() && closeError()!.code !== 'wrong_word' && closeError()!.code !== 'wrong_password') { <p class="hint err">{{ closeError()!.message }}</p> }
                <div class="row" style="gap: 10px">
                  <button class="btn btn-danger" type="submit" [disabled]="busy() === 'close' || confirmWord.trim().toUpperCase() !== 'FERMER'">Fermer mon compte pour toujours</button>
                  <button class="btn btn-ghost" type="button" (click)="cancelClose()">Annuler</button>
                </div>
              </form>
            }
          </section>
          }
        </div>

        <aside class="sc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
          <section class="card" aria-labelledby="h-keep">
            <h2 class="h16" id="h-keep">Ce que nextrole garde</h2>
            @switch (auth.user()?.role) {
              @case ('coach') {
                <span class="li b13"><svg nrIcon="check"></svg>Votre profil public et vos avis</span>
                <span class="li b13"><svg nrIcon="check"></svg>Vos créneaux, séances et comptes rendus</span>
                <span class="li b13"><svg nrIcon="check"></svg>Vos messages et exercices</span>
                <span class="li b13"><svg nrIcon="check"></svg>Vos revenus</span>
              }
              @case ('admin') {
                <span class="li b13"><svg nrIcon="check"></svg>Votre compte</span>
                <span class="li b13"><svg nrIcon="check"></svg>Le journal de vos actions d’administration</span>
              }
              @default {
                <span class="li b13"><svg nrIcon="check"></svg>Vos réponses à l’entretien CV</span>
                <span class="li b13"><svg nrIcon="check"></svg>Votre CV et les CV adaptés à chaque offre</span>
                <span class="li b13"><svg nrIcon="check"></svg>Vos candidatures, lettres et étapes</span>
                <span class="li b13"><svg nrIcon="check"></svg>L’accès à votre Gmail, si vous l’avez connecté</span>
                <span class="li b13"><svg nrIcon="check"></svg>Vos entraînements et leurs rapports</span>
              }
            }
          </section>
          @if (auth.user()?.role !== 'admin') {
          @if (auth.user()?.role === 'candidate') {
          <section class="card" aria-labelledby="h-gm">
            <h2 class="h16" id="h-gm">Votre Gmail</h2>
            <p class="b13" style="margin: 0">Envoyez vos candidatures depuis votre adresse. nextrole peut seulement envoyer, il ne lit aucun message.</p>
            <a class="c11" routerLink="/app/candidatures/auto">Connecter ou déconnecter Gmail</a>
          </section>
          }
          <section class="card" aria-labelledby="h-ai">
            <h2 class="h16" id="h-ai">Ce que l’IA reçoit</h2>
            @if (auth.user()?.role === 'coach') {
              <p class="b13" style="margin: 0">Vos notes et votre grille de séance, seulement quand vous lui demandez une proposition.</p>
              <p class="c11 c-sec" style="margin: 0">N’y écrivez ni nom ni coordonnées.</p>
            } @else {
              <p class="b13" style="margin: 0">Le texte de vos réponses, de votre CV et des offres. Jamais votre nom, votre e-mail, votre téléphone ni votre adresse.</p>
              <p class="c11 c-sec" style="margin: 0">Votre nom est ajouté à la lettre après l’étape IA.</p>
            }
            <a class="c11" routerLink="/confidentialite">Lire la page Confidentialité</a>
          </section>
          <section class="card" aria-labelledby="h-rights">
            <h2 class="h16" id="h-rights">Vos données</h2>
            <p class="b13" style="margin: 0">Une copie de vos données : écrivez à l’administrateur de la plateforme. Pour partir, utilisez « Fermer mon compte ».</p>
          </section>
          }
        </aside>
      </div>
    </main>
  `,
})
export class SettingsPage {
  protected readonly auth = inject(Auth);
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  protected readonly initials = initials;

  protected displayName = this.auth.user()?.displayName ?? '';
  protected readonly nameHint: Record<Role, string> = {
    candidate: 'Il apparaît en haut de votre CV.',
    coach: 'Les candidats le voient sur votre profil.',
    admin: 'Il apparaît dans l’administration.',
  };
  protected current = '';
  protected next = '';
  protected again = '';
  protected confirmWord = '';
  protected closePassword = '';
  protected readonly closing = signal(false);
  protected readonly closeError = signal<ApiError | null>(null);
  protected readonly busy = signal<'profile' | 'password' | 'close' | null>(null);
  protected readonly profileError = signal<ApiError | null>(null);
  protected readonly pwError = signal<ApiError | null>(null);
  protected readonly mismatch = signal(false);

  protected async saveProfile(): Promise<void> {
    this.busy.set('profile');
    this.profileError.set(null);
    try {
      const me = await this.api.put<Me>('/api/account/me', { displayName: this.displayName, locale: this.auth.user()?.locale ?? 'fr' });
      this.auth.user.set(me);
      this.displayName = me.displayName;
      this.toast.ok('Profil enregistré.');
    } catch (e) {
      this.profileError.set(toApiError(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected async changePassword(): Promise<void> {
    this.pwError.set(null);
    this.mismatch.set(this.next !== this.again);
    if (this.mismatch()) return;
    this.busy.set('password');
    try {
      const me = await this.api.post<Me>('/api/account/me/password', { current: this.current, next: this.next });
      this.auth.user.set(me);
      this.current = this.next = this.again = '';
      this.toast.ok('Mot de passe changé. Vos autres sessions sont fermées.');
    } catch (e) {
      this.pwError.set(toApiError(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected cancelClose(): void {
    this.closing.set(false);
    this.closeError.set(null);
    this.confirmWord = this.closePassword = '';
  }

  /** The server clears the session cookie; this page forgets the user and says goodbye. */
  protected async closeAccount(): Promise<void> {
    this.closeError.set(null);
    this.busy.set('close');
    try {
      const body: { confirm: string; password?: string } = { confirm: this.confirmWord.trim() };
      if (this.auth.user()?.hasPassword !== false) body.password = this.closePassword;
      await this.api.post('/api/account/me/close', body);
      this.auth.user.set(null);
      await this.router.navigateByUrl('/compte-ferme');
    } catch (e) {
      this.closeError.set(toApiError(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected async logout(): Promise<void> {
    await this.auth.logout();
    await this.router.navigateByUrl('/');
  }
}
