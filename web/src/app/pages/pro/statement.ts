import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDt, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Earnings } from './earnings';

const monthName = new Intl.DateTimeFormat('fr-FR', { month: 'long', year: 'numeric', timeZone: 'UTC' });
const dayTunis = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'Africa/Tunis' });
const dayUtc = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });

/**
 * S45 « Relevé (PDF) »: the month's earnings alone on the page, to print or save as PDF with the
 * browser, like the CV. Outside the shell: nothing else prints. ?mois=2026-11.
 */
@Component({
  selector: 'nr-pro-statement',
  imports: [Icon, RouterLink],
  template: `
    <div class="bar">
      <a class="btn btn-ghost btn-sm" routerLink="/pro/revenus"><svg nrIcon="arrow-left"></svg>Retour aux revenus</a>
      <span class="b13 c-sec">Dans la fenêtre d’impression, choisissez « Enregistrer au format PDF ».</span>
      <button class="btn btn-primary btn-sm" type="button" [disabled]="!data()" (click)="print()"><svg nrIcon="download"></svg>Imprimer ou enregistrer en PDF</button>
    </div>
    @if (error()) {
      <div class="callout danger" role="alert" style="max-width: 794px; margin: 24px auto">{{ error() }}</div>
    } @else if (data(); as d) {
      <article class="page">
        <header class="top">
          <div><b class="brand">nextrole</b><p class="muted">Relevé des revenus</p></div>
          <div class="right"><b>{{ month(d.month) }}</b><p class="muted">{{ auth.user()?.displayName }}</p></div>
        </header>
        <p class="demo">Mode démo : aucun vrai argent. Montants en dinars tunisiens.</p>
        <section class="totals">
          <div><span class="muted">Payé par vos clients</span><b>{{ dt(d.paidMillimes) }}</b><span class="muted">{{ plural(d.count, 'paiement', 'paiements') }}</span></div>
          <div><span class="muted">Commission ({{ d.commissionPercent }} %)</span><b>{{ dt(d.commissionMillimes) }}</b></div>
          <div><span class="muted">Pour vous</span><b>{{ dt(d.netMillimes) }}</b></div>
          <div><span class="muted">Déjà versé</span><b>{{ dt(d.paidOutMillimes) }}</b></div>
        </section>
        <h2>Paiements</h2>
        <table>
          <thead><tr><th>Date</th><th>Client</th><th>Prestation</th><th class="n">Payé</th><th class="n">Commission</th><th class="n">Pour vous</th><th>Versement</th></tr></thead>
          <tbody>
            @for (l of d.lines; track l.id) {
              <tr [class.refund]="l.status === 'refunded'">
                <td class="d">{{ paid(l.paidAt) }}</td><td>{{ l.client }}</td><td>{{ l.title }}</td>
                <td class="n">{{ dt(l.paidMillimes) }}</td><td class="n">{{ dt(l.commissionMillimes) }}</td><td class="n">{{ dt(l.netMillimes) }}</td>
                <td>{{ payout(l) }}</td>
              </tr>
            } @empty { <tr><td colspan="7" class="muted">Aucun paiement ce mois-ci.</td></tr> }
          </tbody>
          @if (d.lines.length) {
            <tfoot><tr><td colspan="3">Total</td><td class="n">{{ dt(d.paidMillimes) }}</td><td class="n">{{ dt(d.commissionMillimes) }}</td><td class="n">{{ dt(d.netMillimes) }}</td><td></td></tr></tfoot>
          }
        </table>
        @if (d.payouts.length) {
          <h2>Versements</h2>
          <table>
            <thead><tr><th>Date</th><th>Paiements</th><th class="n">Montant</th><th>État</th></tr></thead>
            <tbody>
              @for (p of d.payouts; track p.on) {
                <tr><td>{{ day(p.on) }}</td><td>{{ p.count }}</td><td class="n">{{ dt(p.netMillimes) }}</td><td>{{ p.done ? 'Versé' : 'Prévu' }}</td></tr>
              }
            </tbody>
          </table>
        }
        <footer class="muted">Édité le {{ today }} depuis nextrole.</footer>
      </article>
    } @else {
      <div class="loading sk"><span class="spin"></span>Chargement…</div>
    }
  `,
  styles: `
    :host { display: block; min-height: 100vh; background: #eef2ef; }
    .bar { position: sticky; top: 0; z-index: 2; display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;
      padding: 10px 18px; background: #fff; border-bottom: 1px solid #e2e8e3; }
    .page { width: 794px; min-height: 1060px; box-sizing: border-box; margin: 24px auto 48px; padding: 48px 52px; background: #fff;
      box-shadow: 0 6px 16px rgba(24, 44, 37, .12); color: #182c25; font: 400 12px/18px var(--font); }
    .top { display: flex; justify-content: space-between; align-items: flex-start; border-bottom: 2px solid #173a2c; padding-bottom: 14px; }
    .top p { margin: 2px 0 0; }
    .right { text-align: end; }
    .brand { font: 700 20px/24px var(--font); color: #173a2c; }
    .muted { color: #5f6b65; }
    .demo { margin: 14px 0 0; padding: 8px 12px; background: #fff4e5; border-radius: 8px; font-weight: 600; }
    .totals { display: grid; grid-template-columns: repeat(4, 1fr); gap: 12px; margin: 20px 0 8px; }
    .totals div { display: flex; flex-direction: column; gap: 2px; border: 1px solid #e2e8e3; border-radius: 10px; padding: 12px; }
    .totals b { font: 700 16px/22px var(--font); }
    h2 { font: 600 14px/20px var(--font); margin: 22px 0 8px; }
    table { width: 100%; border-collapse: collapse; }
    td.d { white-space: nowrap; }
    th, td { text-align: start; padding: 7px 6px; border-bottom: 1px solid #e9eeea; vertical-align: top; }
    th { font-weight: 600; color: #5f6b65; font-size: 11px; }
    .n { text-align: end; white-space: nowrap; }
    tfoot td { font-weight: 700; border-top: 2px solid #182c25; }
    tr.refund td { color: #8a948f; text-decoration: line-through; }
    footer { margin-top: 28px; font-size: 11px; }
    @media print {
      :host { background: #fff; }
      .bar { display: none; }
      .page { margin: 0; box-shadow: none; width: auto; min-height: 0; padding: 12mm 16mm; -webkit-box-decoration-break: clone; box-decoration-break: clone; }
    }
  `,
})
export class EarningsStatement {
  protected readonly plural = plural;
  private readonly api = inject(Api);
  protected readonly auth = inject(Auth);
  private readonly wanted = inject(ActivatedRoute).snapshot.queryParamMap.get('mois');
  protected readonly data = signal<Earnings | null>(null);
  protected readonly error = signal('');
  protected readonly dt = fmtDt;
  protected readonly today = dayTunis.format(new Date());

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const month = this.wanted && /^\d{4}-\d{2}$/.test(this.wanted) ? this.wanted : null;
      const d = await this.api.get<Earnings>('/api/account/payments/earnings', { month });
      this.data.set(d);
      document.title = `Relevé ${d.month} · nextrole`;
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected month(m: string): string {
    const s = monthName.format(new Date(`${m}-01T00:00:00Z`));
    return s.charAt(0).toUpperCase() + s.slice(1);
  }

  protected day(d: string): string {
    return dayUtc.format(new Date(`${d}T00:00:00Z`));
  }

  protected paid(at: string): string {
    return dayTunis.format(new Date(at));
  }

  protected payout(l: Earnings['lines'][number]): string {
    if (l.status === 'refunded') return 'Remboursé';
    if (!l.payoutOn) return '–';
    return (l.paidOut ? 'Versé le ' : 'Prévu le ') + this.day(l.payoutOn);
  }

  protected print(): void {
    window.print();
  }
}
