import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { ago, fmtDateTime, fmtDt, fmtRating, fmtTime, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Booking, bookingTitle, Thread } from '../coaching/common';
import { score } from '../practice/common';

interface ReviewItem { bookingId: string; author: string; formatTitle: string; stars: number; text: string | null; createdAt: string }
interface ProHome {
  name: string; status: string;
  stats: {
    clients: number; allClients: number; sharing: number; weekSessions: number; requests: number;
    rating: number | null; reviews: number; monthPaidMillimes: number; monthNetMillimes: number; commissionPercent: number;
  };
  requests: Booking[]; unread: Thread[]; toReview: ReviewItem[]; toReport: Booking[]; week: Booking[];
  shared: { id: string; name: string; score: number | null; answers: number }[];
}

const WEEKDAY = new Intl.DateTimeFormat('fr-FR', { weekday: 'short', timeZone: 'Africa/Tunis' });
const DAY = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', timeZone: 'Africa/Tunis' });

/** S40: the coach's home: the figures, what to do now, the week, the shared progress. */
@Component({
  selector: 'nr-pro-home',
  imports: [RouterLink, Icon],
  styleUrl: '../../../design/boards/S40-pro-home.css',
  template: `
    <main class="main">
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}@if (notCoach()) { <a class="c11s" routerLink="/devenir-coach"> Proposer ma candidature</a> }</div>
      } @else if (!home()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let h = home()!;
        <div class="ph">
          <div class="hd"><h1 class="d28">Bonjour {{ first(h.name) }}</h1>
            <p class="b13 c-sec">{{ summary(h) }}</p></div>
          <a class="btn btn-secondary" routerLink="/pro/agenda"><svg nrIcon="calendar"></svg>Mon agenda</a>
        </div>
        <div class="grid4">
          <div class="metric"><span class="c11 c-sec">Clients en cours</span><b class="d28">{{ h.stats.clients }}</b><span class="c11 c-sec">{{ plural(h.stats.allClients, 'client', 'clients') }} en tout</span></div>
          <div class="metric"><span class="c11 c-sec">Séances cette semaine</span><b class="d28">{{ h.stats.weekSessions }}</b><span class="c11 c-sec">{{ plural(h.stats.requests, 'demande', 'demandes') }} à confirmer</span></div>
          <div class="metric"><span class="c11 c-sec">Revenus nets ce mois</span><b class="d28">{{ dt(h.stats.monthNetMillimes) || '0 DT' }}</b><span class="c11 c-sec">Après {{ h.stats.commissionPercent }} % de commission</span></div>
          <div class="metric"><span class="c11 c-sec">Note moyenne</span><b class="d28">{{ rating(h.stats.rating) }}</b><span class="c11 c-sec">{{ plural(h.stats.reviews, 'avis', 'avis') }}</span></div>
        </div>
        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-todo">
              <h2 class="h16" id="h-todo">À faire maintenant</h2>
              @for (b of h.requests; track b.id) {
                <div class="td2 urg"><span class="i"><svg nrIcon="clock"></svg></span>
                  <span class="col" style="gap: 2px"><b class="t13">Confirmer la séance de {{ b.candidateName }}</b>
                    <span class="c11 c-sec">{{ title(b) }} · {{ dateTime(b.startsAt) }} · à confirmer avant le {{ dateTime(b.confirmBefore) }}</span></span>
                  <a class="btn btn-primary btn-sm" [routerLink]="['/pro/seances', b.id]">Répondre</a></div>
              }
              @for (b of h.toReport; track b.id) {
                <div class="td2"><span class="i"><svg nrIcon="file-text"></svg></span>
                  <span class="col" style="gap: 2px"><b class="t13">Écrire le compte rendu de {{ b.candidateName }}</b>
                    <span class="c11 c-sec">{{ title(b) }} · {{ dateTime(b.startsAt) }}</span></span>
                  <a class="btn btn-secondary btn-sm" [routerLink]="['/pro/seances', b.id]">Écrire</a></div>
              }
              @for (t of h.unread; track t.otherId) {
                <div class="td2"><span class="i"><svg nrIcon="message"></svg></span>
                  <span class="col" style="gap: 2px"><b class="t13">{{ plural(t.unread, 'message', 'messages') }} de {{ t.name }}</b>
                    <span class="c11 c-sec">{{ t.lastBody }} · {{ ago(t.lastAt) }}</span></span>
                  <a class="btn btn-secondary btn-sm" routerLink="/pro/messages" [queryParams]="{ client: t.otherId }">Lire</a></div>
              }
              @for (r of h.toReview; track r.bookingId) {
                <div class="td2"><span class="i"><svg nrIcon="star"></svg></span>
                  <span class="col" style="gap: 2px"><b class="t13">Répondre à l’avis de {{ r.author }}</b>
                    <span class="c11 c-sec">{{ r.stars }}/5 · {{ r.formatTitle }}</span></span>
                  <a class="btn btn-secondary btn-sm" routerLink="/pro/avis">Répondre</a></div>
              }
              @if (!h.requests.length && !h.toReport.length && !h.unread.length && !h.toReview.length) {
                <p class="b13 c-sec">Rien d’urgent. Vos nouvelles demandes s’afficheront ici.</p>
              }
            </section>
            <section class="card" aria-labelledby="h-week">
              <div class="card-h"><h2 class="h16" id="h-week">Cette semaine</h2><a class="t13" routerLink="/pro/agenda">Voir l’agenda</a></div>
              @for (b of h.week; track b.id) {
                <a class="ag" [class.req]="b.status === 'requested'" [routerLink]="['/pro/seances', b.id]">
                  <span class="d"><span>{{ weekday(b.startsAt) }}</span><b>{{ dayNum(b.startsAt) }}</b></span>
                  <span class="col" style="gap: 2px"><b class="t13">{{ time(b.startsAt) }} · {{ b.candidateName }}</b>
                    <span class="c11 c-sec">{{ title(b) }}@if (b.status === 'requested') { · à confirmer }@if (b.status === 'done') { · terminée }</span></span>
                </a>
              } @empty {
                <p class="b13 c-sec">Pas de séance cette semaine. <a routerLink="/pro/agenda">Ouvrez des créneaux</a> pour recevoir des demandes.</p>
              }
            </section>
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-shared">
              <h2 class="h16" id="h-shared">Progrès partagés</h2>
              @for (s of h.shared; track s.id) {
                <a class="tr2" style="text-decoration: none; color: inherit" [routerLink]="['/pro/clients', s.id]">
                  <b class="t13">{{ s.name }}</b><span class="t13">{{ s.score != null ? score(s.score) + ' / 5' : '—' }}</span>
                  <span class="mini" style="grid-column: 1 / -1"><span [style.width.%]="(s.score ?? 0) * 20"></span></span>
                  <span class="c11 c-sec" style="grid-column: 1 / -1">{{ plural(s.answers, 'réponse', 'réponses') }} avec avis</span>
                </a>
              } @empty {
                <p class="b13 c-sec">Aucun client ne partage encore ses progrès. Ils choisissent, coach par coach.</p>
              }
            </section>
            <div class="callout"><svg nrIcon="shield"></svg><span class="b12">Vous voyez les notes et les avis de l’IA, jamais les réponses écrites de vos clients.</span></div>
          </aside>
        </div>
      }
    </main>
  `,
})
export class ProHomePage {
  private readonly api = inject(Api);
  protected readonly home = signal<ProHome | null>(null);
  protected readonly error = signal('');
  protected readonly notCoach = signal(false);
  protected readonly title = bookingTitle;
  protected readonly dt = fmtDt;
  protected readonly rating = fmtRating;
  protected readonly dateTime = fmtDateTime;
  protected readonly time = fmtTime;
  protected readonly ago = ago;
  protected readonly plural = plural;
  protected readonly score = score;

  constructor() {
    this.api.get<ProHome>('/api/coach/pro/home').then((h) => this.home.set(h), (e) => {
      this.notCoach.set((e as ApiError).code === 'not_a_coach');
      this.error.set(messageOf(e));
    });
  }

  protected first(name: string): string {
    return name?.split(' ')[0] ?? '';
  }

  protected weekday(v: string): string {
    return WEEKDAY.format(new Date(v));
  }

  protected dayNum(v: string): string {
    return DAY.format(new Date(v));
  }

  protected summary(h: ProHome): string {
    const parts = [];
    if (h.stats.requests) parts.push(plural(h.stats.requests, 'demande à confirmer', 'demandes à confirmer'));
    parts.push(plural(h.stats.weekSessions, 'séance cette semaine', 'séances cette semaine'));
    if (h.status === 'suspended') return 'Votre profil est suspendu : il n’apparaît plus aux candidats.';
    return parts.join(' · ') + '.';
  }
}
