import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDt, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { pageOf, Pager } from '../../core/pager';

export interface Week { monday: string; paidMillimes: number; current: boolean }
export interface Payout { on: string; netMillimes: number; count: number; done: boolean }
export interface Line {
  id: string; client: string; title: string; sessionAt: string | null; paidAt: string; paidMillimes: number;
  commissionMillimes: number; netMillimes: number; status: 'paid' | 'refunded'; payoutOn: string | null; paidOut: boolean;
}
export interface Earnings {
  month: string; months: string[]; commissionPercent: number; count: number; paidMillimes: number; commissionMillimes: number;
  netMillimes: number; refundedMillimes: number; paidOutMillimes: number; next: Payout | null; weeks: Week[]; lines: Line[];
  payouts: Payout[];
}

const tz = 'Africa/Tunis';
const monthName = new Intl.DateTimeFormat('fr-FR', { month: 'long', year: 'numeric', timeZone: 'UTC' });
const monthOnly = new Intl.DateTimeFormat('fr-FR', { month: 'long', timeZone: 'UTC' });
const dayMonth = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'short', timeZone: tz });
const dayMonthUtc = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'short', timeZone: 'UTC' });
const weekday = new Intl.DateTimeFormat('fr-FR', { weekday: 'long', day: 'numeric', month: 'short', timeZone: 'UTC' });
/** « 2026-11 » → a date in that month; « 2026-11-30 » (a day, no time) is read in UTC so it stays that day. */
const ym = (m: string) => new Date(`${m}-01T00:00:00Z`);
const ymd = (d: string) => new Date(`${d}T00:00:00Z`);
const cap = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);

