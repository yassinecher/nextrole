import { Component, booleanAttribute, computed, inject, input, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { Api } from '../../core/api';

interface Provider {
  id: 'google' | 'microsoft' | 'github';
  label: string;
}

/** Why the sign-in with another service did not open (codes from account's OAuth callback). */
const ERRORS: Record<string, string> = {
  oauth_state: 'La connexion a expiré. Réessayez.',
  oauth_cancelled: 'Connexion annulée.',
  oauth_failed: 'Le service n’a pas répondu. Réessayez dans un moment.',
  oauth_no_email: 'Ce compte ne donne pas d’adresse e-mail vérifiée.',
  oauth_email_taken: 'Un compte nextrole existe déjà avec cette adresse. Connectez-vous avec votre mot de passe.',
  oauth_unknown: 'Ce service de connexion n’est pas disponible.',
  registration_closed: 'Les inscriptions sont fermées pour le moment.',
  account_disabled: 'Ce compte est désactivé.',
  rate_limited: 'Trop d’essais. Réessayez dans quelques minutes.',
};

/**
 * « Continuer avec Google, Microsoft (Outlook) ou GitHub ». Plain links: the browser goes to the
 * provider and comes back signed in. A provider shows only when its keys are set on the server.
 */
@Component({
  selector: 'nr-social',
  styles: `
    .social { display: flex; flex-direction: column; gap: 10px; width: 100%; }
    .sbtn { display: flex; align-items: center; justify-content: center; gap: 10px; height: 44px; border: 1px solid #d9ddd8;
            border-radius: 10px; background: #fff; color: #14201a; font: 600 14px/20px inherit; text-decoration: none; }
    .sbtn:hover { background: #f4f6f3; }
    .sbtn.off { opacity: .5; pointer-events: none; }
    .sbtn svg { width: 18px; height: 18px; flex: none; }
    .or { display: flex; align-items: center; gap: 12px; color: #5f6b63; font-size: 12px; }
    .or::before, .or::after { content: ''; flex: 1; border-top: 1px solid #e4e7e3; }
  `,
  template: `
    @if (failure(); as f) {
      <p class="callout danger" role="alert" style="width: 100%">{{ f }}</p>
    }
    @if (providers().length) {
      @if (below()) { <p class="or">ou</p> }
      <div class="social">
        @for (p of providers(); track p.id) {
          <a class="sbtn" [class.off]="disabled()" [attr.aria-disabled]="disabled() || null"
             [attr.href]="disabled() ? null : '/api/account/oauth/' + p.id + '/start'">
            @switch (p.id) {
              @case ('google') {
                <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="#4285F4" d="M23.5 12.3c0-.8-.1-1.6-.2-2.3H12v4.5h6.5a5.6 5.6 0 0 1-2.4 3.6v3h3.9c2.2-2.1 3.5-5.1 3.5-8.8z"/><path fill="#34A853" d="M12 24c3.2 0 6-1.1 7.9-2.9l-3.9-3c-1 .7-2.4 1.2-4 1.2-3.1 0-5.7-2.1-6.7-4.9h-4v3.1A12 12 0 0 0 12 24z"/><path fill="#FBBC05" d="M5.3 14.4a7.2 7.2 0 0 1 0-4.7V6.6h-4a12 12 0 0 0 0 10.9z"/><path fill="#EA4335" d="M12 4.8c1.8 0 3.3.6 4.6 1.8l3.4-3.4A12 12 0 0 0 1.3 6.6l4 3.1C6.3 6.9 8.9 4.8 12 4.8z"/></svg>
              }
              @case ('microsoft') {
                <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="#F25022" d="M1 1h10.5v10.5H1z"/><path fill="#7FBA00" d="M12.5 1H23v10.5H12.5z"/><path fill="#00A4EF" d="M1 12.5h10.5V23H1z"/><path fill="#FFB900" d="M12.5 12.5H23V23H12.5z"/></svg>
              }
              @default {
                <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="#14201a" d="M12 .5a11.5 11.5 0 0 0-3.6 22.4c.6.1.8-.3.8-.6v-2c-3.2.7-3.9-1.5-3.9-1.5-.5-1.3-1.3-1.7-1.3-1.7-1-.7.1-.7.1-.7 1.2.1 1.8 1.2 1.8 1.2 1 1.8 2.8 1.3 3.4 1 .1-.8.4-1.3.8-1.6-2.6-.3-5.3-1.3-5.3-5.7 0-1.3.5-2.3 1.2-3.1-.1-.3-.5-1.5.1-3.1 0 0 1-.3 3.2 1.2a11 11 0 0 1 5.8 0c2.2-1.5 3.2-1.2 3.2-1.2.6 1.6.2 2.8.1 3.1.8.8 1.2 1.9 1.2 3.1 0 4.4-2.7 5.4-5.3 5.7.4.4.8 1.1.8 2.2v3.3c0 .3.2.7.8.6A11.5 11.5 0 0 0 12 .5z"/></svg>
              }
            }
            Continuer avec {{ p.label }}
          </a>
        }
      </div>
      @if (!below()) { <p class="or">ou avec votre e-mail</p> }
    }
  `,
})
export class SocialSignIn {
  private readonly api = inject(Api);
  private readonly route = inject(ActivatedRoute);
  /** On the sign-up page: off until the privacy box is ticked. */
  readonly disabled = input(false);
  /** Under the form (sign-up page): « ou » comes first. */
  readonly below = input(false, { transform: booleanAttribute });
  protected readonly providers = signal<Provider[]>([]);
  private readonly code = signal(this.route.snapshot.queryParamMap.get('erreur'));
  protected readonly failure = computed(() => {
    const c = this.code();
    return c ? (ERRORS[c] ?? 'La connexion n’a pas abouti. Réessayez.') : null;
  });

  constructor() {
    this.api.get<Provider[]>('/api/account/oauth/providers').then(
      (list) => this.providers.set(list),
      () => this.providers.set([]),
    );
  }
}
