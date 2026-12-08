import { Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { ago, fmtDateTime, fmtDayShort, plural } from '../../core/format';
import { Icon, IconName } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Card, Detail, ListView, NEXT_LABEL, Ranked, STAGE_LABEL, Stage, scored } from '../apply/model';
import { Booking, bookingTitle } from '../coaching/common';
import { offerDate } from '../apply/dates';
import { score } from '../practice/common';
import { AiUsage } from './ai-usage';
import { MyStatsCard } from './my-stats';

/** GET /api/career/home: the offers since the last visit, the best for the CV, the last things done. */
interface HomeView {
  total: number; fresh: number; newest: Ranked[]; best: Ranked[]; keywords: string[]; lastRun: string | null;
  activity: { applicationId: string; title: string; company: string; kind: string; text: string; at: string }[];
}

/** One line of « À venir »: an interview, a follow-up or a coach session. */
interface Upcoming { at: string; title: string; sub: string; link: string[]; icon: IconName; late: boolean }

/** GET /api/coach/practice: the training room's allowance and sessions. */
interface PracticeHome { freePerWeek: number; freeLeft: number | null; period?: 'month' | 'week'; sessions: { id: string; status: string; createdAt: string; score: number | null }[] }

/** One step of « Mon parcours », done or not, from what the candidate really did. */
interface JourneyStep { label: string; done: boolean; link: string[]; hint: string }

/** The one thing to do now. */
interface NextStep { title: string; text: string; label: string; link?: string[]; offer?: Ranked; figure: string; figureText: string }

const ACTIVE: Stage[] = ['to_send', 'sent', 'interview', 'offer'];
const UPCOMING_BOOKING = ['awaiting_payment', 'requested', 'confirmed'];
const DAY = 86_400_000;
/** A new visit starts after 30 min away: until then, the same « since » (a reload does not empty the new offers). */
const VISIT_GAP = 30 * 60_000;

