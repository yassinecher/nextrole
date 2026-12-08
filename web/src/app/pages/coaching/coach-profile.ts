import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDay, fmtDt, fmtRating, initials, stars } from '../../core/format';
import { Icon } from '../../core/icons';
import { Booking, CoachProfile, EXPERIENCE_LABEL, formatFacts, FormatView, LANGUAGE_LABEL, SPECIALTY_LABEL } from './common';
import { SlotPicker } from './slot-picker';

/** S48: a coach's public profile, the programmes, the reviews and the booking panel. The coach sees the same page as a preview. */
@Component({
  selector: 'nr-coach-profile',
  imports: [FormsModule, RouterLink, Icon, SlotPicker],
  styleUrl: '../../../design/boards/S48-coach-profile.css',
  template: `
    <main class="main">
      @if (preview) {
        <a class="tnote" routerLink="/pro/profil"><svg nrIcon="arrow-left" class="ic-14"></svg>Mon profil public</a>
      } @else {
        <a class="tnote" routerLink="/app/coachs"><svg nrIcon="arrow-left" class="ic-14"></svg>Tous les coachs</a>
      }
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!coach()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let c = coach()!;
        @if (preview) {
          <div class="callout"><svg nrIcon="eye"></svg><span>{{ c.status === 'approved' ? 'Aperçu : voici votre page, comme un candidat la voit.' : 'Aperçu : les candidats ne voient pas encore cette page.' }}</span></div>
        }
        <div class="cols">
          <div class="mc">
            <section class="card" aria-label="Le coach">
              <div class="row" style="gap: 16px; align-items: flex-start">
                <span class="av av-l">{{ initials(c.name) }}</span>
                <div class="col" style="gap: 4px; flex: 1; min-width: 0">
                  <h1 class="d28">{{ c.name }}</h1>
                  <span class="b13 c-sec">{{ c.headline || c.job }}@if (c.city) { · {{ c.city }} }</span>
                  <div class="row wrap" style="gap: 10px">
                    @if (c.reviewCount) { <span class="b13"><span class="stars" aria-hidden="true">{{ stars(c.rating) }}</span> {{ rating(c.rating) }} · {{ c.reviewCount }} avis</span> }
                    @else { <span class="badge bd-a">Nouveau</span> }
                    <span class="badge bd-n"><svg nrIcon="clock" class="ic-12"></svg>Confirme sous 24 h</span>
                  </div>
                </div>
                @if (!preview) { <a class="btn btn-secondary btn-sm" routerLink="/app/messages" [queryParams]="{ coach: c.id }"><svg nrIcon="message"></svg>Écrire</a> }
              </div>
              @if (c.bio) { <p class="b13" style="white-space: pre-line">{{ c.bio }}</p> }
              <div class="grid3">
                <div class="stat"><span>Métier</span><b>{{ c.job }}</b></div>
                <div class="stat"><span>Expérience</span><b>{{ experience[c.experience] }}</b></div>
                <div class="stat"><span>Langues</span><b>{{ langs() }}</b></div>
              </div>
              @if (c.specialties.length) {
                <div class="row wrap" style="gap: 6px">@for (s of c.specialties; track s) { <span class="chip static">{{ specialtyLabel[s] }}</span> }</div>
              }
            </section>
            <section class="card" aria-labelledby="h-formats">
              <h2 class="h16" id="h-formats">Séances et programmes</h2>
              @for (f of c.formats; track f.id) {
                <div class="of">
                  <b class="t13">{{ f.title }}</b><span class="p">{{ dt(f.priceMillimes) }}</span>
                  <span class="b12 c-sec">{{ facts(f) }}@if (f.reviews) { · <span class="stars" aria-hidden="true">★</span> {{ rating(f.rating) }} ({{ f.reviews }}) }</span>
                  @if (!preview) { <button class="btn btn-ghost btn-sm" type="button" (click)="pick(f)">Choisir</button> }
                  @if (f.description) { <span class="b12 c-sec" style="grid-column: 1 / -1">{{ f.description }}</span> }
                </div>
              }
            </section>
            <section class="card" aria-labelledby="h-reviews">
              <h2 class="h16" id="h-reviews">Avis @if (c.reviewCount) { <span class="c-sec">({{ c.reviewCount }})</span> }</h2>
              @for (r of c.reviews; track r.bookingId) {
                <div class="rv">
                  <div class="row between wrap"><span class="b13"><span class="stars" aria-label="{{ r.stars }} sur 5">{{ stars(r.stars) }}</span>&ngsp;<b>{{ r.author }}</b> · {{ r.formatTitle }}</span>
                    <span class="c11 c-sec">{{ day(r.createdAt) }}</span></div>
                  @if (r.text) { <p class="b13">{{ r.text }}</p> }
                  @if (r.reply) { <p class="b12 c-sec" style="padding-inline-start: 12px; border-inline-start: 3px solid #a9cdb7"><b>Réponse du coach :</b> {{ r.reply }}</p> }
                </div>
              } @empty {
                <p class="b13 c-sec">Pas encore d’avis. Les avis viennent des clients, après une séance terminée.</p>
              }
            </section>
          </div>
          <aside class="sc">
            @if (preview) {
              <section class="card" aria-labelledby="h-book">
                <h2 class="h16" id="h-book">Réserver</h2>
                <p class="b13 c-sec">Ici, le candidat choisit une séance et un créneau libre, puis paie.</p>
                <a class="btn btn-secondary btn-sm" style="align-self: flex-start" routerLink="/pro/agenda"><svg nrIcon="calendar"></svg>Voir mes créneaux</a>
              </section>
            } @else if (c.status !== 'approved') {
              <section class="card"><p class="b13 c-sec">{{ firstName() }} ne prend pas de réservation pour le moment.</p>
                <a class="btn btn-secondary btn-sm" style="align-self: flex-start" routerLink="/app/coachs">Voir les autres coachs</a></section>
            } @else {
            <form class="card" aria-labelledby="h-book" (ngSubmit)="book()">
              <h2 class="h16" id="h-book">Réserver</h2>
              <div class="pick" role="radiogroup" aria-label="Séance ou programme">
                @for (f of activeFormats(); track f.id) {
                  <label class="pk" [class.on]="format()?.id === f.id">
                    <input type="radio" name="format" [checked]="format()?.id === f.id" (change)="pick(f)">
                    <span class="col" style="gap: 2px"><b class="t13">{{ f.title }}</b><span class="c11 c-sec">{{ facts(f) }}</span></span>
                    <b class="t13">{{ dt(f.priceMillimes) }}</b>
                  </label>
                }
              </div>
              @if (format()) {
                <nr-slot-picker [coachId]="c.id" [formatId]="format()!.id" [reload]="reload()" [(slot)]="slot" />
              }
              <label class="field"><span class="lbl">Pour quel entretien ?</span>
                <span class="input"><input name="interview" maxlength="150" [(ngModel)]="interview" placeholder="Le poste, l’entreprise, la date"></span></label>
              <label class="field"><span class="lbl">Ce que vous voulez travailler</span>
                <span class="input area"><textarea name="work" maxlength="440" style="min-height: 72px" [(ngModel)]="work" placeholder="Par exemple : la question sur le salaire."></textarea></span></label>
              <fieldset class="field"><legend class="lbl" style="margin-bottom: 6px">Partager avec {{ firstName() }}</legend>
                <label class="check"><input type="checkbox" name="progress" [(ngModel)]="shareProgress">Mes progrès de la Salle d’entraînement</label>
                <label class="check"><input type="checkbox" name="cv" [(ngModel)]="shareCv">Mon CV</label>
                <span class="hint">Rien n’est partagé par défaut. Vous pourrez arrêter à tout moment.</span>
              </fieldset>
              @if (bookError()) { <p class="callout danger" role="alert">{{ bookError() }}</p> }
              <div class="tot"><span class="b13 c-sec">Total</span><b class="h18">{{ format() ? dt(format()!.priceMillimes) : '—' }}</b></div>
              <button class="btn btn-primary btn-lg" type="submit" [disabled]="busy() || !slot()">{{ busy() ? 'Réservation…' : 'Réserver et payer' }}</button>
              <p class="c11 c-sec">{{ firstName() }} confirme sous 24 h, sinon votre paiement est remboursé. Annulation gratuite jusqu’à 24 h avant.</p>
            </form>
            }
          </aside>
        </div>
      }
    </main>
  `,
})
export class CoachProfilePage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute).snapshot;
  /** The coach's own page, seen as a candidate sees it: nothing to book, nobody to write to. */
  protected readonly preview = !!this.route.data['preview'];
  private readonly id = this.preview ? inject(Auth).user()!.id : this.route.paramMap.get('id')!;

  protected readonly coach = signal<CoachProfile | null>(null);
  protected readonly format = signal<FormatView | null>(null);
  protected readonly slot = signal<string | null>(null);
  protected readonly reload = signal(0);
  protected readonly error = signal('');
  protected readonly bookError = signal('');
  protected readonly busy = signal(false);
  protected readonly experience = EXPERIENCE_LABEL;
  protected readonly specialtyLabel = SPECIALTY_LABEL;
  protected readonly initials = initials;
  protected readonly stars = stars;
  protected readonly rating = fmtRating;
  protected readonly dt = fmtDt;
  protected readonly day = fmtDay;
  protected interview = '';
  protected work = '';
  protected shareProgress = false;
  protected shareCv = false;

  protected readonly activeFormats = computed(() => this.coach()?.formats.filter((f) => f.active) ?? []);
  protected readonly firstName = computed(() => this.coach()?.name.split(' ')[0] ?? 'Le coach');
  protected readonly langs = computed(() => (this.coach()?.languages ?? []).map((l) => LANGUAGE_LABEL[l]).join(', '));

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const c = await this.api.get<CoachProfile>(`/api/coach/coaches/${this.id}`);
      this.coach.set(c);
      const first = c.formats.find((f) => f.active);
      if (first) this.pick(first);
    } catch (e) {
      this.error.set((e as ApiError).status === 404 ? 'Ce coach n’est pas disponible.' : messageOf(e));
    }
  }

  protected facts(f: FormatView): string {
    return formatFacts(f);
  }

  protected pick(f: FormatView): void {
    if (this.format()?.id === f.id) return;
    this.slot.set(null);
    this.format.set(f);
  }

  protected async book(): Promise<void> {
    const f = this.format();
    const startsAt = this.slot();
    if (!f || !startsAt) return;
    this.busy.set(true);
    this.bookError.set('');
    const goal = [this.interview.trim() && `Entretien : ${this.interview.trim()}`, this.work.trim()].filter(Boolean).join('\n');
    try {
      const b = await this.api.post<Booking>('/api/coach/bookings', {
        coachId: this.id, formatId: f.id, startsAt, goal: goal || null,
        shareProgress: this.shareProgress, shareCv: this.shareCv, offerIds: [],
      });
      await this.router.navigate(['/app/reservations', b.id]);
    } catch (e) {
      this.bookError.set(messageOf(e));
      if ((e as ApiError).code === 'slot_taken') this.reload.update((n) => n + 1);
    } finally {
      this.busy.set(false);
    }
  }
}
