import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { fmtDayShort, fmtTime } from '../../core/format';
import { Icon } from '../../core/icons';

interface Entry {
  id: number; at: string; actorId: string | null; actorRole: string; actorEmail: string | null; action: string;
  targetType: string | null; targetId: string | null; details: Record<string, unknown>; ip: string | null;
}
interface EntryPage { items: Entry[]; next: number | null }

/** What each code means, for people. An unknown code shows as it is. */
const ACTIONS: Record<string, string> = {
  'account.registered': 'Inscription',
  'account.login': 'Connexion',
  'account.login_failed': 'Connexion refusée',
  'account.logout': 'Déconnexion',
  'account.user_updated': 'Compte modifié',
  'account.deleted': 'Compte fermé',
  'account.password_changed': 'Mot de passe changé',
  'ai.provider_created': 'Clé ajoutée',
  'ai.provider_updated': 'Clé modifiée',
  'ai.provider_deleted': 'Clé supprimée',
  'ai.model_added': 'Modèle ajouté',
  'ai.model_updated': 'Modèle modifié',
  'ai.model_deleted': 'Modèle supprimé',
  'ai.chain_updated': 'Chaîne modifiée',
  'ai.settings_updated': 'Limites de l’IA modifiées',
  'coach.applied': 'Candidature de coach',
  'coach.checked': 'Coach vérifié',
  'coach.approved': 'Coach validé',
  'coach.rejected': 'Candidature refusée',
  'coach.suspended': 'Coach suspendu',
  'coach.review_added': 'Avis publié',
  'coach.review_flagged': 'Avis signalé',
  'coach.review_hidden': 'Avis masqué',
  'coach.review_kept': 'Avis gardé',
  'coach.exercise_sent': 'Exercice envoyé',
  'coach.share_stopped': 'Partage arrêté',
  'billing.order_created': 'Paiement ouvert',
  'billing.start_failed': 'Konnect n’a pas répondu',
  'billing.paid': 'Paiement reçu',
  'billing.mismatch': 'Paiement refusé (montant)',
  'billing.refunded': 'Remboursement (démo)',
  'billing.coupon_created': 'Code promo créé',
  'billing.coupon_disabled': 'Code promo désactivé',
  'billing.coupon_used': 'Code promo utilisé',
};
/** What an action touched, for people. */
const TARGETS: Record<string, string> = {
  user: 'Compte', order: 'Paiement', coupon: 'Code promo', coach: 'Coach', booking: 'Séance', exercise: 'Exercice',
  ai_provider: 'Clé de l’IA', ai_model: 'Modèle', ai_chain: 'Chaîne', ai_settings: 'Limites de l’IA',
};
const ROLES: Record<string, string> = { system: 'Système', anon: 'Visiteur', candidate: 'Candidat', coach: 'Coach', admin: 'Admin' };