/** S01: the candidate's home after login: the offers first, then the applications and what comes next. */
@Component({
  selector: 'nr-candidate-home',
  imports: [RouterLink, Icon, AiUsage, MyStatsCard],
  styles: `
    .nx-step { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 20px; align-items: center }
    .nx-step h2 { margin: 0; font: 600 20px/28px var(--font); color: #fff }
    .nx-step p { margin: 4px 0 0; color: #dce9e2; font: 400 13px/19px var(--font) }
    .nx-fig { display: flex; flex-direction: column; align-items: flex-end; gap: 2px; text-align: end }
    .nx-fig b { font: 600 26px/30px var(--font); color: #d7f968 }
    .nx-fig span { font: 400 12px/16px var(--font); color: #dce9e2 }
    .stages { display: flex; flex-direction: column }
    .stages a { display: flex; flex-direction: row-reverse; align-items: center; justify-content: space-between; padding: 9px 8px; border-radius: 8px;
      color: var(--text-primary); text-decoration: none }
    .stages a:hover { background: var(--bg-brand-soft) }
    .stages a + a { border-top: 1px solid var(--border-default) }
    .stages b { font: 600 14px/20px var(--font) }
    .stages span { font: 400 13px/20px var(--font) }
    .ln { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 4px 12px; align-items: center; padding: 12px 0; border-top: 1px solid var(--border-default) }
    .ln:first-of-type { border-top: 0; padding-top: 4px }
    .ln .t { min-width: 0; display: flex; flex-direction: column; gap: 2px }
    .ln .t b { overflow-wrap: anywhere }
    .ln .acts { grid-column: 1 / -1; display: flex; flex-wrap: wrap; gap: 8px }
    .up { display: grid; grid-template-columns: 52px minmax(0, 1fr); gap: 12px; align-items: center; padding: 10px 0; border-top: 1px solid var(--border-default); color: var(--text-primary); text-decoration: none }
    .up:first-of-type { border-top: 0 }
    .up .d { display: flex; flex-direction: column; align-items: center; padding: 6px 0; border-radius: 8px; background: var(--bg-brand-soft); color: var(--text-brand) }
    .up .d b { font: 600 15px/18px var(--font) }
    .up .d span { font: 500 10px/13px var(--font); text-transform: uppercase }
    .up.late .d { background: var(--bg-warning); color: var(--text-warning) }
    .card-h { display: flex; justify-content: space-between; align-items: baseline; gap: 12px; flex-wrap: wrap }
    .jr { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8px; list-style: none; margin: 0; padding: 0; counter-reset: jr }
    .jr a { display: flex; flex-direction: column; gap: 6px; height: 100%; padding: 12px; border-radius: 12px; border: 1px solid var(--border-default);
      color: var(--text-primary); text-decoration: none; transition: border-color .18s ease, background-color .18s ease }
    .jr a:hover { border-color: var(--border-brand); background: var(--bg-brand-soft) }
    .jr .n { display: grid; place-items: center; width: 26px; height: 26px; border-radius: 50%; background: var(--bg-muted); font: 600 12px/1 var(--font) }
    .jr .done .n { background: var(--bg-accent); color: var(--text-primary) }
    .jr b { font: 600 13px/18px var(--font) }
    .jr span.h { font: 400 11px/15px var(--font); color: var(--text-secondary) }
    .pr { display: flex; align-items: center; gap: 12px }
    .pr .prog { flex: 1 }
    @media (max-width: 900px) { .jr { grid-template-columns: repeat(2, minmax(0, 1fr)) } }
    @media (max-width: 700px) {
      .nx-step { grid-template-columns: 1fr }
      .nx-fig { align-items: flex-start; text-align: start }
    }
  `,
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Bonjour {{ firstName() }}</h1>
          <p class="b13 c-sec">{{ summary() }}</p>
        </div>
        <a class="btn btn-secondary" routerLink="/app/offres"><svg nrIcon="search"></svg>Toutes les offres</a>
      </div>

      @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      @if (loading()) {
        <div class="col" style="gap: 16px" aria-busy="true" aria-label="Chargement">
          <span class="skel" style="height: 150px; border-radius: 16px"></span>
          <div class="grid4">@for (i of [1, 2, 3, 4]; track i) { <span class="skel" style="height: 104px"></span> }</div>
          <span class="skel" style="height: 260px"></span>
        </div>
      } @else {
        @if (next(); as n) {
          <section class="hero nx-step" aria-labelledby="h-next">
            <div>
              <span class="ov" style="color: #d7f968">Prochaine action</span>
              <h2 id="h-next">{{ n.title }}</h2>
              <p>{{ n.text }}</p>
              <div class="row wrap" style="gap: 8px; margin-top: 14px">
                @if (n.offer) {
                  <button class="btn btn-accent" type="button" [disabled]="adding() === n.offer.id" (click)="prepare(n.offer)">
                    @if (adding() === n.offer.id) { <span class="spin"></span> } {{ n.label }}</button>
                  <a class="btn btn-ghost" style="color: #fff" [href]="n.offer.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a>
                } @else {
                  <a class="btn btn-accent" [routerLink]="n.link">{{ n.label }}<svg nrIcon="arrow-right"></svg></a>
                }
              </div>
            </div>
            <div class="nx-fig"><b>{{ n.figure }}</b><span>{{ n.figureText }}</span></div>
          </section>
        }

        <section class="card" aria-labelledby="h-jr">
          <div class="card-h"><h2 class="h16" id="h-jr">Mon parcours</h2>
            <span class="pr c11 c-sec" style="min-width: 180px"><span class="prog" role="progressbar" [attr.aria-valuenow]="journeyPct()" aria-valuemin="0" aria-valuemax="100"><span [style.width.%]="journeyPct()"></span></span>{{ journeyDone() }}/5</span></div>
          <ol class="jr">
            @for (st of journey(); track st.label; let i = $index) {
              <li [class.done]="st.done"><a [routerLink]="st.link">
                <span class="n">@if (st.done) { <svg nrIcon="check" class="ic-14"></svg> } @else { {{ i + 1 }} }</span>
                <b>{{ st.label }}</b><span class="h">{{ st.hint }}</span></a></li>
            }
          </ol>
        </section>

        <div class="grid4">
          <a class="metric" routerLink="/app/offres" style="text-decoration: none; color: inherit">
            <span class="c11 c-sec">Nouvelles offres</span><b class="d28">{{ home()?.fresh ?? 0 }}</b>
            <span class="c11 c-sec">{{ sinceLabel() }}</span></a>
          <a class="metric" routerLink="/app/candidatures" style="text-decoration: none; color: inherit">
            <span class="c11 c-sec">Candidatures en cours</span><b class="d28">{{ stats()?.active ?? 0 }}</b>
            <span class="c11 c-sec">{{ stats()?.toSend ?? 0 }} à envoyer</span></a>
          <div class="metric"><span class="c11 c-sec">Entretiens</span><b class="d28">{{ stats()?.interviews ?? 0 }}</b>
            <span class="c11 c-sec">{{ plural(stats()?.offers ?? 0, 'proposition reçue', 'propositions reçues') }}</span></div>
          <div class="metric"><span class="c11 c-sec">Réponses reçues</span><b class="d28">{{ answerRate() }}</b>
            <span class="c11 c-sec">{{ plural(stats()?.answers ?? 0, 'réponse', 'réponses') }} sur {{ plural(stats()?.sentTotal ?? 0, 'envoi', 'envois') }}</span></div>
        </div>

        <nr-my-stats [scores]="practiceScores()" />

        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-best">
              <div class="card-h"><h2 class="h16" id="h-best">Les meilleures offres pour votre CV</h2>
                <a class="t13" routerLink="/app/offres">Voir les {{ home()?.total ?? 0 }} offres</a></div>
              @if (!home()?.keywords?.length) {
                <p class="callout">Dites-nous le poste que vous visez dans <a routerLink="/app/profil">votre profil</a> : les offres seront classées pour vous.</p>
              }
              @for (j of home()?.best ?? []; track j.id) {
                <div class="ln">
                  <span class="t"><b class="t13">{{ j.title }}</b>
                    <span class="c11 c-sec">{{ where(j) }} · {{ j.source }} · <time [attr.datetime]="offerDate(j).iso" [attr.title]="offerDate(j).title">{{ offerDate(j).label }}</time></span>
                    @if (j.missing.length) { <span class="c11 c-sec">Manque dans votre CV : {{ j.missing.join(', ') }}</span> }</span>
                  @if (scored(j)) { <span class="badge" [class.bd-s]="j.score >= 70" [class.bd-n]="j.score < 70" [attr.aria-label]="j.score + ' % de correspondance'">{{ j.score }}&nbsp;%</span> }
                  <span class="acts">
                    <button class="btn btn-primary btn-sm" type="button" [disabled]="adding() === j.id" (click)="prepare(j)">
                      @if (adding() === j.id) { <span class="spin"></span> } Préparer ma candidature</button>
                    <a class="btn btn-ghost btn-sm" [href]="j.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a>
                  </span>
                </div>
              } @empty {
                @if (home()?.keywords?.length) { <p class="b13 c-sec">Aucune offre proche de votre métier pour l’instant. La recherche passe régulièrement.</p> }
              }
            </section>

            <section class="card" aria-labelledby="h-new">
              <div class="card-h"><h2 class="h16" id="h-new">Nouvelles offres, {{ sinceLabel() }}</h2>
                @if ((home()?.fresh ?? 0) > (home()?.newest?.length ?? 0)) { <a class="t13" routerLink="/app/offres">+ {{ home()!.fresh - home()!.newest.length }} autres</a> }</div>
              @for (j of home()?.newest ?? []; track j.id) {
                <div class="ln">
                  <span class="t"><b class="t13">{{ j.title }}</b>
                    <span class="c11 c-sec">{{ where(j) }} · {{ j.source }} · <time [attr.datetime]="offerDate(j).iso" [attr.title]="offerDate(j).title">{{ offerDate(j).label }}</time></span></span>
                  @if (scored(j)) { <span class="badge" [class.bd-s]="j.score >= 70" [class.bd-n]="j.score < 70" [attr.aria-label]="j.score + ' % de correspondance'">{{ j.score }}&nbsp;%</span> }
                  <span class="acts">
                    @if (j.applicationId) {
                      <a class="btn btn-secondary btn-sm" [routerLink]="['/app/candidatures', j.applicationId]">Ouvrir ma candidature</a>
                    } @else {
                      <button class="btn btn-secondary btn-sm" type="button" [disabled]="adding() === j.id" (click)="prepare(j)">
                        @if (adding() === j.id) { <span class="spin"></span> } Préparer ma candidature</button>
                    }
                    <a class="btn btn-ghost btn-sm" [href]="j.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a>
                  </span>
                </div>
              } @empty {
                <p class="b13 c-sec">Pas de nouvelle offre depuis votre dernière visite.</p>
              }
            </section>
          </div>

          <aside class="sc">
            <section class="card" aria-labelledby="h-stages">
              <div class="card-h"><h2 class="h16" id="h-stages">Mes candidatures</h2><a class="t13" routerLink="/app/candidatures">Tout voir</a></div>
              <div class="stages">
                @for (s of stageCounts(); track s.label) {
                  <a routerLink="/app/candidatures"><b>{{ s.n }}</b><span>{{ s.label }}</span></a>
                }
              </div>
              @for (c of activeCards(); track c.id) {
                <a class="ln" style="text-decoration: none; color: inherit" [routerLink]="['/app/candidatures', c.id]">
                  <span class="t"><b class="t13">{{ c.title }}</b><span class="c11 c-sec">{{ c.company || 'Entreprise non précisée' }}</span></span>
                  <span class="badge" [class.bd-a]="c.stage === 'interview' || c.stage === 'offer'" [class.bd-n]="c.stage !== 'interview' && c.stage !== 'offer'">{{ stageLabel[c.stage] }}</span>
                </a>
              } @empty {
                <p class="b13 c-sec">Aucune candidature en cours. Choisissez une offre ci-contre.</p>
              }
            </section>

            <section class="card" aria-labelledby="h-tr">
              <div class="card-h"><h2 class="h16" id="h-tr">Salle d’entraînement</h2><a class="t13" routerLink="/app/entrainement">Ouvrir</a></div>
              @if (practice(); as p) {
                <p class="b13" style="margin: 0">{{ plural(p.sessions.length, 'séance faite', 'séances faites') }}@if (lastScore() !== null) { · dernière note {{ score(lastScore()) }}/5 }</p>
                @if (p.freeLeft !== null) {
                  <div class="pr"><span class="prog" role="progressbar" [attr.aria-valuenow]="p.freePerWeek - p.freeLeft" aria-valuemin="0" [attr.aria-valuemax]="p.freePerWeek">
                    <span [style.width.%]="((p.freePerWeek - p.freeLeft) / (p.freePerWeek || 1)) * 100"></span></span>
                    <span class="c11 c-sec">{{ p.freeLeft }}/{{ p.freePerWeek }} {{ p.period === 'month' ? 'ce mois-ci' : 'cette semaine' }}</span></div>
                }
                <a class="btn btn-secondary btn-sm" routerLink="/app/entrainement" style="align-self: flex-start"><svg nrIcon="mic"></svg>{{ p.sessions.length ? 'S’entraîner encore' : 'Première séance' }}</a>
              } @else {
                <p class="b13 c-sec" style="margin: 0">Entraînez-vous à l’oral ou à l’écrit, avec un avis sur chaque réponse.</p>
              }
            </section>

            <nr-ai-usage />

            <section class="card" aria-labelledby="h-up">
              <h2 class="h16" id="h-up">À venir</h2>
              @for (u of upcoming(); track u.link.join('/') + u.at) {
                <a class="up" [class.late]="u.late" [routerLink]="u.link">
                  <span class="d"><span>{{ weekday(u.at) }}</span><b>{{ dayNum(u.at) }}</b></span>
                  <span class="t" style="display: flex; flex-direction: column; gap: 2px; min-width: 0"><b class="t13">{{ u.title }}</b>
                    <span class="c11 c-sec">{{ u.sub }}</span></span>
                </a>
              } @empty {
                <p class="b13 c-sec">Rien de prévu. Vos entretiens, relances et séances avec un coach s’afficheront ici.</p>
              }
            </section>

            <section class="card" aria-labelledby="h-act">
              <h2 class="h16" id="h-act">Activité récente</h2>
              @for (a of home()?.activity ?? []; track $index) {
                <a class="ln" style="text-decoration: none; color: inherit" [routerLink]="['/app/candidatures', a.applicationId]">
                  <span class="t"><b class="t13">{{ a.text }}</b><span class="c11 c-sec">{{ a.title }}{{ a.company ? ' · ' + a.company : '' }}</span></span>
                  <span class="c11 c-sec">{{ ago(a.at) }}</span>
                </a>
              } @empty {
                <p class="b13 c-sec">Rien encore. Ce que vous faites sur vos candidatures s’affichera ici.</p>
              }
            </section>
          </aside>
        </div>
      }
    </main>
  `,
})
export class CandidateHome {
  protected readonly scored = scored;
  private readonly auth = inject(Auth);
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  protected readonly home = signal<HomeView | null>(null);
  protected readonly list = signal<ListView | null>(null);
  protected readonly bookings = signal<Booking[]>([]);
  protected readonly practice = signal<PracticeHome | null>(null);
  protected readonly profileDone = signal(false);
  protected readonly loading = signal(true);
  protected readonly error = signal('');
  protected readonly adding = signal('');
  /** The start of the last visit, or null: the last 7 days. */
  private readonly since = signal<string | null>(null);

  protected readonly stageLabel = STAGE_LABEL;
  protected readonly plural = plural;
  protected readonly ago = ago;
  protected readonly offerDate = offerDate;
  protected readonly score = score;

  protected readonly firstName = computed(() => (this.auth.user()?.displayName ?? '').split(' ')[0]);
  protected readonly stats = computed(() => this.list()?.stats ?? null);
  protected readonly sinceLabel = computed(() => {
    const s = this.since();
    return s ? `depuis votre visite du ${fmtDayShort(s)}` : 'ces 7 derniers jours';
  });
  protected readonly answerRate = computed(() => {
    const s = this.stats();
    return s && s.sentTotal ? `${Math.round((s.answers / s.sentTotal) * 100)} %` : '—';
  });
  protected readonly summary = computed(() => {
    const h = this.home();
    const s = this.stats();
    if (!h && !s) return 'Vos offres, vos candidatures et ce qui vient ensuite.';
    const parts = [plural(h?.fresh ?? 0, 'nouvelle offre', 'nouvelles offres'), plural(s?.active ?? 0, 'candidature en cours', 'candidatures en cours')];
    const soon = this.upcoming().filter((u) => !u.late).length;
    if (soon) parts.push(`${soon} à venir`);
    return parts.join(' · ') + '.';
  });
  protected readonly stageCounts = computed(() => {
    const s = this.stats();
    return [
      { label: 'À envoyer', n: s?.toSend ?? 0 },
      { label: 'Envoyées', n: s?.sent ?? 0 },
      { label: 'Entretiens', n: s?.interviews ?? 0 },
      { label: 'Propositions', n: s?.offers ?? 0 },
      { label: 'Terminées', n: s?.done ?? 0 },
    ];
  });
  protected readonly activeCards = computed(() =>
    (this.list()?.items ?? []).filter((c) => ACTIVE.includes(c.stage))
      .sort((a, b) => b.updatedAt.localeCompare(a.updatedAt)).slice(0, 5));

  /** The training room's notes, newest first, for « Mes 8 dernières semaines ». */
  protected readonly practiceScores = computed(() => (this.practice()?.sessions ?? []).map((x) => x.score));

  protected readonly lastScore = computed(() => {
    const scored = (this.practice()?.sessions ?? []).filter((x) => x.score !== null);
    return scored.length ? scored[0].score : null;
  });

  /** The five steps of the landing page, each checked from real data. */
  protected readonly journey = computed<JourneyStep[]>(() => {
    const l = this.list();
    const h = this.home();
    const s = l?.stats;
    return [
      { label: 'Profil', done: this.profileDone(), link: ['/app/profil'], hint: this.profileDone() ? 'Prêt' : 'Le court entretien' },
      { label: 'CV', done: (l?.cvVersion ?? null) !== null, link: ['/app/profil/cv'], hint: (l?.cvVersion ?? null) !== null ? 'Écrit' : 'Écrit avec vos mots' },
      { label: 'Offres', done: !!h?.keywords.length, link: ['/app/offres'], hint: h ? plural(h.total, 'offre', 'offres') : 'Classées pour vous' },
      { label: 'Candidature', done: (s?.sentTotal ?? 0) > 0, link: ['/app/candidatures'], hint: (s?.sentTotal ?? 0) > 0 ? plural(s!.sentTotal, 'envoyée', 'envoyées') : 'Un CV par offre' },
      { label: 'Entraînement', done: (this.practice()?.sessions.length ?? 0) > 0, link: ['/app/entrainement'], hint: 'Avant l’entretien' },
    ];
  });
  protected readonly journeyDone = computed(() => this.journey().filter((x) => x.done).length);
  protected readonly journeyPct = computed(() => this.journeyDone() * 20);

  /** Interviews and follow-ups of the active applications, then the coach sessions; the late ones first. */
  protected readonly upcoming = computed<Upcoming[]>(() => {
    const now = Date.now();
    const items: Upcoming[] = [];
    for (const c of this.list()?.items ?? []) {
      if (!c.nextAt || !ACTIVE.includes(c.stage)) continue;
      const at = new Date(c.nextAt).getTime();
      // A step more than 14 days late is forgotten, not upcoming
      if (at < now - 14 * DAY) continue;
      const kind = c.nextKind ?? 'other';
      const link = kind === 'interview' ? ['/app/candidatures', c.id, 'preparer']
        : kind.startsWith('follow') ? ['/app/candidatures', c.id, 'relance'] : ['/app/candidatures', c.id];
      items.push({
        at: c.nextAt, title: `${NEXT_LABEL[kind]} · ${c.company || c.title}`,
        sub: (at < now ? 'En retard · ' : '') + fmtDateTime(c.nextAt) + (c.nextNote ? ` · ${c.nextNote}` : ''),
        link, icon: kind === 'interview' ? 'briefcase' : 'send', late: at < now,
      });
    }
    for (const b of this.bookings()) {
      if (!UPCOMING_BOOKING.includes(b.status) || new Date(b.startsAt).getTime() < now) continue;
      items.push({
        at: b.startsAt, title: `Séance avec ${b.coachName ?? 'votre coach'}`,
        sub: `${bookingTitle(b)} · ${fmtDateTime(b.startsAt)}${b.status === 'awaiting_payment' ? ' · paiement en attente' : b.status === 'requested' ? ' · à confirmer par le coach' : ''}`,
        link: ['/app/reservations', b.id], icon: 'users', late: false,
      });
    }
    return items.sort((a, b) => a.at.localeCompare(b.at)).slice(0, 6);
  });

  /** The one next step, most urgent first. */
  protected readonly next = computed<NextStep | null>(() => {
    const h = this.home();
    const l = this.list();
    const now = Date.now();
    if (l && l.cvVersion === null && !h?.keywords.length) {
      return { title: 'Créez votre profil', text: 'Un court entretien, puis votre CV écrit avec vos mots. Les offres seront ensuite classées pour vous.',
        label: 'Commencer mon profil', link: ['/app/premiers-pas'], figure: '10 min', figureText: 'environ' };
    }
    const cards = l?.items ?? [];
    const soon = (c: Card) => c.nextAt && new Date(c.nextAt).getTime() >= now - DAY && new Date(c.nextAt).getTime() < now + 7 * DAY;
    const interview = cards.filter((c) => ACTIVE.includes(c.stage) && c.nextKind === 'interview' && soon(c))
      .sort((a, b) => a.nextAt!.localeCompare(b.nextAt!))[0];
    if (interview) {
      return { title: `Préparez l’entretien chez ${interview.company || interview.title}`,
        text: 'Les besoins du poste, vos exemples et les questions probables, à partir de l’offre et de votre CV.',
        label: 'Préparer l’entretien', link: ['/app/candidatures', interview.id, 'preparer'],
        figure: fmtDayShort(interview.nextAt), figureText: fmtDateTime(interview.nextAt).split(' à ')[1] ?? '' };
    }
    const session = this.bookings().filter((b) => UPCOMING_BOOKING.includes(b.status) && new Date(b.startsAt).getTime() >= now
      && new Date(b.startsAt).getTime() < now + 3 * DAY).sort((a, b) => a.startsAt.localeCompare(b.startsAt))[0];
    if (session) {
      return { title: session.status === 'awaiting_payment' ? `Payez votre séance avec ${session.coachName ?? 'votre coach'}` : `Séance avec ${session.coachName ?? 'votre coach'}`,
        text: `${bookingTitle(session)}. Notez ce que vous voulez travailler.`, label: 'Voir la séance', link: ['/app/reservations', session.id],
        figure: fmtDayShort(session.startsAt), figureText: fmtDateTime(session.startsAt).split(' à ')[1] ?? '' };
    }
    const follow = cards.filter((c) => ACTIVE.includes(c.stage) && c.nextKind?.startsWith('follow') && c.nextAt && new Date(c.nextAt).getTime() <= now + DAY)
      .sort((a, b) => a.nextAt!.localeCompare(b.nextAt!))[0];
    if (follow) {
      return { title: `Relancez ${follow.company || follow.title}`, text: `${NEXT_LABEL[follow.nextKind!]} : un message court est prêt à relire.`,
        label: 'Préparer la relance', link: ['/app/candidatures', follow.id, 'relance'],
        figure: fmtDayShort(follow.nextAt), figureText: 'relance prévue' };
    }
    const toSend = cards.filter((c) => c.stage === 'to_send').sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))[0];
    if (toSend) {
      return { title: `Envoyez votre candidature : ${toSend.title}`,
        text: toSend.hasCv ? 'Votre CV pour cette offre est prêt. Relisez-le, puis envoyez-le vous-même.' : 'Créez le CV et la lettre pour cette offre, puis envoyez-les vous-même.',
        label: 'Ouvrir la candidature', link: ['/app/candidatures', toSend.id],
        figure: plural(l?.stats.toSend ?? 1, 'offre', 'offres'), figureText: 'à envoyer' };
    }
    const best = h?.best[0];
    if (best) {
      return { title: `Postulez : ${best.title}`, text: `${this.where(best)}. Un CV et une lettre faits pour cette offre, envoyés par vous.`,
        label: 'Préparer ma candidature', offer: best, figure: `${best.score} %`, figureText: 'de correspondance avec votre CV' };
    }
    return { title: 'Parcourez les offres', text: 'Toutes les offres trouvées, classées selon votre profil.', label: 'Voir les offres',
      link: ['/app/offres'], figure: String(h?.total ?? 0), figureText: 'offres' };
  });

  constructor() {
    this.since.set(this.visit());
    void this.load();
  }

  private async load(): Promise<void> {
    const since = this.since();
    const [home, list, bookings, practice, profile] = await Promise.allSettled([
      this.api.get<HomeView>('/api/career/home', since ? { since } : {}),
      this.api.get<ListView>('/api/career/applications'),
      this.api.get<Booking[]>('/api/coach/bookings'),
      this.api.get<PracticeHome>('/api/coach/practice'),
      this.api.get<{ completion: number; onboardingDoneAt: string | null }>('/api/career/profile'),
    ]);
    if (practice.status === 'fulfilled') this.practice.set(practice.value);
    if (profile.status === 'fulfilled') this.profileDone.set(!!profile.value.onboardingDoneAt || profile.value.completion >= 60);
    if (home.status === 'fulfilled') this.home.set(home.value);
    if (list.status === 'fulfilled') this.list.set(list.value);
    if (bookings.status === 'fulfilled') this.bookings.set(bookings.value);
    const failed = home.status === 'rejected' ? home.reason : list.status === 'rejected' ? list.reason : null;
    if (failed) this.error.set(messageOf(failed));
    this.loading.set(false);
  }

  /** The start of the last visit, kept in this browser per account; this visit's start is saved for the next one. */
  private visit(): string | null {
    const id = this.auth.user()?.id;
    if (!id) return null;
    const key = `nr.home.visit.${id}`;
    const now = Date.now();
    let saved: { at: number; since: string | null } | null = null;
    try {
      saved = JSON.parse(localStorage.getItem(key) ?? 'null');
    } catch {
      saved = null;
    }
    const since = !saved ? null : now - saved.at > VISIT_GAP ? new Date(saved.at).toISOString() : saved.since;
    try {
      localStorage.setItem(key, JSON.stringify({ at: now, since }));
    } catch {
      // Private mode: every visit shows the last 7 days
    }
    return since;
  }

  protected async prepare(j: Ranked): Promise<void> {
    this.adding.set(j.id);
    try {
      const d = await this.api.post<Detail>('/api/career/applications', { jobId: j.id });
      void this.router.navigate(['/app/candidatures', d.id]);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.adding.set('');
    }
  }

  protected where(j: Ranked): string {
    return [j.company, j.location].filter(Boolean).join(' · ') + (j.remote ? ' · à distance' : '');
  }

  protected weekday(v: string): string {
    return new Intl.DateTimeFormat('fr-FR', { weekday: 'short', timeZone: 'Africa/Tunis' }).format(new Date(v));
  }

  protected dayNum(v: string): string {
    return new Intl.DateTimeFormat('fr-FR', { day: 'numeric', timeZone: 'Africa/Tunis' }).format(new Date(v));
  }
}
