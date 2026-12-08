import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api } from '../../core/api';
import { fmtDateTime, fmtDay, initials, plural } from '../../core/format';
import { Icon, IconName } from '../../core/icons';

interface Account { id: string; displayName: string; role: 'candidate' | 'coach' | 'admin'; status: 'active' | 'disabled'; createdAt: string }
interface AccountPage { items: Account[]; total: number; byRole: Record<string, number> }
interface AiOverview {
  settings: { dailyCallsPerUser: number; monthlyBudgetUsd: number | null };
  monthSpentUsd: number; byTask: { task: string; label: string; usd: number; calls: number }[]; calls24h: number; errors24h: number;
}
interface CareerFigures { profiles: number; cvs: number; interviewsDone: number; applications: number; applicationsSent: number; offerCvs: number }
interface SearchAdmin { nextRun: string | null; cron: string; runs: { startedAt: string; status: string }[]; counts: { jobs: number } }
interface Entry { at: string; action: string }
interface Watch { icon: IconName; tone: string; title: string; text: string; link: string; linkText: string }

const ROLE: Record<string, string> = { candidate: 'Candidat', coach: 'Coach', admin: 'Admin' };

/**
 * S04: the platform at a glance, from each service's own admin endpoint. A service that does not
 * answer leaves its tiles empty; the others still show. The admin never sees a CV or an answer.
 */