/** S21: the journal of sensitive actions, most recent first. Admin only; nothing in it can be changed. */
@Component({
  selector: 'nr-admin-journal',
  imports: [FormsModule, Icon],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Journal</h1>
          <p class="b13 c-sec">Chaque action sensible est notée ici et ne peut être ni modifiée ni effacée. Les clés, les mots de passe et les réponses des candidats n’y apparaissent jamais.</p></div>
      </div>
      <div class="card">
        <div class="row wrap">
          <label class="field"><span class="lbl">Afficher</span>
            <span class="sel"><select name="kind" [(ngModel)]="kind" (change)="load()">
              <option value="all">Toutes les actions</option>
              <option value="auth">Connexions et inscriptions</option>
              <option value="denied">Connexions refusées</option>
              <option value="accounts">Comptes</option>
              <option value="ai">IA</option>
              <option value="coach">Coachs et entraînement</option>
              <option value="career">Profils, offres et candidatures</option>
              <option value="payments">Paiements</option>
            </select><svg nrIcon="chevron-down"></svg></span></label>
          <button class="btn btn-secondary" type="button" style="align-self: flex-end" (click)="load()"><svg nrIcon="refresh"></svg>Actualiser</button>
          <span class="grow"></span>
          <span class="c11 c-sec" style="align-self: flex-end">50 entrées par page, les plus récentes d’abord</span>
        </div>
      </div>
      <section class="card" aria-label="Entrées du journal">
        @if (error()) {
          <div class="callout danger" role="alert">{{ error() }}</div>
        } @else if (loading() && !entries().length) {
          <div class="loading sk" aria-live="polite"><span class="spin"></span>Chargement…</div>
        } @else if (!entries().length) {
          <p class="b13 c-sec">Aucune entrée.</p>
        } @else {
          <div class="tbl-box">
            <table class="tbl compact">
              <thead><tr><th scope="col">Quand</th><th scope="col">Qui</th><th scope="col">Action</th><th scope="col">Cible</th><th scope="col">Détails</th><th scope="col">IP</th></tr></thead>
              <tbody>
                @for (e of entries(); track e.id) {
                  <tr>
                    <td>{{ dayShort(e.at) }} · {{ time(e.at) }}</td>
                    <td class="b12">{{ e.actorEmail ?? roleLabel(e.actorRole) }}</td>
                    <td><span class="col" style="gap: 2px"><b class="t13">{{ label(e.action) }}</b></span></td>
                    <td class="b12">{{ target(e.targetType) }} @if (e.targetId) { <span class="mono c-sec">{{ shortId(e.targetId) }}</span> }</td>
                    <td>
                      @if (hasDetails(e)) {
                        <button class="btn btn-ghost btn-sm" type="button" [attr.aria-expanded]="open().has(e.id)" (click)="toggle(e.id)">
                          {{ open().has(e.id) ? 'Masquer' : 'Afficher' }}<svg [nrIcon]="open().has(e.id) ? 'chevron-up' : 'chevron-down'"></svg></button>
                      } @else { <span class="c-sec">—</span> }
                    </td>
                    <td class="mono">{{ e.ip ?? '—' }}</td>
                  </tr>
                  @if (open().has(e.id)) {
                    <tr><td colspan="6"><pre class="mono pre">{{ pretty(e.details) }}</pre></td></tr>
                  }
                }
              </tbody>
            </table>
          </div>
          <div class="row between wrap">
            @if (next() !== null) {
              <button class="btn btn-secondary" type="button" [disabled]="loading()" (click)="older()">Voir les plus anciennes</button>
            } @else { <span class="c11 c-sec">Début du journal.</span> }
            <span class="c11 c-sec">Un identifiant long est coupé à ses 8 premiers caractères.</span>
          </div>
        }
      </section>
    </main>
  `,
})
export class AdminJournal {
  private readonly api = inject(Api);

  protected kind = 'all';
  protected readonly entries = signal<Entry[]>([]);
  protected readonly next = signal<number | null>(null);
  protected readonly open = signal(new Set<number>());
  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly dayShort = fmtDayShort;
  protected readonly time = fmtTime;

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.entries.set([]);
    this.open.set(new Set());
    await this.fetch(null);
  }

  protected async older(): Promise<void> {
    await this.fetch(this.next());
  }

  private async fetch(before: number | null): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const page = await this.api.get<EntryPage>('/api/account/admin/audit', { kind: this.kind, before });
      this.entries.update((list) => [...list, ...page.items]);
      this.next.set(page.next);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.loading.set(false);
    }
  }

  protected toggle(id: number): void {
    const next = new Set(this.open());
    if (!next.delete(id)) next.add(id);
    this.open.set(next);
  }

  protected label(action: string): string {
    return ACTIONS[action] ?? action;
  }

  protected target(type: string | null): string {
    return type ? TARGETS[type] ?? type : '—';
  }

  protected roleLabel(role: string): string {
    return ROLES[role] ?? role;
  }

  /** A uuid shows its first 8 characters; a name stays whole. */
  protected shortId(id: string): string {
    return /^[0-9a-f]{8}-[0-9a-f-]{27}$/i.test(id) ? id.slice(0, 8) : id;
  }

  protected hasDetails(e: Entry): boolean {
    return !!e.details && Object.keys(e.details).length > 0;
  }

  protected pretty(details: unknown): string {
    return JSON.stringify(details, null, 2);
  }
}
