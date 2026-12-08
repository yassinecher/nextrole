import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';

interface Limits {
  chatPerDay: number | null; interviewsPerMonth: number | null; voiceMinutesDay: number | null; voiceMinutesWeek: number | null;
  voiceMinutesMonth: number | null; voiceSessionMinutes: number | null; cvAnalysesMonth: number | null; cvGenerationsMonth: number | null;
  matchesPerDay: number | null; tokensDay: number | null; tokensWeek: number | null;
}
interface Price { country: string; currency: string; period: 'month' | 'quarter' | 'year'; amountMinor: number }
interface Plan { code: string; name: string; tagline: string; features: string[]; status: 'active' | 'disabled'; position: number; limits: Limits; prices: Price[]; updatedAt: string }
interface Catalog { billingEnabled: boolean; members: Record<string, number>; plans: Plan[] }
interface Economics { shareMinPercent: number | null; shareMaxPercent: number | null; vatPercent: number | null; tndPerUsd: number | null; voiceTokensPerSecond: number | null }
interface Feature { task: string; requests: number; costUsd: number }
interface Stats {
  code: string; name: string; status: string; activeUsers: number; assignedUsers: number; costUsd: number; avgCostPerUserUsd: number | null;
  voiceCostUsd: number; avgVoiceCostPerUserUsd: number | null; voiceSeconds: number; completedInterviews: number; interruptedInterviews: number;
  avgCostPerInterviewUsd: number | null; usersAtLimitPercent: number; atLimit: Record<string, number>; netMonthTnd: number | null;
  targetCostMinTnd: number | null; targetCostMaxTnd: number | null; avgCostPerUserTnd: number | null; costSharePercent: number | null;
  voiceWorstUsd: number | null; voiceSustainable: boolean | null; features: Feature[];
}
interface Heavy { user: string; plan: string; costUsd: number; requests: number; voiceSeconds: number; interviews: number }
interface Report { month: string; economics: Economics; voiceUsdPerMinute: number | null; voiceCostedSeconds: number; plans: Stats[]; heavy: Heavy[] }

/**
 * The limits the admin edits. The token budget (day, week) is what the candidate sees, as one meter in %; the counts per
 * feature are optional caps, empty by default. Minutes for the voice.
 */
const FIELDS: { key: keyof Limits; label: string }[] = [
  { key: 'tokensDay', label: 'Budget IA : jetons / jour' },
  { key: 'tokensWeek', label: 'Budget IA : jetons / semaine' },
  { key: 'chatPerDay', label: 'Messages au chat / jour' },
  { key: 'interviewsPerMonth', label: 'Entretiens terminés / mois' },
  { key: 'voiceMinutesDay', label: 'Voix : minutes / jour' },
  { key: 'voiceMinutesWeek', label: 'Voix : minutes / semaine' },
  { key: 'voiceMinutesMonth', label: 'Voix : minutes / mois' },
  { key: 'voiceSessionMinutes', label: 'Voix : minutes / séance' },
  { key: 'cvAnalysesMonth', label: 'Analyses de CV / mois' },
  { key: 'cvGenerationsMonth', label: 'CV créés / mois' },
  { key: 'matchesPerDay', label: 'Vérifications d’offres / jour' },
];
const PERIODS: { key: Price['period']; label: string }[] = [
  { key: 'month', label: 'Mois' }, { key: 'quarter', label: 'Trimestre' }, { key: 'year', label: 'Année' },
];
const LIMIT_LABEL: Record<string, string> = {
  tokens: 'budget du jour', chat: 'chat', match: 'offres', cv_analysis: 'analyses', cv_generation: 'CV', voice: 'voix', interviews: 'entretiens',
};

const tnd = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 3, maximumFractionDigits: 3 });
const usd = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 2, maximumFractionDigits: 4 });
const int = new Intl.NumberFormat('fr-FR');

