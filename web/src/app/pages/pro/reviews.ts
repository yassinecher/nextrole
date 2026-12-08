import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { fmtDay, fmtRating, plural, stars } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { pageOf, Pager } from '../../core/pager';

interface ReviewItem {
  bookingId: string; author: string; formatTitle: string; stars: number; text: string | null; reply: string | null;
  createdAt: string; flagged: boolean; hidden: boolean;
}
interface Reviews { rating: number | null; count: number; stars: number[]; formats: { title: string; count: number; rating: number }[]; items: ReviewItem[] }

/** S46: the coach's reviews: the rating, one public reply per review, and the flag for the team. */
@Component({
  selector: 'nr-pro-reviews',
  imports: [FormsModule, Icon, Confirm, Pager],
  styleUrl: '../../../design/boards/S46-pro-reviews.css',
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Avis</h1>
        <p class="b13 c-sec">Les avis de vos clients, laissés après une séance terminée. Ils sont publics sur votre profil.</p></div></div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!data()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let d = data()!;
        <section class="card sum" aria-label="Votre note">
          <div class="col" style="gap: 4px"><span class="big">{{ rating(d.rating) }}</span>
            <span class="stars" aria-hidden="true">{{ stars(d.rating) }}</span><span class="c11 c-sec">{{ plural(d.count, 'avis', 'avis') }}</span></div>
          <div class="col" style="gap: 6px">
            @for (n of d.stars; track $index; let i = $index) {
              <div class="dist"><span>{{ 5 - i }} ★</span><span class="tr"><span [style.width.%]="d.count ? n / d.count * 100 : 0"></span></span><span>{{ n }}</span></div>
            }
          </div>
          <div class="col" style="gap: 10px">
            @for (f of d.formats; track f.title) {
              <div class="crit"><span class="b12">{{ f.title }}</span><b class="b12">{{ rating(f.rating) }} · {{ f.count }}</b>
                <span class="tr"><span [style.width.%]="f.rating * 20"></span></span></div>
            } @empty { <span class="c11 c-sec">Les notes par programme s’afficheront ici.</span> }
          </div>
        </section>
        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-list">
              <h2 class="h16" id="h-list">Tous les avis</h2>
              @for (r of pageOf(d.items, pgReviews(), 20); track r.bookingId) {
                <div class="rv">
                  <div class="row between wrap"><span class="b13"><span class="stars" [attr.aria-label]="r.stars + ' sur 5'">{{ stars(r.stars) }}</span>&ngsp;<b>{{ r.author }}</b> · {{ r.formatTitle }}</span>
                    <span class="row" style="gap: 6px">
                      @if (r.hidden) { <span class="badge bd-o">Masqué par l’équipe</span> }
                      @else if (r.flagged) { <span class="badge bd-w">Signalé · en vérification</span> }
                      <span class="c11 c-sec">{{ day(r.createdAt) }}</span></span></div>
                  @if (r.text) { <p class="b13">{{ r.text }}</p> }
                  @if (r.reply) {
                    <p class="rep"><b>Votre réponse :</b> {{ r.reply }}</p>
                  } @else if (!r.hidden) {
                    @if (replying() === r.bookingId) {
                      <form class="col" style="gap: 8px" (ngSubmit)="reply(r)">
                        <span class="input area"><textarea name="reply" maxlength="600" style="min-height: 72px" [(ngModel)]="replyText" aria-label="Votre réponse"
                          placeholder="Merci, et ce que vous en retenez."></textarea></span>
                        <div class="row between"><span class="c11 c-sec">Une seule réponse par avis. Elle est publique.</span>
                          <span class="row" style="gap: 6px"><button class="btn btn-ghost btn-sm" type="button" (click)="replying.set(null)">Annuler</button>
                            <button class="btn btn-primary btn-sm" type="submit" [disabled]="busy() || !replyText.trim()">Publier la réponse</button></span></div>
                      </form>
                    } @else {
                      <div class="row" style="gap: 6px">
                        <button class="btn btn-secondary btn-sm" type="button" (click)="replying.set(r.bookingId); replyText = ''">Répondre</button>
                        @if (!r.flagged) { <button class="btn btn-ghost btn-sm" type="button" (click)="askFlag(r)">Signaler l’avis</button> }
                      </div>
                    }
                  }
                </div>
              } @empty {
                <p class="b13 c-sec">Pas encore d’avis. Ils arrivent après vos premières séances.</p>
              }
              <nr-pager [total]="d.items.length" [size]="20" [(page)]="pgReviews" label="Pages des avis" />
            </section>
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-rules">
              <h2 class="h16" id="h-rules">Les règles des avis</h2>
              <span class="li"><svg nrIcon="check"></svg>Seul un client d’une séance terminée peut laisser un avis.</span>
              <span class="li"><svg nrIcon="check"></svg>Vous répondez une fois, publiquement.</span>
              <span class="li"><svg nrIcon="check"></svg>Un avis injurieux, faux ou hors sujet : signalez-le, l’équipe le vérifie.</span>
              <span class="li"><svg nrIcon="x"></svg>Un avis n’est jamais masqué parce qu’il est négatif.</span>
            </section>
          </aside>
        </div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class ProReviewsPage {
  protected readonly pgReviews = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly data = signal<Reviews | null>(null);
  protected readonly error = signal('');
  protected readonly replying = signal<string | null>(null);
  protected readonly busy = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly rating = fmtRating;
  protected readonly stars = stars;
  protected readonly plural = plural;
  protected readonly day = fmtDay;
  protected replyText = '';

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.data.set(await this.api.get<Reviews>('/api/coach/pro/reviews'));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async reply(r: ReviewItem): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.post(`/api/coach/pro/reviews/${r.bookingId}/reply`, { reply: this.replyText.trim() });
      this.replying.set(null);
      this.toast.ok('Réponse publiée.');
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected askFlag(r: ReviewItem): void {
    this.ask.set({
      title: 'Signaler cet avis ?',
      text: 'L’équipe le relit. Il n’est masqué que s’il est injurieux, faux ou hors sujet.',
      confirm: 'Signaler',
      run: async () => {
        await this.api.post(`/api/coach/pro/reviews/${r.bookingId}/flag`);
        this.toast.ok('Avis signalé à l’équipe.');
        await this.load();
      },
    });
  }
}