@Component({
  selector: 'nr-admin-overview',
  imports: [RouterLink, Icon],
  styleUrl: '../../../design/boards/S04-admin-overview.css',
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Vue d’ensemble</h1>
        <p class="b13 c-sec">Des chiffres seulement : vous ne voyez ni les CV, ni les réponses, ni les lettres des candidats.</p></div></div>

      <div class="stats6">
        <div class="metric"><span class="c11 c-sec">Candidats</span><b class="d28">{{ accounts()?.byRole?.['candidate'] ?? '–' }}</b><span class="c11 c-sec">{{ plural(accounts()?.byRole?.['coach'] ?? 0, 'coach', 'coachs') }}</span></div>
        <div class="metric"><span class="c11 c-sec">Avec un profil</span><b class="d28">{{ career()?.profiles ?? '–' }}</b><span class="c11 c-sec">Entretiens terminés : {{ career()?.interviewsDone ?? '–' }}</span></div>
        <div class="metric"><span class="c11 c-sec">Avec un CV</span><b class="d28">{{ career()?.cvs ?? '–' }}</b><span class="c11 c-sec">{{ career()?.offerCvs ?? '–' }} CV par offre</span></div>
        <div class="metric"><span class="c11 c-sec">Candidatures</span><b class="d28">{{ career()?.applications ?? '–' }}</b><span class="c11 c-sec">@if (career(); as c) { {{ plural(c.applicationsSent, 'envoyée', 'envoyées') }} } @else { – }</span></div>
        <div class="metric"><span class="c11 c-sec">Offres trouvées</span><b class="d28">{{ search()?.counts?.jobs ?? '–' }}</b><span class="c11 c-sec">Recherche approfondie</span></div>
        <div class="metric"><span class="c11 c-sec">Appels à l’IA, 24 h</span><b class="d28">{{ ai()?.calls24h ?? '–' }}</b><span class="c11 c-sec">{{ ai()?.errors24h ?? 0 }} en erreur</span></div>
      </div>

      <div class="cols" style="align-items: flex-start">
        <div class="mc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
          <section class="card" aria-labelledby="h-ai">
            <div class="card-h"><h2 class="h16" id="h-ai">IA ce mois-ci</h2><a class="c11" routerLink="/admin/ia">Fournisseurs, chaînes et budget</a></div>
            @if (ai(); as a) {
              <div class="bar">
                <span class="b13"><b>{{ usd(a.monthSpentUsd) }}</b>
                  @if (a.settings.monthlyBudgetUsd) { <span class="c-sec"> sur {{ usd(a.settings.monthlyBudgetUsd) }} · {{ share(a) }} % du budget</span> }
                  @else { <span class="c-sec"> · pas de budget fixé</span> }</span>
                @if (a.settings.monthlyBudgetUsd) {
                  <div class="prog" role="progressbar" [attr.aria-valuenow]="share(a)" aria-valuemin="0" aria-valuemax="100"><span [style.width.%]="share(a)"></span></div>
                }
              </div>
              <h3 class="t13" style="margin: 8px 0 0">Dépenses par tâche</h3>
              @for (t of a.byTask.slice(0, 6); track t.task) {
                <div class="row between b13"><span>{{ t.label }}</span><span class="c-sec">{{ plural(t.calls, 'appel', 'appels') }} · {{ usd(t.usd) }}</span></div>
              } @empty { <p class="b13 c-sec">Aucun appel ce mois-ci.</p> }
            } @else if (failed().has('ai')) { <p class="callout danger" role="alert">Le service IA ne répond pas.</p> } @else { <div class="loading sk"><span class="spin"></span>Chargement…</div> }
          </section>

          <section class="card" aria-labelledby="h-acc">
            <div class="card-h"><h2 class="h16" id="h-acc">Derniers comptes</h2><a class="c11" routerLink="/admin/comptes">Tous les comptes</a></div>
            @for (u of latest(); track u.id) {
              <div class="row between" style="gap: 12px">
                <span class="row" style="gap: 10px"><span class="av av-s" aria-hidden="true">{{ initials(u.displayName) }}</span>
                  <span class="b13"><b>{{ u.displayName }}</b><br><span class="c11 c-sec">{{ ROLE[u.role] }} · {{ fmtDay(u.createdAt) }}</span></span></span>
                <span class="badge" [class.bd-s]="u.status === 'active'" [class.bd-w]="u.status !== 'active'">{{ u.status === 'active' ? 'Actif' : 'Désactivé' }}</span>
              </div>
            } @empty { @if (failed().has('accounts')) { <p class="callout danger" role="alert">Le service des comptes ne répond pas.</p> } @else { <p class="b13 c-sec">Aucun compte.</p> } }
          </section>
        </div>

        <aside class="sc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
          <section class="card" aria-labelledby="h-watch">
            <h2 class="h16" id="h-watch">À surveiller</h2>
            @for (w of watch(); track w.title) {
              <div class="al"><span class="t" [style.background]="w.tone"><svg [nrIcon]="w.icon" class="ic-12"></svg></span>
                <div class="b13"><b>{{ w.title }}</b><br><span class="c11 c-sec">{{ w.text }}</span><br><a class="c11" [routerLink]="w.link">{{ w.linkText }}</a></div></div>
            } @empty { <p class="b13 c-sec">Rien à signaler.</p> }
          </section>
          <section class="card" aria-labelledby="h-search">
            <div class="card-h"><h2 class="h16" id="h-search">Recherche approfondie</h2><a class="c11" routerLink="/admin/recherche">Voir les détails</a></div>
            @if (search(); as s) {
              <p class="b13">@if (s.nextRun) { Prochaine recherche le {{ fmtDateTime(s.nextRun) }} } @else { Lancée à la main (pas de programmation) }</p>
              <p class="c11 c-sec">@if (s.runs[0]; as r) { Dernière : {{ fmtDateTime(r.startedAt) }} · {{ r.status === 'done' ? 'terminée' : r.status === 'failed' ? 'échouée' : 'en cours' }} } @else { Aucune recherche pour l’instant }</p>
            } @else if (failed().has('search')) { <p class="callout danger" role="alert">Le service career ne répond pas.</p> } @else { <div class="loading sk"><span class="spin"></span>Chargement…</div> }
          </section>
        </aside>
      </div>
    </main>
  `,
})
export class AdminOverview {
  private readonly api = inject(Api);
  protected readonly plural = plural;
  protected readonly fmtDay = fmtDay;
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly initials = initials;
  protected readonly ROLE = ROLE;
  protected readonly accounts = signal<AccountPage | null>(null);
  protected readonly latest = signal<Account[]>([]);
  protected readonly ai = signal<AiOverview | null>(null);
  protected readonly career = signal<CareerFigures | null>(null);
  protected readonly search = signal<SearchAdmin | null>(null);
  protected readonly watch = signal<Watch[]>([]);
  protected readonly failed = signal(new Set<string>());

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    const [accounts, ai, career, search, refused] = await Promise.all([
      this.try('accounts', () => this.api.get<AccountPage>('/api/account/admin/users', { role: 'all', page: 0, size: 50 })),
      this.try('ai', () => this.api.get<AiOverview>('/api/ai/admin/overview')),
      this.try('career', () => this.api.get<CareerFigures>('/api/career/admin/overview')),
      this.try('search', () => this.api.get<SearchAdmin>('/api/career/admin/search')),
      this.try('journal', () => this.api.get<{ items: Entry[] }>('/api/account/admin/audit', { kind: 'denied' })),
    ]);
    this.accounts.set(accounts);
    this.latest.set([...(accounts?.items ?? [])].sort((a, b) => b.createdAt.localeCompare(a.createdAt)).slice(0, 5));
    this.ai.set(ai);
    this.career.set(career);
    this.search.set(search);

    const watch: Watch[] = [];
    const failedRun = search?.runs.find((r) => r.status === 'failed');
    if (failedRun) {
      watch.push({ icon: 'search', tone: '#fdecea', title: `Recherche du ${fmtDateTime(failedRun.startedAt)} : échec`, text: 'Lisez son journal pour voir la source en cause.', link: '/admin/recherche', linkText: 'Voir les recherches' });
    }
    const dayAgo = Date.now() - 86400000;
    const denied = (refused?.items ?? []).filter((e) => e.action === 'account.login_failed' && new Date(e.at).getTime() > dayAgo).length;
    if (denied) {
      watch.push({ icon: 'lock', tone: '#fff4e5', title: `${plural(denied, 'connexion refusée', 'connexions refusées')} en 24 h`, text: 'Mot de passe faux ou adresse inconnue.', link: '/admin/journal', linkText: 'Voir le journal' });
    }
    const fresh = (accounts?.items ?? []).filter((u) => new Date(u.createdAt).getTime() > dayAgo).length;
    if (fresh) {
      watch.push({ icon: 'users', tone: '#e8f3ec', title: `${plural(fresh, 'inscription', 'inscriptions')} en 24 h`, text: 'Nouveaux comptes.', link: '/admin/comptes', linkText: 'Voir les comptes' });
    }
    if (ai && ai.errors24h > 0) {
      watch.push({ icon: 'sparkle', tone: '#fff4e5', title: `${plural(ai.errors24h, 'appel', 'appels')} à l’IA en erreur en 24 h`, text: 'La chaîne de secours a peut-être pris le relais.', link: '/admin/ia', linkText: 'Voir l’IA' });
    }
    if (ai?.settings.monthlyBudgetUsd && this.share(ai) >= 80) {
      watch.push({ icon: 'info', tone: '#fdecea', title: `${this.share(ai)} % du budget de l’IA`, text: 'Alerte à 80 %.', link: '/admin/ia', linkText: 'Voir le budget' });
    }
    this.watch.set(watch);
  }

  private async try<T>(name: string, call: () => Promise<T>): Promise<T | null> {
    try {
      return await call();
    } catch {
      this.failed.update((s) => new Set(s).add(name));
      return null;
    }
  }

  protected usd(v: number): string {
    return `${v.toLocaleString('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} $`;
  }

  protected share(a: AiOverview): number {
    return a.settings.monthlyBudgetUsd ? Math.min(100, Math.round((a.monthSpentUsd / a.settings.monthlyBudgetUsd) * 100)) : 0;
  }
}
