import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDateTime, fmtDt, fmtRating, initials, stars } from '../../core/format';
import { Icon } from '../../core/icons';
import { PracticeTabs } from '../practice/common';
import { Booking, BOOKING_STATUS, CoachCard, LANGUAGE_LABEL, LANGUAGES, SPECIALTIES, SPECIALTY_LABEL } from './common';
import { pageOf, Pager } from '../../core/pager';

/** S47 Trouver un coach: the directory, the filters, and the candidate's bookings. */
@Component({
  selector: 'nr-find-coach',
  imports: [FormsModule, RouterLink, Icon, PracticeTabs, Pager],
  styleUrl: '../../../design/boards/S47-find-coach.css',
  template: `
    <main class="main">
      <nr-practice-tabs />
      <div class="ph">
        <div class="hd"><h1 class="d28">Trouver un coach</h1>
          <p class="b13 c-sec">De vrais recruteurs, en séance individuelle, pour préparer votre prochain entretien.</p></div>
      </div>
      <div class="cols">
        <div class="mc">
          <div class="fb" role="search" aria-label="Filtrer les coachs">
            <span class="sel"><select aria-label="Spécialité" [(ngModel)]="specialty" (ngModelChange)="load()">
              <option value="">Toutes les spécialités</option>
              @for (s of specialties; track s) { <option [value]="s">{{ specialtyLabel[s] }}</option> }
            </select><svg nrIcon="chevron-down"></svg></span>
            <span class="sel"><select aria-label="Langue" [(ngModel)]="language" (ngModelChange)="load()">
              <option value="">Toutes les langues</option>
              @for (l of languages; track l) { <option [value]="l">{{ languageLabel[l] }}</option> }
            </select><svg nrIcon="chevron-down"></svg></span>
            <span class="sel"><select aria-label="Prix" [(ngModel)]="maxPrice" (ngModelChange)="load()">
              <option [ngValue]="null">Tous les prix</option>
              @for (p of prices; track p) { <option [ngValue]="p * 1000">Jusqu’à {{ p }} DT</option> }
            </select><svg nrIcon="chevron-down"></svg></span>
            <div class="seg" role="group" aria-label="Trier">
              @for (s of sorts; track s.id) {
                <button type="button" [class.is-active]="sort === s.id" [attr.aria-pressed]="sort === s.id" (click)="sort = s.id; load()">{{ s.label }}</button>
              }
            </div>
          </div>
          @if (error()) {
            <div class="callout danger" role="alert">{{ error() }}</div>
          } @else if (!coaches()) {
            <div class="loading"><span class="spin"></span>Chargement…</div>
          } @else if (!coaches()!.length) {
            <div class="empty card"><b>Aucun coach pour ces filtres</b><span class="b13 c-sec">Essayez une autre spécialité, ou tous les prix.</span></div>
          } @else {
            <div class="cg">
              @for (c of pageOf(coaches() ?? [], pgCoaches(), 20); track c.id) {
                <article class="card cc" [attr.aria-label]="c.name">
                  <div class="hd2">
                    <span class="av av-l">{{ initials(c.name) }}</span>
                    <div class="col" style="gap: 2px; min-width: 0">
                      <b class="h16">{{ c.name }}</b>
                      <span class="b12 c-sec">{{ c.headline || c.job }}@if (c.city) { · {{ c.city }} }</span>
                      @if (c.reviews) {
                        <span class="b12"><span class="stars" aria-hidden="true">{{ stars(c.rating) }}</span> {{ rating(c.rating) }} · {{ c.reviews }} avis</span>
                      } @else { <span class="badge bd-a" style="align-self: flex-start">Nouveau</span> }
                    </div>
                  </div>
                  <div class="row wrap" style="gap: 6px">
                    @for (s of c.specialties.slice(0, 3); track s) { <span class="chip static">{{ specialtyLabel[s] }}</span> }
                    <span class="c11 c-sec">{{ langs(c) }}</span>
                  </div>
                  @if (c.nextSlot) { <span class="slot"><svg nrIcon="calendar" class="ic-14"></svg>Prochain créneau : {{ dateTime(c.nextSlot) }}</span> }
                  @else { <span class="slot late"><svg nrIcon="calendar" class="ic-14"></svg>Pas de créneau libre ces 14 jours</span> }
                  <div class="ft">
                    <span class="b13">@if (c.fromMillimes) { dès <b>{{ dt(c.fromMillimes) }}</b> }</span>
                    <a class="btn btn-primary btn-sm" [routerLink]="['/app/coachs', c.id]">Voir et réserver</a>
                  </div>
                </article>
              }
              <nr-pager [total]="coaches()?.length ?? 0" [size]="20" [(page)]="pgCoaches" label="Pages des coachs" />
            </div>
          }
        </div>
        <aside class="sc">
          <section class="card" aria-labelledby="h-mine">
            <div class="card-h"><h2 class="h16" id="h-mine">Mes réservations</h2></div>
            @if (bookings()?.length) {
              @for (b of bookings()!.slice(0, 6); track b.id) {
                <a class="lrow tight" [routerLink]="['/app/reservations', b.id]">
                  <div class="col" style="gap: 2px; flex: 1; min-width: 0">
                    <b class="t13">{{ b.formatTitle }}@if (b.sessions > 1) { · séance {{ b.sessionNumber }}/{{ b.sessions }} }</b>
                    <span class="c11 c-sec">{{ b.coachName }} · {{ dateTime(b.startsAt) }}</span>
                  </div>
                  <span class="badge" [class]="status[b.status].badge">{{ status[b.status].label }}</span>
                </a>
              }
            } @else if (bookings()) {
              <p class="b13 c-sec">Pas encore de réservation.</p>
            }
          </section>
          <section class="card" aria-labelledby="h-how">
            <h2 class="h16" id="h-how">Comment ça marche</h2>
            <div class="how"><span class="n">1</span><span class="b13">Choisissez un coach et un format : une simulation, un bilan, un programme.</span></div>
            <div class="how"><span class="n">2</span><span class="b13">Réservez un créneau et payez dans l’app.</span></div>
            <div class="how"><span class="n">3</span><span class="b13">Le coach confirme sous 24 h, sinon vous êtes remboursé.</span></div>
            <div class="how"><span class="n">4</span><span class="b13">La séance a lieu en visio. Vous recevez ensuite son compte rendu.</span></div>
          </section>
          <div class="callout"><svg nrIcon="shield"></svg><span class="b12">Les avis sont vérifiés : seuls les clients d’une séance terminée peuvent en laisser un.</span></div>
        </aside>
      </div>
    </main>
  `,
})
export class FindCoach {
  protected readonly pgCoaches = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);

  protected readonly coaches = signal<CoachCard[] | null>(null);
  protected readonly bookings = signal<Booking[] | null>(null);
  protected readonly error = signal('');
  protected readonly specialties = SPECIALTIES;
  protected readonly specialtyLabel = SPECIALTY_LABEL;
  protected readonly languages = LANGUAGES;
  protected readonly languageLabel = LANGUAGE_LABEL;
  protected readonly status = BOOKING_STATUS;
  protected readonly prices = [50, 80, 120, 200];
  protected readonly sorts = [
    { id: 'rating', label: 'Les mieux notés' },
    { id: 'soonest', label: 'Le plus tôt' },
    { id: 'price', label: 'Prix' },
  ];
  protected readonly initials = initials;
  protected readonly stars = stars;
  protected readonly rating = fmtRating;
  protected readonly dt = fmtDt;
  protected readonly dateTime = fmtDateTime;
  protected specialty = '';
  protected language = '';
  protected maxPrice: number | null = null;
  protected sort = 'rating';

  constructor() {
    void this.load();
    this.api.get<Booking[]>('/api/coach/bookings').then((b) => this.bookings.set(b), () => this.bookings.set([]));
  }

  protected async load(): Promise<void> {
    this.error.set('');
    try {
      this.coaches.set(await this.api.get<CoachCard[]>('/api/coach/coaches',
        { specialty: this.specialty, language: this.language, maxPrice: this.maxPrice, sort: this.sort }));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected langs(c: CoachCard): string {
    return c.languages.map((l) => LANGUAGE_LABEL[l]).join(', ');
  }
}
