import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDateTime, fmtDay, initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Booking, BOOKING_STATUS, bookingTitle, EXERCISE_STATUS, ExerciseStatus, SharedProgress, Shares } from '../coaching/common';
import { CRITERIA, CRITERION_LABEL, KIND_LABEL, score } from '../practice/common';
import { CvPreview } from '../career/cv-sheet';
import { CvView } from '../career/model';
import { pageOf, Pager } from '../../core/pager';

interface ClientRow {
  id: string; name: string; done: number; booked: number; pending: boolean; nextAt: string | null; firstAt: string | null;
  lastFormat: string | null; shares: Shares; score: number | null;
}
interface ClientFile {
  id: string; name: string; bookings: Booking[]; shares: Shares; progress: SharedProgress | null; cv: CvView | null; offers: SharedOffer[] | null;
  exercises: { id: string; title: string; status: ExerciseStatus; sentAt: string | null; dueOn: string | null }[]; notes: string;
}

interface SharedOffer {
  id: string; title: string; company: string | null; city: string | null; stage: string; stageLabel: string;
  sentAt: string | null; nextLabel: string | null; nextAt: string | null; text: string | null;
}

/** S41: the coach's clients, with what each one shares. */
@Component({
  selector: 'nr-pro-clients',
  imports: [FormsModule, RouterLink, Icon, Pager],
  styleUrl: '../../../design/boards/S41-pro-clients.css',
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Clients</h1>
        <p class="b13 c-sec">Les candidats qui ont réservé avec vous. Chacun choisit ce qu’il partage.</p></div></div>
      <div class="fb">
        <span class="input" style="min-width: 240px"><svg nrIcon="search" class="ic-14"></svg><input type="search" aria-label="Chercher un client" placeholder="Chercher un client" [ngModel]="query()" (ngModelChange)="query.set($event)"></span>
        <div class="seg" role="group" aria-label="Filtrer">
          @for (f of filters; track f.id) {
            <button type="button" [class.is-active]="filter() === f.id" [attr.aria-pressed]="filter() === f.id" (click)="filter.set(f.id)">{{ f.label }}</button>
          }
        </div>
      </div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!clients()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!shown().length) {
        <div class="empty card"><b>Pas encore de client</b><span class="b13 c-sec">Vos clients s’affichent ici dès leur première réservation payée.</span></div>
      } @else {
        <div class="tbl-box">
          <table class="tbl">
            <thead><tr><th scope="col">Client</th><th scope="col">Séances</th><th scope="col">Prochaine séance</th><th scope="col">Progrès</th><th scope="col">Partage</th><th scope="col"><span class="sr-only">Fiche</span></th></tr></thead>
            <tbody>
              @for (c of pageOf(shown(), pgClients(), 20); track c.id) {
                <tr [class.req]="c.pending">
                  <td><div class="row" style="gap: 10px"><span class="av">{{ initials(c.name) }}</span>
                    <span class="col" style="gap: 0"><b class="t13">{{ c.name }}</b><span class="c11 c-sec">{{ c.lastFormat }}</span></span></div></td>
                  <td>{{ c.done }} faite{{ c.done > 1 ? 's' : '' }} sur {{ c.booked }}</td>
                  <td>@if (c.pending) { <span class="badge bd-w">Demande en attente</span> } @else { {{ c.nextAt ? dateTime(c.nextAt) : '—' }} }</td>
                  <td>@if (c.score != null) {
                      <span class="pg"><span class="t13">{{ score(c.score) }} / 5</span><span class="bar"><span [style.width.%]="c.score * 20"></span></span></span>
                    } @else { <span class="c11 c-sec">{{ c.shares.progress ? 'Pas encore d’avis' : 'Non partagé' }}</span> }</td>
                  <td><span class="sh" [class.on]="c.shares.progress" [class.off]="!c.shares.progress"><svg [nrIcon]="c.shares.progress ? 'check' : 'x'" class="ic-12"></svg>Progrès</span><br>
                    <span class="sh" [class.on]="c.shares.cv" [class.off]="!c.shares.cv"><svg [nrIcon]="c.shares.cv ? 'check' : 'x'" class="ic-12"></svg>CV</span></td>
                  <td><a class="btn btn-ghost btn-sm" [routerLink]="['/pro/clients', c.id]">Voir la fiche</a></td>
                </tr>
              }
            </tbody>
          </table>
              <nr-pager [total]="shown().length" [size]="20" [(page)]="pgClients" label="Pages des clients" />
        </div>
      }
    </main>
  `,
})
export class ProClientsPage {
  protected readonly pgClients = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);
  protected readonly clients = signal<ClientRow[] | null>(null);
  protected readonly error = signal('');
  protected readonly filter = signal<'all' | 'active' | 'sharing'>('all');
  protected readonly filters = [
    { id: 'all' as const, label: 'Tous' },
    { id: 'active' as const, label: 'En cours' },
    { id: 'sharing' as const, label: 'Partagent leurs progrès' },
  ];
  protected readonly initials = initials;
  protected readonly dateTime = fmtDateTime;
  protected readonly score = score;
  protected readonly query = signal('');

  protected readonly shown = computed(() => {
    const q = this.query().trim().toLowerCase();
    return (this.clients() ?? []).filter((c) =>
      (this.filter() !== 'active' || c.pending || c.nextAt) &&
      (this.filter() !== 'sharing' || c.shares.progress) &&
      (!q || c.name.toLowerCase().includes(q)));
  });

  constructor() {
    this.api.get<ClientRow[]>('/api/coach/pro/clients').then((c) => this.clients.set(c), (e) => this.error.set(messageOf(e)));
  }
}

/** S42: one client's file: what they share, their progress, the sessions, the exercises, the coach's notes. */
@Component({
  selector: 'nr-pro-client',
  imports: [FormsModule, RouterLink, Icon, CvPreview],
  styleUrl: '../../../design/boards/S42-pro-client.css',
  template: `
    <main class="main">
      <a class="tnote" routerLink="/pro/clients"><svg nrIcon="arrow-left" class="ic-14"></svg>Clients</a>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!file()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let f = file()!;
        <div class="ph">
          <div class="row" style="gap: 14px"><span class="av av-l">{{ initials(f.name) }}</span>
            <div class="hd"><h1 class="d28">{{ f.name }}</h1><p class="b13 c-sec">{{ plural(f.bookings.length, 'séance', 'séances') }} avec vous</p></div></div>
          <div class="row" style="gap: 8px">
            <a class="btn btn-secondary" routerLink="/pro/messages" [queryParams]="{ client: f.id }"><svg nrIcon="message"></svg>Écrire</a>
            <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="newExercise(f)"><svg nrIcon="sparkle"></svg>Demander un entraînement</button>
          </div>
        </div>
        <div class="cols">
          <div class="mc">
            @if (f.offers?.length) {
              <section class="card" aria-labelledby="h-offers">
                <h2 class="h16" id="h-offers">Offres visées</h2>
                <p class="c11 c-sec">Partagées par {{ first(f.name) }}, offre par offre. Ni ses notes, ni sa lettre.</p>
                @for (o of f.offers; track o.id) {
                  <details class="b13" style="border-top: 1px solid var(--border-subtle, #e2e8e3); padding-top: 10px">
                    <summary style="cursor: pointer"><b>{{ o.title }}</b>@if (o.company) { · {{ o.company }} }@if (o.city) { · {{ o.city }} }
                      <span class="badge bd-n" style="margin-inline-start: 6px">{{ o.stageLabel }}</span></summary>
                    <p class="c11 c-sec" style="margin: 8px 0 0">
                      @if (o.sentAt) { Envoyée le {{ day(o.sentAt) }}. }
                      @if (o.nextAt) { {{ o.nextLabel }} : {{ dateTime(o.nextAt) }}. }
                    </p>
                    @if (o.text) { <p class="b13" style="white-space: pre-line; margin: 8px 0 0">{{ o.text }}</p> }
                  </details>
                }
              </section>
            }
            @if (f.cv; as cv) {
              <section class="card" aria-labelledby="h-cv">
                <h2 class="h16" id="h-cv">Son CV</h2>
                <p class="c11 c-sec">Partagé par {{ first(f.name) }}, version {{ cv.version }}. Lecture seule.</p>
                <nr-cv-preview [tree]="cv.tree" lang="fr" />
              </section>
            }
            @if (f.progress; as p) {
              <section class="card" aria-labelledby="h-prog">
                <h2 class="h16" id="h-prog">Ses progrès à la Salle d’entraînement</h2>
                <div class="m4">
                  <div><b>{{ p.answers }}</b><span>Réponses avec avis</span></div>
                  @for (c of criteria; track c) { <div><b>{{ score(p.criteria[c]) }}</b><span>{{ criterionLabel[c] }} (sur 5)</span></div> }
                </div>
                @for (k of p.kinds; track k.kind) {
                  <div class="kr"><span class="b12">{{ kindLabel[k.kind] }}</span>
                    <span class="tr" [class.w]="(k.score ?? 0) < 3.5"><span [style.width.%]="(k.score ?? 0) * 20"></span></span>
                    <b class="b12">{{ score(k.score) }}</b></div>
                }
                @if (p.advice.length) {
                  <div class="col" style="gap: 6px"><b class="t13">Les conseils qui reviennent</b>
                    @for (a of p.advice.slice(0, 4); track $index) { <span class="li"><svg nrIcon="arrow-right"></svg>{{ a }}</span> }</div>
                }
                <p class="c11 c-sec">Les notes et les avis de l’IA. Jamais ses réponses.</p>
              </section>
            } @else {
              <div class="callout"><svg nrIcon="lock"></svg><span>{{ first(f.name) }} ne partage pas ses progrès avec vous. Vous pouvez le lui proposer par message.</span></div>
            }
            <section class="card" aria-labelledby="h-sess">
              <h2 class="h16" id="h-sess">Séances</h2>
              @for (b of f.bookings; track b.id) {
                <a class="ss" style="text-decoration: none; color: inherit" [routerLink]="['/pro/seances', b.id]">
                  <svg nrIcon="calendar" class="ic-14 c-sec"></svg>
                  <span class="col" style="gap: 0"><b class="t13">{{ title(b) }}</b><span class="c11 c-sec">{{ dateTime(b.startsAt) }}</span></span>
                  <span class="badge" [class]="status[b.status].badge">{{ status[b.status].label }}</span></a>
              }
            </section>
            <section class="card" aria-labelledby="h-ex">
              <h2 class="h16" id="h-ex">Exercices</h2>
              @for (e of f.exercises; track e.id) {
                <a class="ss" style="text-decoration: none; color: inherit" [routerLink]="['/pro/exercices', e.id]">
                  <svg nrIcon="book" class="ic-14 c-sec"></svg>
                  <span class="col" style="gap: 0"><b class="t13">{{ e.title }}</b><span class="c11 c-sec">@if (e.dueOn) { À faire avant le {{ day(e.dueOn) }} } @else { Sans date }</span></span>
                  <span class="badge" [class]="exerciseStatus[e.status].badge">{{ exerciseStatus[e.status].label }}</span></a>
              } @empty { <p class="b13 c-sec">Pas encore d’exercice. Préparez-en un avec l’IA : « Demander un entraînement ».</p> }
            </section>
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-share">
              <h2 class="h16" id="h-share">Ce que {{ first(f.name) }} partage</h2>
              <span class="shr"><svg [nrIcon]="f.shares.progress ? 'check' : 'x'" [class]="f.shares.progress ? 'ok' : 'nok'"></svg>Ses progrès</span>
              <span class="shr"><svg [nrIcon]="f.shares.cv ? 'check' : 'x'" [class]="f.shares.cv ? 'ok' : 'nok'"></svg>Son CV</span>
              <span class="shr"><svg [nrIcon]="f.shares.offerIds.length ? 'check' : 'x'" [class]="f.shares.offerIds.length ? 'ok' : 'nok'"></svg>{{ f.shares.offerIds.length ? plural(f.shares.offerIds.length, 'offre visée', 'offres visées') : 'Aucune offre' }}</span>
              <p class="c11 c-sec">Le partage peut s’arrêter à tout moment, depuis son espace.</p>
            </section>
            <form class="card" aria-labelledby="h-notes" (ngSubmit)="saveNotes(f)">
              <h2 class="h16" id="h-notes">Vos notes</h2>
              <span class="input area"><textarea name="notes" maxlength="4000" style="min-height: 140px" [(ngModel)]="notes" aria-label="Vos notes"
                placeholder="Ce que vous voulez retenir sur ce client."></textarea></span>
              <div class="row between"><span class="c11 c-sec"><svg nrIcon="lock" class="ic-12"></svg> Personne d’autre ne les voit</span>
                <button class="btn btn-secondary btn-sm" type="submit" [disabled]="busy()">Enregistrer</button></div>
            </form>
          </aside>
        </div>
      }
    </main>
  `,
})
export class ProClientPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;

  protected readonly file = signal<ClientFile | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly criteria = CRITERIA;
  protected readonly criterionLabel = CRITERION_LABEL;
  protected readonly kindLabel = KIND_LABEL;
  protected readonly status = BOOKING_STATUS;
  protected readonly exerciseStatus = EXERCISE_STATUS;
  protected readonly title = bookingTitle;
  protected readonly initials = initials;
  protected readonly plural = plural;
  protected readonly score = score;
  protected readonly day = fmtDay;
  protected readonly dateTime = fmtDateTime;
  protected notes = '';

  constructor() {
    this.api.get<ClientFile>(`/api/coach/pro/clients/${this.id}`).then((f) => {
      this.file.set(f);
      this.notes = f.notes ?? '';
    }, (e) => this.error.set((e as ApiError).status === 404 ? 'Ce client n’existe pas.' : messageOf(e)));
  }

  protected first(name: string): string {
    return name?.split(' ')[0] ?? '';
  }

  protected async saveNotes(f: ClientFile): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.put(`/api/coach/pro/clients/${f.id}/notes`, { body: this.notes });
      this.toast.ok('Notes enregistrées.');
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async newExercise(f: ClientFile): Promise<void> {
    this.busy.set(true);
    try {
      const e = await this.api.post<{ id: string }>('/api/coach/pro/exercises', { candidateId: f.id, title: `Entraînement pour ${this.first(f.name)}` });
      await this.router.navigate(['/pro/exercices', e.id]);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
