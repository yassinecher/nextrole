import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { afterCoupon, Coupon, CouponField } from '../candidate/coupon';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDateTime, fmtDt, fmtLong, fmtMinutes, fmtTime, stars } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { Booking, BOOKING_STATUS, bookingTitle } from './common';
import { SlotPicker } from './slot-picker';

/** A booking seen by the candidate: pay, the visio link, the report, the review, cancel, the next session. */
@Component({
  selector: 'nr-booking',
  imports: [FormsModule, RouterLink, Icon, Confirm, SlotPicker, CouponField],
  styles: `
    .rate{display:flex;gap:4px}
    .rate button{border:0;background:none;font-size:26px;line-height:30px;color:var(--border-strong);cursor:pointer;padding:0 2px}
    .rate button.on{color:#d99a1e}
    .gt{width:100%;border-collapse:collapse;font:400 13px/18px var(--font)}
    .gt th{font:600 11px/14px var(--font);color:#5f6b65;text-align: start;padding:8px 10px;border-bottom:1px solid var(--border-default)}
    .gt td{padding:10px;border-bottom:1px solid var(--border-default);vertical-align:top}
    .gt td.n,.gt th.n{text-align:center;width:74px}
  `,
  template: `
    <main class="main">
      <a class="tnote" routerLink="/app/coachs"><svg nrIcon="arrow-left" class="ic-14"></svg>Coachs et réservations</a>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!booking()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let b = booking()!;
        <div class="ph">
          <div class="hd"><span class="badge" [class]="status[b.status].badge" style="align-self: flex-start">{{ status[b.status].label }}</span>
            <h1 class="d28">{{ title(b) }}</h1>
            <p class="b13 c-sec">Avec {{ b.coachName }} · {{ long(b.startsAt) }} à {{ time(b.startsAt) }} · {{ minutes(b.minutes) }}</p></div>
          <a class="btn btn-secondary" routerLink="/app/messages" [queryParams]="{ coach: b.coachId }"><svg nrIcon="message"></svg>Écrire à {{ first(b.coachName) }}</a>
        </div>
        <div class="cols">
          <div class="mc">
            @switch (b.status) {
              @case ('awaiting_payment') {
                <section class="card" aria-label="Paiement">
                  <h2 class="h16">Payez pour garder ce créneau</h2>
                  <p class="b13 c-sec">Le créneau vous est gardé 30 minutes. Paiement par carte, sur la page sécurisée de Konnect (mode démo : aucun vrai paiement).</p>
                  @if (payError()) { <p class="callout danger" role="alert">{{ payError() }}</p> }
                  <nr-coupon [(applied)]="coupon" />
                  @let toPay = afterCoupon(b.priceMillimes, coupon());
                  <div class="row between wrap"><b class="h18">@if (coupon()) { <s class="t14 c-sec">{{ dt(b.priceMillimes) }}</s> }{{ dt(toPay) }}</b>
                    <button class="btn btn-primary btn-lg" type="button" [disabled]="paying()" (click)="pay(b)"><svg nrIcon="card"></svg>{{ paying() ? (toPay === 0 ? 'Validation…' : 'Ouverture du paiement…') : (toPay === 0 ? 'Valider sans payer' : 'Payer ' + dt(toPay)) }}</button></div>
                </section>
              }
              @case ('requested') {
                <div class="callout warn"><svg nrIcon="clock"></svg><span>{{ first(b.coachName) }} confirme avant le {{ dateTime(b.confirmBefore) }}. Sinon, la réservation est annulée et votre paiement est remboursé.</span></div>
              }
              @case ('confirmed') {
                <section class="card" aria-label="La visio">
                  <h2 class="h16">La séance</h2>
                  @if (b.meetingUrl) {
                    <p class="b13 c-sec">La séance a lieu en visio. Le lien s’ouvre dans un nouvel onglet. La vidéo n’est jamais enregistrée.</p>
                    <a class="btn btn-primary" [href]="b.meetingUrl" target="_blank" rel="noopener noreferrer"><svg nrIcon="video"></svg>Rejoindre la visio</a>
                  } @else {
                    <p class="b13 c-sec">{{ first(b.coachName) }} vous envoie le lien de la visio avant la séance.</p>
                  }
                </section>
              }
              @case ('done') {
                @if (!b.report) { <div class="callout"><svg nrIcon="file-text"></svg><span>La séance est terminée. {{ first(b.coachName) }} prépare son compte rendu.</span></div> }
              }
            }
            @if (b.report; as r) {
              <section class="card" aria-labelledby="h-report">
                <h2 class="h16" id="h-report">Le compte rendu de {{ first(b.coachName) }}</h2>
                @if (r.message) { <p class="b13" style="white-space: pre-line">{{ r.message }}</p> }
                <div class="grid3">
                  <div class="col" style="gap: 4px"><b class="t13">Acquis</b><p class="b13 c-sec" style="white-space: pre-line">{{ r.acquired || '—' }}</p></div>
                  <div class="col" style="gap: 4px"><b class="t13">À travailler</b><p class="b13 c-sec" style="white-space: pre-line">{{ r.toWork || '—' }}</p></div>
                  <div class="col" style="gap: 4px"><b class="t13">Prochaine étape</b><p class="b13 c-sec" style="white-space: pre-line">{{ r.next || '—' }}</p></div>
                </div>
                @if (r.grid.length) {
                  <table class="gt">
                    <thead><tr><th scope="col">Question</th><th class="n" scope="col">Répond</th><th class="n" scope="col">Structure</th><th class="n" scope="col">Exemples</th></tr></thead>
                    <tbody>
                      @for (g of r.grid; track $index) {
                        <tr><td>{{ g.question }}@if (g.note) { <br><span class="c11 c-sec">{{ g.note }}</span> }</td>
                          <td class="n">{{ g.answers ?? '—' }}</td><td class="n">{{ g.structure ?? '—' }}</td><td class="n">{{ g.examples ?? '—' }}</td></tr>
                      }
                    </tbody>
                  </table>
                  <p class="c11 c-sec">Notes sur 5. Elles portent sur vos réponses, jamais sur vous.</p>
                }
              </section>
            }
            @if (b.canReview) {
              <form class="card" aria-labelledby="h-review" (ngSubmit)="review(b)">
                <h2 class="h16" id="h-review">Votre avis sur la séance</h2>
                <div class="rate" role="radiogroup" aria-label="Note">
                  @for (n of [1, 2, 3, 4, 5]; track n) {
                    <button type="button" role="radio" [attr.aria-checked]="rating === n" [attr.aria-label]="n + ' sur 5'" [class.on]="n <= rating" (click)="rating = n">★</button>
                  }
                </div>
                <label class="field"><span class="lbl">Votre commentaire <span class="c-sec" style="font-weight: 400">(facultatif)</span></span>
                  <span class="input area"><textarea name="text" maxlength="1000" style="min-height: 80px" [(ngModel)]="reviewText" placeholder="Ce qui vous a aidé, ce qui manquait."></textarea></span></label>
                <p class="hint">Votre avis est publié avec votre prénom et l’initiale de votre nom. Le coach peut y répondre une fois.</p>
                @if (reviewError()) { <p class="callout danger" role="alert">{{ reviewError() }}</p> }
                <button class="btn btn-primary" type="submit" [disabled]="!rating || busy()">Publier mon avis</button>
              </form>
            } @else if (b.reviewStars) {
              <div class="callout"><svg nrIcon="star"></svg><span>Votre avis : <span style="color: #d99a1e">{{ stars(b.reviewStars) }}</span>. Merci.</span></div>
            }
            @if (b.canBookNext && b.formatId) {
              <section class="card" aria-labelledby="h-next">
                <h2 class="h16" id="h-next">Réserver la séance suivante</h2>
                <p class="b13 c-sec">Elle est comprise dans le programme : rien à payer.</p>
                <nr-slot-picker [coachId]="b.coachId" [formatId]="b.formatId" [reload]="reload()" [(slot)]="nextSlot" />
                @if (nextError()) { <p class="callout danger" role="alert">{{ nextError() }}</p> }
                <button class="btn btn-primary" type="button" [disabled]="!nextSlot() || busy()" (click)="bookNext(b)">Réserver ce créneau</button>
              </section>
            }
          </div>
          <aside class="sc">
            <section class="card" aria-label="La réservation">
              <h2 class="h16">La réservation</h2>
              <div class="col" style="gap: 10px">
                <div class="stat"><span>Date</span><b>{{ long(b.startsAt) }}, {{ time(b.startsAt) }} (heure de Tunis)</b></div>
                <div class="stat"><span>Durée</span><b>{{ minutes(b.minutes) }}</b></div>
                <div class="stat"><span>Prix</span><b>{{ b.priceMillimes ? dt(b.priceMillimes) : 'Compris dans le programme' }}</b></div>
                @if (b.goal) { <div class="stat"><span>Ce que vous voulez travailler</span><b style="font-weight: 400; white-space: pre-line">{{ b.goal }}</b></div> }
              </div>
              @if (b.canCancel) {
                <hr class="divider">
                <button class="btn btn-ghost btn-sm" type="button" style="align-self: flex-start" (click)="askCancel(b)">Annuler la réservation</button>
                <p class="c11 c-sec">Annulation gratuite jusqu’à 24 h avant. Vous êtes remboursé.</p>
              }
            </section>
          </aside>
        </div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class BookingPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;

  protected readonly booking = signal<Booking | null>(null);
  protected readonly error = signal('');
  protected readonly payError = signal('');
  protected readonly reviewError = signal('');
  protected readonly nextError = signal('');
  protected readonly paying = signal(false);
  protected readonly coupon = signal<Coupon | null>(null);
  protected readonly afterCoupon = afterCoupon;
  protected readonly busy = signal(false);
  protected readonly nextSlot = signal<string | null>(null);
  protected readonly reload = signal(0);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly status = BOOKING_STATUS;
  protected readonly title = bookingTitle;
  protected readonly dt = fmtDt;
  protected readonly time = fmtTime;
  protected readonly dateTime = fmtDateTime;
  protected readonly minutes = fmtMinutes;
  protected readonly stars = stars;
  protected readonly coachFirst = computed(() => this.first(this.booking()?.coachName ?? null));
  protected rating = 0;
  protected reviewText = '';

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.booking.set(await this.api.get<Booking>(`/api/coach/bookings/${this.id}`));
    } catch (e) {
      this.error.set((e as ApiError).status === 404 ? 'Cette réservation n’existe pas.' : messageOf(e));
    }
  }

  protected long(v: string): string {
    return fmtLong(new Date(v));
  }

  protected first(name: string | null): string {
    return name?.split(' ')[0] || 'Le coach';
  }

  protected async pay(b: Booking): Promise<void> {
    this.paying.set(true);
    this.payError.set('');
    try {
      const order = await this.api.post<{ payUrl: string }>('/api/account/payments', { kind: 'coach_session', bookingId: b.id, coupon: this.coupon()?.code ?? null });
      window.location.assign(order.payUrl);
    } catch (e) {
      this.payError.set(messageOf(e));
      this.paying.set(false);
    }
  }

  protected async review(b: Booking): Promise<void> {
    this.busy.set(true);
    this.reviewError.set('');
    try {
      this.booking.set(await this.api.post<Booking>(`/api/coach/bookings/${b.id}/review`,
        { stars: this.rating, text: this.reviewText.trim() || null }));
      this.toast.ok('Merci pour votre avis.');
    } catch (e) {
      this.reviewError.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async bookNext(b: Booking): Promise<void> {
    this.busy.set(true);
    this.nextError.set('');
    try {
      const next = await this.api.post<Booking>(`/api/coach/bookings/${b.id}/next`, { startsAt: this.nextSlot() });
      this.toast.ok(`Séance ${next.sessionNumber} réservée. ${this.first(b.coachName)} la confirme sous 24 h.`);
      this.nextSlot.set(null);
      await this.load();
      this.reload.update((n) => n + 1);
    } catch (e) {
      this.nextError.set(messageOf(e));
      if ((e as ApiError).code === 'slot_taken') this.reload.update((n) => n + 1);
    } finally {
      this.busy.set(false);
    }
  }

  protected askCancel(b: Booking): void {
    this.ask.set({
      title: 'Annuler la réservation ?',
      text: b.paidAt ? 'Le créneau est libéré et votre paiement est remboursé.' : 'Le créneau est libéré.',
      confirm: 'Annuler la réservation',
      danger: true,
      run: async () => {
        this.booking.set(await this.api.post<Booking>(`/api/coach/bookings/${b.id}/cancel`));
        this.toast.ok('Réservation annulée.');
      },
    });
  }
}
