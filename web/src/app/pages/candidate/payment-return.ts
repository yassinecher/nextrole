import { Component, DestroyRef, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDt } from '../../core/format';
import { Icon } from '../../core/icons';

interface Order {
  id: string; kind: 'pass' | 'coach_session'; passDays: number | null; bookingId: string | null; title: string;
  amountMillimes: number; status: 'created' | 'pending' | 'paid' | 'failed' | 'expired' | 'refunded'; payUrl: string | null;
}

/** Where Konnect sends the payer back: asks account until the payment is known (2 minutes at most). */
@Component({
  selector: 'nr-payment-return',
  imports: [RouterLink, Icon],
  template: `
    <main class="main" style="min-height: 100vh; display: grid; place-items: center">
      <section class="empty card" style="max-width: 460px" aria-live="polite">
        <a class="brand" routerLink="/app" style="color: #173a2c">nextrole</a>
        @if (error()) {
          <h1 class="h22">Paiement introuvable</h1>
          <p class="b13 c-sec">{{ error() }}</p>
          <a class="btn btn-secondary" routerLink="/app">Retour à l’accueil</a>
        } @else if (!order() || waiting()) {
          <span class="spin" aria-hidden="true"></span>
          <h1 class="h22">Nous vérifions votre paiement</h1>
          <p class="b13 c-sec">Konnect nous répond en général en quelques secondes. Ne fermez pas cette page.</p>
        } @else {
          @let o = order()!;
          @switch (o.status) {
            @case ('paid') {
              <span class="badge bd-s"><svg nrIcon="check" class="ic-12"></svg>Paiement reçu · {{ dt(o.amountMillimes) }}</span>
              @if (o.kind === 'pass') {
                <h1 class="h22">Votre {{ o.title }} est actif</h1>
                <p class="b13 c-sec">Entraînez-vous sans limite. Le pass s’ajoute à la suite d’un pass en cours.</p>
                <a class="btn btn-primary" routerLink="/app/entrainement">Aller à la Salle d’entraînement</a>
              } @else {
                <h1 class="h22">Votre séance est payée</h1>
                <p class="b13 c-sec">Le coach confirme sous 24 h. Sinon, vous êtes remboursé.</p>
                <a class="btn btn-primary" [routerLink]="['/app/reservations', o.bookingId]">Voir ma réservation</a>
              }
            }
            @case ('refunded') {
              <h1 class="h22">Paiement remboursé</h1>
              <p class="b13 c-sec">{{ o.title }} · {{ dt(o.amountMillimes) }}. Mode démo : aucun argent n’a bougé.</p>
              <a class="btn btn-secondary" routerLink="/app">Retour à l’accueil</a>
            }
            @case ('pending') {
              <h1 class="h22">Paiement pas encore reçu</h1>
              <p class="b13 c-sec">Konnect ne nous a pas encore dit que le paiement est fait. Vous pouvez reprendre la page de paiement.</p>
              @if (o.payUrl) { <button class="btn btn-primary" type="button" (click)="resume(o.payUrl)">Reprendre le paiement</button> }
              <button class="btn btn-ghost" type="button" (click)="again()">Vérifier encore</button>
            }
            @default {
              <h1 class="h22">{{ o.status === 'expired' ? 'Le délai de paiement est passé' : 'Le paiement n’a pas abouti' }}</h1>
              <p class="b13 c-sec">Aucun montant n’a été pris pour {{ o.title }}. Vous pouvez recommencer.</p>
              @if (o.kind === 'pass') { <a class="btn btn-primary" routerLink="/app/pass">Voir les pass</a> }
              @else { <a class="btn btn-primary" [routerLink]="['/app/reservations', o.bookingId]">Voir ma réservation</a> }
            }
          }
        }
        <p class="c11 c-sec">Mode démo : le paiement passe par la page de test de Konnect, aucun vrai argent.</p>
      </section>
    </main>
  `,
})
export class PaymentReturn {
  private readonly api = inject(Api);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;

  protected readonly order = signal<Order | null>(null);
  protected readonly waiting = signal(true);
  protected readonly error = signal('');
  protected readonly dt = fmtDt;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private tries = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.stop());
    const id = this.query.get('commande');
    if (!id || this.query.has('erreur')) {
      this.error.set('Ce lien de paiement n’est plus valable. Si un montant a été pris, il apparaîtra dans quelques minutes.');
    } else {
      void this.poll(id);
    }
  }

  protected again(): void {
    const id = this.order()?.id;
    if (!id) return;
    this.tries = 0;
    this.waiting.set(true);
    void this.poll(id);
  }

  protected resume(url: string): void {
    window.location.assign(url);
  }

  private async poll(id: string): Promise<void> {
    this.stop();
    try {
      const o = await this.api.get<Order>(`/api/account/payments/${id}`);
      this.order.set(o);
      const open = o.status === 'pending' || o.status === 'created';
      if (open && ++this.tries < 40) {
        this.timer = setTimeout(() => void this.poll(id), 3000);
        return;
      }
      this.waiting.set(false);
    } catch (e) {
      this.error.set((e as ApiError).status === 404 ? 'Ce paiement n’existe pas, ou il est lié à un autre compte.' : messageOf(e));
    }
  }

  private stop(): void {
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
  }
}
