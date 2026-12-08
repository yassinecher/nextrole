import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { Toaster } from '../../core/toast';

interface Day { day: string; visitors: number; accounts: number; anonymous: number; pageViews: number; logins: number; newAccounts: number }
interface Summary {
  from: string; to: string; timeZone: string; retentionDays: number;
  uniqueVisitors: number; uniqueAnonymous: number; activeAccounts: number; newAccounts: number; returningAccounts: number;
  logins: number; failedLogins: number; dau: number; wau: number; mau: number;
  days: Day[]; topPages: { path: string; views: number; visitors: number }[]; referrers: { host: string; views: number }[];
}

const int = new Intl.NumberFormat('fr-FR');

function iso(d: Date): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Tunis' }).format(d);
}

/**
 * §8 C: unique visitors (an account once, a consented browser once, per Tunis day), active, new and returning accounts,
 * sign-ins, top pages. Bots, refreshes and visitors who refused are not counted. Admins are left out.
 */
@Component({
  selector: 'nr-admin-visitors',
  imports: [FormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main class="main">
      <div class="ph"><div class="hd">
        <h1 class="d28">Visiteurs</h1>
        <p class="b13 c-sec">Un compte compte une fois par jour ; sans compte, seulement avec accord. Robots et actualisations exclus. Jours de Tunis.</p>
      </div></div>

      <form class="card filters" (ngSubmit)="load()" aria-label="Période">
        <label class="field"><span class="lbl">Du</span><span class="input"><input type="date" name="from" [(ngModel)]="from"></span></label>
        <label class="field"><span class="lbl">Au</span><span class="input"><input type="date" name="to" [(ngModel)]="to"></span></label>
        <button class="btn btn-primary" type="submit" style="align-self: end">Afficher</button>
      </form>

      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!data()) {
        <div class="loading sk" aria-live="polite"><span class="spin"></span>Chargement…</div>
      } @else {
        @let d = data()!;
        <div class="kpis">
          <div class="card kpi"><span class="c11 c-sec">Visiteurs uniques</span><b class="d28">{{ n(d.uniqueVisitors) }}</b><span class="c11 c-sec">dont {{ n(d.uniqueAnonymous) }} sans compte</span></div>
          <div class="card kpi"><span class="c11 c-sec">Comptes actifs</span><b class="d28">{{ n(d.activeAccounts) }}</b><span class="c11 c-sec">{{ n(d.returningAccounts) }} qui reviennent</span></div>
          <div class="card kpi"><span class="c11 c-sec">Nouveaux comptes</span><b class="d28">{{ n(d.newAccounts) }}</b><span class="c11 c-sec">sur la période</span></div>
          <div class="card kpi"><span class="c11 c-sec">Connexions</span><b class="d28">{{ n(d.logins) }}</b><span class="c11 c-sec">{{ n(d.failedLogins) }} refusées</span></div>
          <div class="card kpi"><span class="c11 c-sec">Actifs aujourd’hui</span><b class="d28">{{ n(d.dau) }}</b><span class="c11 c-sec">7 j : {{ n(d.wau) }} · 30 j : {{ n(d.mau) }}</span></div>
        </div>

        <section class="card" aria-labelledby="h-days">
          <div class="card-h"><h2 class="h16" id="h-days">Visiteurs par jour</h2>
            <span class="c11 c-sec"><span class="key acc"></span>avec compte <span class="key anon"></span>sans compte</span></div>
          <svg class="chart" [attr.viewBox]="'0 0 600 140'" role="img" [attr.aria-label]="'Visiteurs par jour, au plus ' + max()">
            @for (b of bars(); track b.day) {
              <rect class="acc" [attr.x]="b.x" [attr.y]="b.yA" [attr.width]="b.w" [attr.height]="b.hA"><title>{{ b.day }} : {{ b.accounts }} avec compte, {{ b.anonymous }} sans</title></rect>
              <rect class="anon" [attr.x]="b.x" [attr.y]="b.yN" [attr.width]="b.w" [attr.height]="b.hN"><title>{{ b.day }} : {{ b.accounts }} avec compte, {{ b.anonymous }} sans</title></rect>
            }
            <line x1="0" x2="600" y1="120" y2="120" class="axis" />
          </svg>
          <div class="row between c11 c-sec" dir="ltr"><span>{{ d.days[0]?.day }}</span><span>max {{ max() }}</span><span>{{ d.days.at(-1)?.day }}</span></div>
        </section>

        <div class="grid2">
          <section class="card" aria-labelledby="h-pages">
            <div class="card-h"><h2 class="h16" id="h-pages">Pages les plus vues</h2><span class="c11 c-sec">Sans identifiants</span></div>
            <div class="tbl-box"><table class="tbl">
              <thead><tr><th scope="col">Page</th><th scope="col" class="n">Visiteurs</th><th scope="col" class="n">Vues</th></tr></thead>
              <tbody>
                @for (p of d.topPages; track p.path) { <tr><td class="mono" dir="ltr">{{ p.path }}</td><td class="n">{{ n(p.visitors) }}</td><td class="n">{{ n(p.views) }}</td></tr> }
                @empty { <tr><td colspan="3" class="c-sec">Aucune page vue.</td></tr> }
              </tbody>
            </table></div>
          </section>
          <section class="card" aria-labelledby="h-ref">
            <div class="card-h"><h2 class="h16" id="h-ref">D’où viennent les visiteurs</h2></div>
            <div class="tbl-box"><table class="tbl">
              <thead><tr><th scope="col">Site</th><th scope="col" class="n">Vues</th></tr></thead>
              <tbody>
                @for (r of d.referrers; track r.host) { <tr><td class="mono" dir="ltr">{{ r.host }}</td><td class="n">{{ n(r.views) }}</td></tr> }
                @empty { <tr><td colspan="2" class="c-sec">Aucun autre site.</td></tr> }
              </tbody>
            </table></div>
            <form class="row" style="align-items: end; margin-block-start: 12px" (ngSubmit)="saveRetention()">
              <label class="field grow"><span class="lbl">Garder les pages vues (jours)</span>
                <span class="input"><input type="number" min="30" max="800" name="retention" [(ngModel)]="retention"></span></label>
              <button class="btn btn-secondary" type="submit" [disabled]="busy()">Enregistrer</button>
            </form>
          </section>
        </div>
      }
    </main>
  `,
  styles: `
    .filters { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 10px; align-items: end; margin-block-end: 16px; }
    .kpis { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: 12px; margin-block-end: 16px; }
    .kpi { display: flex; flex-direction: column; gap: 4px; }
    .grid2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 420px), 1fr)); gap: 16px; }
    section.card { min-width: 0; margin-block-end: 16px; }
    .chart { inline-size: 100%; block-size: 140px; }
    .chart .acc, .key.acc { fill: var(--bg-accent); background: var(--bg-accent); }
    .chart .anon, .key.anon { fill: var(--border-strong); background: var(--border-strong); }
    .chart .axis { stroke: var(--border-default); }
    .key { display: inline-block; inline-size: 10px; block-size: 10px; border-radius: 2px; margin-inline: 8px 4px; vertical-align: middle; }
    .n { text-align: end; font-variant-numeric: tabular-nums; }
  `,
})
export class AdminVisitors {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected from = iso(new Date(Date.now() - 29 * 86_400_000));
  protected to = iso(new Date());
  protected retention = 395;
  protected readonly data = signal<Summary | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);

  protected readonly max = computed(() => Math.max(0, ...(this.data()?.days ?? []).map((d) => d.accounts + d.anonymous)));
  protected readonly bars = computed(() => {
    const days = this.data()?.days ?? [];
    const top = this.max() || 1;
    const step = 600 / Math.max(1, days.length);
    const w = Math.max(1, step * 0.7);
    return days.map((d, i) => {
      const hA = (d.accounts / top) * 110;
      const hN = (d.anonymous / top) * 110;
      return { day: d.day, accounts: d.accounts, anonymous: d.anonymous, x: i * step + (step - w) / 2, w, yA: 120 - hA, hA, yN: 120 - hA - hN, hN };
    });
  });

  constructor() {
    void this.load();
  }

  async load(): Promise<void> {
    this.error.set('');
    try {
      const d = await this.api.get<Summary>('/api/account/admin/analytics', { from: this.from, to: this.to });
      this.retention = d.retentionDays;
      this.data.set(d);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async saveRetention(): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.put('/api/account/admin/analytics/settings', { retentionDays: Number(this.retention) });
      this.toast.ok('Durée enregistrée.');
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected n(v: number): string {
    return int.format(v);
  }
}
