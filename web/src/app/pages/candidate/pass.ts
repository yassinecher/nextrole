import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { afterCoupon, Coupon, CouponField } from './coupon';

interface Pass { days: number; priceMillimes: number }
interface Passes { ready: boolean; passes: Pass[] }
interface Practice { pass: { endsAt: string } | null }

const COPY: Record<number, { title: string; line: string }> = {
  7: { title: 'Pass 7 jours', line: 'Pour un entretien qui arrive vite.' },
  30: { title: 'Pass 30 jours', line: 'Pour une période de recherche active.' },
  90: { title: 'Pass 90 jours', line: 'Pour une recherche au long cours.' },
};

/** S17: the three passes. « Choisir » opens Konnect's sandbox page; nothing is renewed. */
@Component({
  selector: 'nr-pass',
  imports: [RouterLink, Icon, CouponField],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <div class="row wrap" style="gap: 10px"><h1 class="d28">Pass Coach</h1><span class="badge bd-w"><span class="dot"></span>Mode démo : aucun vrai paiement</span></div>
          <p class="b13 c-sec">Pour s’entraîner sans limite avant un entretien.</p>
        </div>
      </div>
      @if (active(); as until) {
        <div class="callout brand" role="status"><svg nrIcon="check" class="ic-14"></svg>Votre Pass Coach est actif jusqu’au {{ day(until) }}. Un nouveau pass commence à sa fin.
          <a class="c11s" routerLink="/app/entrainement">Aller à la Salle d’entraînement</a></div>
      }
      @if (data() && !data()!.ready && coupon()?.percent !== 100) {
        <div class="callout warn" role="status">Le paiement n’est pas encore configuré. Revenez bientôt, ou utilisez un code promo.</div>
      }
      <nr-coupon [(applied)]="coupon" />
      @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
      @if (!data()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <div class="grid3" style="gap: 20px; align-items: stretch">
          @for (p of data()!.passes; track p.days) {
            @let star = p.days === 30;
            <section [class]="star ? 'hero' : 'card'" [attr.aria-label]="copy(p).title"
                     style="padding: 24px; gap: 16px" [style.border-radius]="star ? '12px' : null">
              <div style="display: flex; flex-direction: column; gap: 4px">
                <div class="row between"><h2 class="h18">{{ copy(p).title }}</h2>@if (star) { <span class="badge bd-a">Conseillé</span> }</div>
                <p class="b13" [class.c-sec]="!star" [class.c-onbm]="star">{{ copy(p).line }}</p>
              </div>
              <span class="row" style="gap: 6px; align-items: baseline">@if (coupon()) { <s class="t14" [class.c-sec]="!star" [class.c-onbm]="star">{{ p.priceMillimes / 1000 }}</s> }<b class="sc40">{{ price(p) / 1000 }}</b><span class="t14" [class.c-sec]="!star" [class.c-onbm]="star">DT</span></span>
              <ul style="list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 10px">
                @for (item of included; track item) {
                  <li class="li"><svg nrIcon="check" [style.color]="star ? '#d7f968' : null"></svg>{{ item }}</li>
                }
              </ul>
              <button type="button" class="btn btn-block" [class.btn-accent]="star" [class.btn-secondary]="!star" style="margin-top: auto"
                      [disabled]="(!data()!.ready && price(p) > 0) || busy() !== null" (click)="buy(p)">
                {{ busy() === p.days ? (price(p) === 0 ? 'Activation…' : 'Ouverture du paiement…') : (price(p) === 0 ? 'Activer ce pass' : 'Choisir ce pass') }}</button>
            </section>
          }
        </div>
      }
      <div class="grid3" style="gap: 20px">
        <div class="info"><span class="tile"><svg nrIcon="card" class="ic-18"></svg></span><div class="tx"><b class="t13">Paiement unique</b><p class="p12 c-sec">Pas d’abonnement, pas de renouvellement automatique.</p></div></div>
        <div class="info"><span class="tile"><svg nrIcon="clock" class="ic-18"></svg></span><div class="tx"><b class="t13">Début le jour du paiement</b><p class="p12 c-sec">Si un pass est en cours, le nouveau commence à sa fin.</p></div></div>
        <div class="info"><span class="tile"><svg nrIcon="check" class="ic-18"></svg></span><div class="tx"><b class="t13">Le reste ne change pas</b><p class="p12 c-sec">Recherche, CV, lettres et candidatures restent accessibles sans pass.</p></div></div>
      </div>
      <p class="c11 c-sec">Prix en dinars tunisiens (DT). Mode démo : vous payez sur la page de test de Konnect, aucun vrai argent ne passe.</p>
    </main>
  `,
})
export class PassPage {
  private readonly api = inject(Api);

  protected readonly data = signal<Passes | null>(null);
  protected readonly active = signal<string | null>(null);
  protected readonly busy = signal<number | null>(null);
  protected readonly error = signal('');
  protected readonly coupon = signal<Coupon | null>(null);
  protected readonly day = fmtDay;
  protected readonly included = ['Entraînement illimité', 'En français, en anglais ou en arabe', 'Un avis de l’IA sur chaque réponse'];

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.data.set(await this.api.get<Passes>('/api/account/payments/passes'));
    } catch (e) {
      this.error.set(messageOf(e));
    }
    try {
      this.active.set((await this.api.get<Practice>('/api/coach/practice')).pass?.endsAt ?? null);
    } catch {
      // The pass status is a help, not a must: the page works without it.
    }
  }

  protected price(p: Pass): number {
    return afterCoupon(p.priceMillimes, this.coupon());
  }

  protected copy(p: Pass): { title: string; line: string } {
    return COPY[p.days] ?? { title: `Pass ${p.days} jours`, line: '' };
  }

  protected async buy(p: Pass): Promise<void> {
    this.busy.set(p.days);
    this.error.set('');
    try {
      const started = await this.api.post<{ orderId: string; payUrl: string }>('/api/account/payments', { kind: 'pass', days: p.days, coupon: this.coupon()?.code ?? null });
      window.location.assign(started.payUrl);
    } catch (e) {
      this.error.set(messageOf(e));
      this.busy.set(null);
    }
  }
}