/** S45: what clients paid, nextrole's commission, and the payouts (simulated in the demo). */
@Component({
  selector: 'nr-pro-earnings',
  imports: [FormsModule, Icon, RouterLink, Pager],
  styleUrl: '../../../design/boards/S45-pro-earnings.css',
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd" style="max-width: 780px">
          <div class="row wrap" style="gap: 10px"><h1 class="d28">Revenus</h1><span class="badge bd-w"><span class="dot"></span>Mode démo : aucun vrai argent</span></div>
          <p class="b13 c-sec">Ce que vos clients ont payé, la commission de nextrole et ce qui vous est versé, chaque lundi.</p>
        </div>
        @if (data(); as d) {
          <div class="row wrap" style="gap: 8px">
          <label class="sel" style="width: 190px"><select aria-label="Mois" [ngModel]="d.month" (ngModelChange)="load($event)">
            @for (m of d.months; track m) { <option [value]="m">{{ month(m) }}</option> }
          </select><svg nrIcon="chevron-down"></svg></label>
          <a class="btn btn-secondary" routerLink="/pro/releve" [queryParams]="{ mois: d.month }"><svg nrIcon="download"></svg>Relevé de {{ monthShort(d.month) }} (PDF)</a>
          </div>
        }
      </div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!data()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      } @else {
        @let d = data()!;
        <div class="grid4">
          <div class="metric"><span class="c11m c-sec">Payé par vos clients</span><b class="d28">{{ dt(d.paidMillimes) }}</b>
            <span class="c11 c-sec">{{ plural(d.count, 'paiement', 'paiements') }} en {{ monthShort(d.month) }}</span></div>
          <div class="metric"><span class="c11m c-sec">Pour vous</span><b class="d28">{{ dt(d.netMillimes) }}</b>
            <span class="c11 c-sec">après {{ dt(d.commissionMillimes) }} de commission ({{ d.commissionPercent }}&nbsp;%)</span></div>
          <div class="metric"><span class="c11m c-sec">Déjà versé</span><b class="d28">{{ dt(d.paidOutMillimes) }}</b>
            <span class="c11 c-sec">{{ paidOutDays() || 'rien pour l’instant' }}</span></div>
          <div class="metric"><span class="c11m c-sec">Prochain versement</span><b class="d28">{{ d.next ? dt(d.next.netMillimes) : '—' }}</b>
            <span class="c11 c-sec">{{ d.next ? day(d.next.on) : 'aucun de prévu' }}</span></div>
        </div>
        <div class="cols">
          <div class="mc">
            <section class="card">
              <div class="card-h"><div><h2 class="h16">Payé par semaine</h2><p class="c11 c-sec">Montants payés par vos clients, avant commission.</p></div></div>
              @if (d.weeks.length) {
                <div class="wk" [attr.aria-label]="chartLabel()">
                  @for (w of d.weeks; track w.monday) {
                    <span class="c" [class.now]="w.current"><b>{{ dt(w.paidMillimes) }}</b><i [style.height.%]="height(w.paidMillimes)"></i></span>
                  }
                </div>
                <div class="xl">@for (w of d.weeks; track w.monday) { <span>Sem. du {{ short(w.monday) }}@if (w.current) { (en cours)}</span> }</div>
              } @else {
                <p class="b13 c-sec">Pas encore de semaine dans ce mois.</p>
              }
            </section>
            <section class="card">
              <div class="card-h"><h2 class="h16">Paiements de {{ monthShort(d.month) }}</h2><span class="c11m c-sec">{{ d.lines.length }}</span></div>
              @if (d.lines.length) {
                <div class="tbl-box"><table class="tbl">
                  <thead><tr><th scope="col">Date</th><th scope="col">Client</th><th scope="col" style="text-align: right">Payé</th>
                    <th scope="col" style="text-align: right">Pour vous</th><th scope="col">Versement</th></tr></thead>
                  <tbody>
                    @for (l of pageOf(d.lines, pgLines(), 20); track l.id) {
                      <tr>
                        <td>{{ paidDay(l.paidAt) }}</td><td class="wr"><b class="t13">{{ l.client }}</b><br><span class="c11 c-sec">{{ l.title }}</span></td>
                        <td class="num">{{ dt(l.paidMillimes) }}</td>
                        <td class="num"><b>{{ dt(l.netMillimes) }}</b><br><span class="c11 c-sec">commission {{ dt(l.commissionMillimes) }}</span></td>
                        <td>
                          @if (l.status === 'refunded') { <span class="badge bd-n">Remboursé au client</span> }
                          @else if (l.paidOut) { <span class="badge bd-s">Versé le {{ short(l.payoutOn!) }}</span> }
                          @else { <span class="badge bd-w">Le {{ short(l.payoutOn!) }}</span> }
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
                    <nr-pager [total]="d.lines.length" [size]="20" [(page)]="pgLines" label="Pages des lignes" /></div>
                <div class="row between wrap" style="padding: 4px 2px"><span class="b13 c-sec">Total de {{ monthShort(d.month) }}</span>
                  <span class="b13"><b>{{ dt(d.paidMillimes) }}</b> payés · <b>{{ dt(d.commissionMillimes) }}</b> de commission · <b class="c-brand">{{ dt(d.netMillimes) }}</b> pour vous</span></div>
              } @else {
                <p class="b13 c-sec">Aucun paiement ce mois-ci. Les séances payées par vos clients apparaissent ici.</p>
              }
            </section>
          </div>
          <div class="sc">
            <section class="card">
              <div class="card-h"><h2 class="h16">Versements</h2></div>
              @for (p of d.payouts; track p.on) {
                <div class="po"><b class="t13">{{ cap(day(p.on)) }}</b><b class="t13">{{ dt(p.netMillimes) }}</b>
                  <span class="c11 c-sec">{{ plural(p.count, 'paiement', 'paiements') }} · {{ p.done ? 'versé' : 'prévu' }}</span></div>
              } @empty {
                <p class="b13 c-sec">Aucun versement ce mois-ci.</p>
              }
            </section>
            <section class="card">
              <div class="card-h"><h2 class="h16">Mode démo</h2><span class="badge bd-w">Test</span></div>
              <p class="p12 c-sec">Les clients paient sur la page de test de Konnect. Aucun argent ne bouge : les versements sont simulés.</p>
            </section>
            <section class="card">
              <h2 class="h16">Comment ça marche</h2>
              <ul style="list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 10px">
                <li class="li"><svg nrIcon="check"></svg>Le client paie à la réservation.</li>
                <li class="li"><svg nrIcon="check"></svg>Séance : versée le lundi qui suit. Programme : versé après la première séance.</li>
                <li class="li"><svg nrIcon="check"></svg>Si vous refusez, ou si vous ne confirmez pas sous 24 h, le client est remboursé.</li>
              </ul>
              <p class="c11 c-sec">La commission de nextrole est de {{ d.commissionPercent }}&nbsp;%.</p>
            </section>
          </div>
        </div>
      }
    </main>
  `,
})
export class ProEarningsPage {
  protected readonly pgLines = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);

  protected readonly data = signal<Earnings | null>(null);
  protected readonly error = signal('');
  protected readonly dt = fmtDt;
  protected readonly plural = plural;
  protected readonly cap = cap;

  private readonly max = computed(() => Math.max(1, ...(this.data()?.weeks ?? []).map((w) => w.paidMillimes)));
  protected readonly chartLabel = computed(() =>
    `Payé par semaine : ${(this.data()?.weeks ?? []).map((w) => fmtDt(w.paidMillimes)).join(', ')}`);
  protected readonly paidOutDays = computed(() => {
    const days = (this.data()?.payouts ?? []).filter((p) => p.done).map((p) => this.short(p.on)).reverse();
    return days.length ? `le${days.length > 1 ? 's' : ''} ${days.join(', ')}` : '';
  });

  constructor() {
    void this.load(null);
  }

  protected async load(month: string | null): Promise<void> {
    this.error.set('');
    try {
      this.data.set(await this.api.get<Earnings>('/api/account/payments/earnings', { month }));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected height(millimes: number): number {
    return millimes ? Math.max(4, Math.round((millimes / this.max()) * 92)) : 0;
  }

  protected month(m: string): string {
    return cap(monthName.format(ym(m)));
  }

  protected monthShort(m: string): string {
    return monthOnly.format(ym(m));
  }

  /** « 2026-11-30 » → « lundi 30 nov. ». */
  protected day(d: string): string {
    return weekday.format(ymd(d));
  }

  protected short(d: string): string {
    return dayMonthUtc.format(ymd(d));
  }

  protected paidDay(at: string): string {
    return dayMonth.format(new Date(at));
  }
}