/** Editable copy of a plan: prices in TND (not millimes), limits as numbers or empty (no limit). */
interface Draft { code: string; prices: Record<string, number | null>; limits: Record<string, number | null> }

/**
 * « Forfaits »: Free, Pro and Premium (account), their limits and TN prices, and what each costs in AI (ai). Billing is
 * off: Free is the only active plan, the paid plans are ready and cannot be turned on; no payment is made here.
 */
@Component({
  selector: 'nr-admin-plans',
  imports: [FormsModule, Icon],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Forfaits</h1>
          <p class="b13 c-sec">Prix en dinars (TND), limites et coût de l’IA par forfait. Mois de Tunis.</p>
        </div>
      </div>

      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }} <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (!catalog()) {
        <div class="loading sk" aria-live="polite"><span class="spin"></span>Chargement…</div>
      } @else {
        @let c = catalog()!;
        @if (!c.billingEnabled) {
          <p class="callout" role="note"><svg nrIcon="lock"></svg> Le paiement est désactivé. Tout le monde est sur Gratuit, le seul forfait actif.
            Pro et Premium sont prêts mais ne peuvent pas être activés, et aucun achat n’est possible.</p>
        }

        <div class="plans">
          @for (p of c.plans; track p.code) {
            @let d = drafts()[p.code];
            <form class="card plan" (ngSubmit)="save(p)" [attr.aria-label]="'Forfait ' + p.name">
              <div class="card-h"><h2 class="h16">{{ p.name }}</h2>
                <span class="badge" [class.bd-a]="p.status === 'active'" [class.bd-n]="p.status !== 'active'">{{ p.status === 'active' ? 'Actif' : 'Désactivé' }}</span></div>
              <p class="c11 c-sec" style="margin: 0">{{ p.tagline }} · {{ int(c.members[p.code] ?? 0) }} compte(s)</p>
              @if (d) {
                <fieldset><legend class="t13">Prix (TND, Tunisie)</legend>
                  <div class="g3">
                    @for (x of periods; track x.key) {
                      <label class="field"><span class="lbl">{{ x.label }}</span>
                        <span class="input"><input type="number" min="0" step="0.001" [name]="p.code + '-' + x.key" [(ngModel)]="d.prices[x.key]"
                          [disabled]="p.code === 'free'" inputmode="decimal"></span></label>
                    }
                  </div>
                </fieldset>
                <fieldset><legend class="t13">Limites <span class="c11 c-sec">(vide : sans limite ; le candidat voit seulement le budget en %)</span></legend>
                  <div class="g3">
                    @for (x of fields; track x.key) {
                      <label class="field"><span class="lbl">{{ x.label }}</span>
                        <span class="input"><input type="number" min="0" step="1" [name]="p.code + '-' + x.key" [(ngModel)]="d.limits[x.key]" inputmode="numeric"></span></label>
                    }
                  </div>
                </fieldset>
              }
              <div class="row between wrap">
                @if (p.code === 'free') { <span class="c11 c-sec">Toujours actif.</span> }
                @else if (!c.billingEnabled) { <span class="c11 c-sec"><svg nrIcon="lock"></svg> Activation bloquée : paiement désactivé.</span> }
                @else {
                  <button class="btn btn-ghost btn-sm" type="button" (click)="toggle(p)">{{ p.status === 'active' ? 'Désactiver' : 'Activer' }}</button>
                }
                <button class="btn btn-primary btn-sm" type="submit" [disabled]="busy() === p.code">{{ busy() === p.code ? 'Enregistrement…' : 'Enregistrer' }}</button>
              </div>
            </form>
          }
        </div>
      }

      <section class="card" aria-labelledby="h-eco">
        <div class="card-h"><h2 class="h16" id="h-eco">Objectif de coût</h2></div>
        <p class="c11 c-sec" style="margin: 0">L’IA d’un abonné doit coûter entre ces parts du prix hors TVA. Sans taux TND/USD, les coûts restent en dollars.</p>
        <form class="g4" (ngSubmit)="saveEconomics()" aria-label="Objectif de coût">
          <label class="field"><span class="lbl">Part min. (%)</span><span class="input"><input type="number" min="1" max="100" name="smin" [(ngModel)]="eco.shareMinPercent"></span></label>
          <label class="field"><span class="lbl">Part max. (%)</span><span class="input"><input type="number" min="1" max="100" name="smax" [(ngModel)]="eco.shareMaxPercent"></span></label>
          <label class="field"><span class="lbl">TVA (%)</span><span class="input"><input type="number" min="0" max="50" step="0.01" name="vat" [(ngModel)]="eco.vatPercent"></span></label>
          <label class="field"><span class="lbl">1 USD = ? TND</span><span class="input"><input type="number" min="0" step="0.0001" name="rate" [(ngModel)]="eco.tndPerUsd" placeholder="non fixé"></span></label>
          <label class="field"><span class="lbl">Voix : jetons / seconde</span><span class="input"><input type="number" min="1" max="1000" name="vtps" [(ngModel)]="eco.voiceTokensPerSecond"></span></label>
          <button class="btn btn-secondary" type="submit" style="align-self: end">Enregistrer</button>
        </form>
      </section>

      <section class="card" aria-labelledby="h-cmp">
        <div class="card-h"><h2 class="h16" id="h-cmp">Comparaison des forfaits</h2>
          <label class="field" style="max-width: 170px"><span class="lbl">Mois</span>
            <span class="input"><input type="month" name="month" [ngModel]="month()" (ngModelChange)="month.set($event); loadReport()"></span></label></div>
        @if (report(); as r) {
          <p class="c11 c-sec" style="margin: 0">Prix d’une minute de voix observé :
            {{ r.voiceUsdPerMinute != null ? usd(r.voiceUsdPerMinute) + ' $' : 'inconnu (Google ne donne pas le coût de la voix au serveur)' }}.</p>
          <div class="tbl-box"><table class="tbl">
            <thead><tr><th scope="col">Forfait</th><th scope="col" class="n">Utilisateurs</th><th scope="col" class="n">Coût IA / utilisateur</th>
              <th scope="col" class="n">Voix / utilisateur</th><th scope="col" class="n">Par entretien</th><th scope="col" class="n">Entretiens (terminés / interrompus)</th>
              <th scope="col" class="n">Minutes de voix</th><th scope="col" class="n">Au plafond</th><th scope="col" class="n">Cible / utilisateur</th><th scope="col" class="n">Part du prix</th></tr></thead>
            <tbody>
              @for (s of r.plans; track s.code) {
                <tr [class.bad]="s.voiceSustainable === false">
                  <th scope="row"><bdi>{{ s.name }}</bdi> <span class="c11 c-sec">{{ s.status === 'active' ? '' : '(désactivé)' }}</span></th>
                  <td class="n">{{ int(s.activeUsers) }}</td>
                  <td class="n">{{ s.avgCostPerUserUsd != null ? usd(s.avgCostPerUserUsd) + ' $' : '—' }}@if (s.avgCostPerUserTnd != null) {<br><span class="c11 c-sec">{{ tnd(s.avgCostPerUserTnd) }} TND</span>}</td>
                  <td class="n">{{ s.avgVoiceCostPerUserUsd != null ? usd(s.avgVoiceCostPerUserUsd) + ' $' : '—' }}</td>
                  <td class="n">{{ s.avgCostPerInterviewUsd != null ? usd(s.avgCostPerInterviewUsd) + ' $' : '—' }}</td>
                  <td class="n">{{ int(s.completedInterviews) }} / {{ int(s.interruptedInterviews) }}</td>
                  <td class="n">{{ int(round(s.voiceSeconds / 60)) }}</td>
                  <td class="n" [title]="limitsText(s)">{{ s.usersAtLimitPercent }} %</td>
                  <td class="n">{{ s.targetCostMinTnd != null ? tnd(s.targetCostMinTnd) + '–' + tnd(s.targetCostMaxTnd!) + ' TND' : '—' }}</td>
                  <td class="n" [class.c-danger]="s.costSharePercent != null && r.economics.shareMaxPercent != null && s.costSharePercent > r.economics.shareMaxPercent">
                    {{ s.costSharePercent != null ? s.costSharePercent + ' %' : '—' }}</td>
                </tr>
              }
            </tbody>
          </table></div>
          @for (s of r.plans; track s.code) {
            @if (s.voiceSustainable === false) {
              <p class="callout danger" role="alert">{{ s.name }} : les minutes de voix du mois coûteraient {{ usd(s.voiceWorstUsd!) }} $ par abonné,
                plus que la cible. Baissez la limite de voix avant d’activer ce forfait.</p>
            }
          }
          <div class="grid2">
            <div>
              <h3 class="t13">Coût par fonction</h3>
              <div class="tbl-box"><table class="tbl">
                <thead><tr><th scope="col">Forfait</th><th scope="col">Fonction</th><th scope="col" class="n">Requêtes</th><th scope="col" class="n">Coût $</th></tr></thead>
                <tbody>
                  @for (s of r.plans; track s.code) {
                    @for (f of s.features; track f.task) {
                      <tr><td>{{ s.name }}</td><td><bdi>{{ f.task }}</bdi></td><td class="n">{{ int(f.requests) }}</td><td class="n">{{ usd(f.costUsd) }}</td></tr>
                    }
                  }
                </tbody>
              </table></div>
            </div>
            <div>
              <h3 class="t13">Plus grosse utilisation du mois</h3>
              <div class="tbl-box"><table class="tbl">
                <thead><tr><th scope="col">Compte</th><th scope="col">Forfait</th><th scope="col" class="n">Requêtes</th><th scope="col" class="n">Voix (min)</th>
                  <th scope="col" class="n">Entretiens</th><th scope="col" class="n">Coût $</th></tr></thead>
                <tbody>
                  @for (h of r.heavy; track h.user) {
                    <tr><td dir="ltr"><code>{{ h.user }}…</code></td><td>{{ h.plan ?? '—' }}</td><td class="n">{{ int(h.requests) }}</td>
                      <td class="n">{{ int(round(h.voiceSeconds / 60)) }}</td><td class="n">{{ int(h.interviews) }}</td><td class="n">{{ usd(h.costUsd) }}</td></tr>
                  } @empty { <tr><td colspan="6" class="c-sec">Rien ce mois-ci.</td></tr> }
                </tbody>
              </table></div>
            </div>
          </div>
        } @else if (reportError()) {
          <p class="callout danger" role="alert">{{ reportError() }}</p>
        } @else {
          <div class="loading sk" aria-live="polite"><span class="spin"></span>Chargement…</div>
        }
      </section>
    </main>
  `,
  styles: `
    .plans { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 330px), 1fr)); gap: 16px; margin-block-end: 16px; }
    .plan { display: flex; flex-direction: column; gap: 12px; min-width: 0; }
    fieldset { border: 0; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; min-width: 0; }
    .g3 { display: grid; grid-template-columns: repeat(auto-fill, minmax(130px, 1fr)); gap: 8px; align-items: end; }
    .g4 { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 10px; align-items: end; }
    section.card { min-width: 0; margin-block-end: 16px; display: flex; flex-direction: column; gap: 10px; }
    .grid2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 420px), 1fr)); gap: 16px; }
    .n { text-align: end; font-variant-numeric: tabular-nums; white-space: nowrap; }
    tr.bad td, tr.bad th { background: color-mix(in srgb, var(--bg-danger) 30%, transparent); }
    .c-danger { color: var(--text-danger); }
    .callout svg { width: 14px; height: 14px; vertical-align: -2px; }
  `,
})
export class AdminPlans {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  protected readonly catalog = signal<Catalog | null>(null);
  protected readonly drafts = signal<Record<string, Draft>>({});
  protected readonly report = signal<Report | null>(null);
  protected readonly error = signal('');
  protected readonly reportError = signal('');
  protected readonly busy = signal('');
  protected readonly month = signal(new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Tunis', year: 'numeric', month: '2-digit' }).format(new Date()));
  protected eco: Economics = { shareMinPercent: 25, shareMaxPercent: 30, vatPercent: 19, tndPerUsd: null, voiceTokensPerSecond: 32 };
  protected readonly fields = FIELDS;
  protected readonly periods = PERIODS;
  protected readonly round = Math.round;

  constructor() {
    void this.load();
  }

  protected tnd(n: number): string { return tnd.format(n); }
  protected usd(n: number): string { return usd.format(n); }
  protected int(n: number): string { return int.format(n); }

  protected limitsText(s: Stats): string {
    return Object.entries(s.atLimit).filter(([, n]) => n > 0).map(([k, n]) => `${LIMIT_LABEL[k] ?? k} : ${n}`).join(', ') || 'Personne';
  }

  protected async load(): Promise<void> {
    this.error.set('');
    try {
      const c = await this.api.get<Catalog>('/api/account/admin/plans');
      this.catalog.set(c);
      const drafts: Record<string, Draft> = {};
      for (const p of c.plans) {
        const prices: Record<string, number | null> = {};
        for (const x of PERIODS) {
          const found = p.prices.find((q) => q.country === 'TN' && q.period === x.key);
          prices[x.key] = found ? found.amountMinor / 1000 : null;
        }
        drafts[p.code] = { code: p.code, prices, limits: { ...p.limits } };
      }
      this.drafts.set(drafts);
    } catch (e) {
      this.error.set(messageOf(e));
    }
    void this.loadReport();
  }

  protected async loadReport(): Promise<void> {
    this.reportError.set('');
    try {
      const r = await this.api.get<Report>('/api/ai/admin/usage/plans', { month: this.month() });
      this.report.set(r);
      this.eco = { ...r.economics, shareMinPercent: r.economics.shareMinPercent ?? 25, shareMaxPercent: r.economics.shareMaxPercent ?? 30 };
    } catch (e) {
      this.reportError.set(messageOf(e));
    }
  }

  private body(p: Plan, status?: string): object {
    const d = this.drafts()[p.code];
    const limits: Record<string, number | null> = {};
    for (const f of FIELDS) {
      const v = d.limits[f.key];
      limits[f.key] = v === null || v === undefined || (v as unknown) === '' ? null : Math.max(0, Math.round(Number(v)));
    }
    const prices = PERIODS.filter((x) => d.prices[x.key] !== null && d.prices[x.key] !== undefined && (d.prices[x.key] as unknown) !== '')
      .map((x) => ({ country: 'TN', currency: 'TND', period: x.key, amountMinor: Math.round(Number(d.prices[x.key]) * 1000) }));
    return { limits, prices: p.code === 'free' ? [] : prices, ...(status ? { status } : {}) };
  }

  protected async save(p: Plan): Promise<void> {
    this.busy.set(p.code);
    try {
      await this.api.put(`/api/account/admin/plans/${p.code}`, this.body(p));
      this.toast.ok(`${p.name} enregistré. Les limites comptent tout de suite.`);
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set('');
    }
  }

  protected async toggle(p: Plan): Promise<void> {
    this.busy.set(p.code);
    try {
      await this.api.put(`/api/account/admin/plans/${p.code}`, this.body(p, p.status === 'active' ? 'disabled' : 'active'));
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set('');
    }
  }

  protected async saveEconomics(): Promise<void> {
    try {
      await this.api.put('/api/ai/admin/usage/economics', this.eco);
      this.toast.ok('Objectif enregistré.');
      await this.loadReport();
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }
}
