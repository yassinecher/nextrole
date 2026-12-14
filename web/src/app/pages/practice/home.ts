import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDay, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { unlockSpeech } from '../../core/speech';
import { Exercise, exerciseFacts } from '../coaching/common';
import { LANG_IN, MODE_LABEL, PracticeTabs, score, Session, SessionItem, SessionLang, Style, STYLE_LABEL } from './common';
import { pageOf, Pager } from '../../core/pager';

interface Home {
  pass: { orderId: string; days: number; startsAt: string; endsAt: string } | null;
  freePerWeek: number;
  freeLeft: number | null;
  /** month: the plan's interviews (completed ones count); week: the former rule, when the count is not available. */
  period?: 'month' | 'week';
  open?: number;
  sessions: SessionItem[];
}

/** S14 and S34: start a session (written, audio or video; general questions or an offer), see the past ones. */
@Component({
  selector: 'nr-practice-home',
  imports: [FormsModule, RouterLink, Icon, PracticeTabs, Pager],
  styleUrl: '../../../design/boards/S34-coach-new.css',
  template: `
    <main class="main">
      <nr-practice-tabs />
      <div class="ph">
        <div class="hd"><h1 class="d28">Salle d’entraînement</h1>
          <p class="b13 c-sec">Entraînez-vous comme en vrai. Prenez les bons réflexes, corrigez vos erreurs.</p></div>
      </div>
      <div class="cols">
        <div class="mc">
          <form class="card" aria-label="Nouvelle séance" (ngSubmit)="start()">
            <div class="card-h"><h2 class="h16">Nouvelle séance</h2>
              <button class="btn btn-ghost btn-sm" type="button" (click)="more.set(!more())" [attr.aria-expanded]="more()">{{ more() ? 'Moins d’options' : 'Plus d’options' }}</button></div>
            <label class="field"><span class="lbl">Questions</span>
              <span class="sel"><select name="source" [(ngModel)]="source">
                @for (j of jobs(); track j.id) { <option [value]="'offer:' + j.id">Pour un métier : {{ j.title }}</option> }
                @for (o of offers(); track o.id) { <option [value]="'offer:' + o.id">Pour une offre : {{ o.title }}@if (o.company) { · {{ o.company }} }</option> }
                <option value="general">Entretien général (questions classiques)</option>
              </select><svg nrIcon="chevron-down"></svg></span>
              <span class="hint">{{ forJob() ? 'Les questions partent de ce que demande ce métier et de votre CV.' : source.startsWith('offer:') ? 'Les questions partent de l’offre et de votre CV.' : 'Des questions classiques d’entretien.' }}
                Pour vos propres questions : <a routerLink="/app/entrainement/questions">Mes questions</a>.</span></label>
            <div class="field"><span class="lbl">Langue de l’entretien</span>
              <div class="seg" role="group" aria-label="Langue de l’entretien" style="flex-wrap: wrap; height: auto">
                @for (l of european; track l.v) {
                  <button type="button" [class.is-active]="language === l.v" [attr.aria-pressed]="language === l.v" (click)="language = l.v" [attr.lang]="l.v">{{ l.label }}</button>
                }
                <button type="button" [class.is-active]="arabic()" [attr.aria-pressed]="arabic()" (click)="language = arabic() ? language : 'tn'" lang="ar">عربي</button>
              </div></div>
            @if (arabic()) {
              <div class="field"><span class="lbl">Quel arabe ?</span>
                <div class="seg" role="group" aria-label="Quel arabe ?">
                  <button type="button" [class.is-active]="language === 'tn'" [attr.aria-pressed]="language === 'tn'" (click)="language = 'tn'" lang="ar">الدارجة التونسية</button>
                  <button type="button" [class.is-active]="language === 'ar'" [attr.aria-pressed]="language === 'ar'" (click)="language = 'ar'" lang="ar">العربية الفصحى</button>
                </div></div>
            }
            <div class="field"><span class="lbl">Type d’entretien</span>
              <div class="seg" role="group" aria-label="Type d’entretien">
                <button type="button" [class.is-active]="style === 'guided'" [attr.aria-pressed]="style === 'guided'" (click)="style = 'guided'">Guidé</button>
                <button type="button" [class.is-active]="style === 'real'" [attr.aria-pressed]="style === 'real'" (click)="style = 'real'">Entretien réel</button>
              </div>
              <span class="hint">{{ style === 'guided'
                ? 'Des indices, ce que le recruteur attend, et un avis après chaque réponse. Les questions travaillent vos points faibles.'
                : 'Sans indice, avec des relances comme en vrai. Tout l’avis arrive à la fin, dans un rapport détaillé.' }}</span></div>
            @if (more()) {
              <div class="field"><span class="lbl">Contenu de la séance</span>
                <div class="seg" role="group" aria-label="Nombre de questions">
                  <button type="button" [class.is-active]="count === 2" [attr.aria-pressed]="count === 2" (click)="count = 2">Courte · 2 questions</button>
                  <button type="button" [class.is-active]="count === 5" [attr.aria-pressed]="count === 5" (click)="count = 5">Complète · 5 questions</button>
                </div>
                <span class="hint">Une séance complète dure environ 12 minutes, comme un vrai entretien.</span></div>
              <div class="field"><span class="lbl">Temps pour réfléchir</span>
                <div class="seg" role="group" aria-label="Temps pour réfléchir">
                  @for (t of [0, 15, 30]; track t) {
                    <button type="button" [class.is-active]="think === t" [attr.aria-pressed]="think === t" (click)="think = t">{{ t ? t + ' s' : 'Aucun' }}</button>
                  }
                </div>
                <span class="hint">Avant chaque réponse. La zone de réponse s’ouvre ensuite.</span></div>
            }
            <fieldset class="field" style="border: 0; padding: 0; margin: 0; gap: 10px">
              <legend class="lbl" style="margin-bottom: 10px">Vous répondez</legend>
              <div class="grid3" style="gap: 12px">
                @for (m of modes; track m.v) {
                  <label class="opt" [class.on]="mode === m.v">
                    <span class="row" style="gap: 8px"><input type="radio" name="mode" [value]="m.v" [(ngModel)]="mode"><svg [nrIcon]="m.icon"></svg><b class="t13">{{ m.label }}</b></span>
                    <span class="p12 c-sec">{{ m.text }}</span>
                  </label>
                }
              </div>
              <span class="hint">Vous pouvez changer de mode pendant la séance.</span>
            </fieldset>
            @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
            <div class="row between wrap">
              <span class="b12 c-sec">
                @if (home()?.pass; as p) { Pass Coach actif jusqu’au {{ day(p.endsAt) }}. }
                @else if (home()) { {{ freeText() }} }
              </span>
              <button class="btn btn-primary btn-lg" type="submit" [disabled]="busy()"><svg nrIcon="play"></svg>{{ busy() ? 'L’IA prépare vos questions…' : 'Commencer' }}</button>
            </div>
          </form>

          @if (exercises().length) {
            <section class="card" aria-labelledby="h-ex">
              <div class="card-h"><h2 class="h16" id="h-ex">Exercices de vos coachs</h2><span class="c11m c-sec">{{ plural(exercises().length, 'exercice', 'exercices') }}</span></div>
              @for (e of exercises(); track e.id) {
                <div class="lrow tight" style="align-items: flex-start">
                  <div class="col" style="gap: 4px; flex: 1; min-width: 0">
                    <b class="t13">{{ e.title }}</b>
                    <span class="c11 c-sec">De {{ e.coachName }} · {{ facts(e) }}@if (e.dueOn) { · à faire avant le {{ day(e.dueOn) }} }</span>
                    @if (e.instructions) { <p class="b12 c-sec" style="white-space: pre-line">{{ e.instructions }}</p> }
                  </div>
                  @switch (e.status) {
                    @case ('sent') {
                      <div class="row" style="gap: 6px">
                        <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="decline(e)">Refuser</button>
                        <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="startExercise(e)"><svg nrIcon="play"></svg>Commencer</button>
                      </div>
                    }
                    @case ('started') { <a class="btn btn-primary btn-sm" [routerLink]="['/app/entrainement/seances', e.sessionId]">Continuer</a> }
                    @case ('done') { <a class="t13" [routerLink]="['/app/entrainement/seances', e.sessionId, 'rapport']">Voir le rapport</a> }
                    @default { <span class="badge bd-o">Refusé</span> }
                  }
                </div>
              }
              <p class="c11 c-sec">Le coach voit vos notes et ses avis seulement si vous partagez vos progrès avec lui. Jamais vos réponses.</p>
            </section>
          }

          <section class="card" aria-label="Mes séances">
            <div class="card-h"><h2 class="h16">Mes séances</h2><span class="c11m c-sec">{{ plural(home()?.sessions?.length ?? 0, 'séance', 'séances') }}</span></div>
            @if (loadError()) {
              <div class="callout danger" role="alert">{{ loadError() }}</div>
            } @else if (!home()) {
              <div class="loading sk"><span class="spin"></span>Chargement…</div>
            } @else if (!home()!.sessions.length) {
              <p class="b13 c-sec">Pas encore de séance. Commencez par un entretien général : 5 questions, un avis sur chaque réponse.</p>
            } @else {
              <div class="tbl-box">
                <table class="tbl">
                  <thead><tr><th scope="col"><span class="sr-only">Comparer</span></th><th scope="col">Date</th><th scope="col">Questions</th><th scope="col">Mode</th><th scope="col">Réponses</th><th scope="col">Avis</th><th scope="col"><span class="sr-only">Rapport</span></th></tr></thead>
                  <tbody>
                    @for (s of pageOf(home()!.sessions, pgSessions(), 20); track s.id) {
                      <tr>
                        <td>@if (s.status === 'done') { <input type="checkbox" [checked]="picked().includes(s.id)" (change)="pick(s.id)"
                              [disabled]="!picked().includes(s.id) && picked().length >= 2" [attr.aria-label]="'Comparer la séance du ' + day(s.createdAt)"> }</td>
                        <td>{{ day(s.createdAt) }}</td>
                        <td>{{ s.title }}<br><span class="c11 c-sec">{{ styleLabel[s.style ?? 'guided'] }}@if (s.language && s.language !== 'fr') { · {{ langIn[s.language] }} }</span></td>
                        <td><span class="badge bd-n">{{ modeLabel[s.mode] ?? s.mode }}</span></td>
                        <td>{{ s.answered }} sur {{ s.total }}</td>
                        <td>{{ s.score != null ? score(s.score) + ' / 5' : '—' }}</td>
                        <td>
                          @if (s.status === 'done') { <a class="t13" [routerLink]="['/app/entrainement/seances', s.id, 'rapport']">Voir le rapport</a> }
                          @else { <a class="t13" [routerLink]="['/app/entrainement/seances', s.id]">Continuer</a> }
                        </td>
                      </tr>
                    }
                  </tbody>
                </table>
                    <nr-pager [total]="home()!.sessions.length" [size]="20" [(page)]="pgSessions" label="Pages des séances" />
                <div class="row between wrap" style="gap: 8px; margin-top: 10px">
                  <span class="c11 c-sec">Cochez deux séances terminées pour les comparer. Relire et comparer ne compte pas comme un entretien.</span>
                  @if (picked().length === 2) {
                    <a class="btn btn-secondary btn-sm" routerLink="/app/entrainement/comparer" [queryParams]="{ a: picked()[0], b: picked()[1] }">Comparer les 2 séances</a>
                  }
                </div>
              </div>
            }
          </section>
        </div>
        <aside class="sc">
          <section class="card" aria-label="Ce que vous recevez">
            <h2 class="h16">Ce que vous recevez</h2>
            <ul style="display: grid; gap: 8px; margin: 0; padding: 0; list-style: none">
              <li class="li"><svg nrIcon="check"></svg>Les questions d’un vrai entretien, et ce qu’on attend d’une bonne réponse</li>
              <li class="li"><svg nrIcon="check"></svg>À l’oral : la transcription, votre débit, vos « euh » et vos longs silences</li>
              <li class="li"><svg nrIcon="check"></svg>En vidéo : un contrôle de la lumière de l’image</li>
              <li class="li"><svg nrIcon="check"></svg>Un avis de l’IA sur le contenu de chaque réponse</li>
              <li class="li"><svg nrIcon="check"></svg>Trois notes : répond à la question, structure, exemples concrets</li>
              <li class="li"><svg nrIcon="check"></svg>Vos points forts et quoi améliorer</li>
              <li class="li"><svg nrIcon="check"></svg>Vos progrès, séance après séance</li>
            </ul>
          </section>
          <section class="card" aria-label="Ce que l’IA ne fait jamais">
            <h2 class="h16">Ce que l’IA ne fait jamais</h2>
            <ul style="display: grid; gap: 8px; margin: 0; padding: 0; list-style: none">
              <li class="li"><svg nrIcon="x"></svg>Analyser vos émotions, votre stress ou votre confiance</li>
              <li class="li"><svg nrIcon="x"></svg>Juger votre visage ou votre apparence</li>
              <li class="li"><svg nrIcon="x"></svg>Donner une note sur votre personne</li>
            </ul>
            <p class="c11 c-sec">L’avis porte sur vos réponses, jamais sur vous.</p>
          </section>
        </aside>
      </div>
    </main>
  `,
})
export class PracticeHome {
  protected readonly pgSessions = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  protected source = 'general';
  /** Voice by default: the session opens as a call (user, 2026-12-02). */
  protected mode: 'text' | 'audio' | 'video' = 'audio';
  protected readonly modes = [
    { v: 'audio' as const, label: 'Appel vocal', icon: 'mic' as const, text: 'L’IA pose les questions à voix haute, vous répondez en parlant, comme au téléphone.' },
    { v: 'text' as const, label: 'Écrit', icon: 'pen' as const, text: 'Vous écrivez comme vous parleriez au recruteur.' },
    { v: 'video' as const, label: 'Vidéo (caméra et micro)', icon: 'video' as const, text: 'Comme un entretien en visio. La vidéo reste dans ce navigateur.' },
  ];
  protected readonly offers = signal<{ id: string; title: string; company: string }[]>([]);
  /** The jobs of « Mes métiers » the person aims at: a session may be about one of them, without any offer. */
  protected readonly jobs = signal<{ id: string; title: string }[]>([]);
  protected language: SessionLang = 'fr';
  protected style: Style = 'guided';
  protected readonly european: { v: SessionLang; label: string }[] = [
    { v: 'fr', label: 'Français' }, { v: 'en', label: 'English' }, { v: 'it', label: 'Italiano' }, { v: 'es', label: 'Español' },
    { v: 'de', label: 'Deutsch' },
  ];
  /** Arabic: the candidate says which one, Tunisian Derja (tn, first) or standard Arabic (ar). */
  protected arabic(): boolean {
    return this.language === 'ar' || this.language === 'tn';
  }
  protected count = 5;
  protected think = 0;
  protected readonly more = signal(false);
  protected readonly home = signal<Home | null>(null);
  protected readonly exercises = signal<Exercise[]>([]);
  protected readonly facts = exerciseFacts;
  protected readonly loadError = signal('');
  protected readonly error = signal('');
  protected readonly needsPass = signal(false);
  protected readonly busy = signal(false);
  protected readonly modeLabel = MODE_LABEL;
  protected readonly styleLabel = STYLE_LABEL;
  protected readonly langIn = LANG_IN;
  /** Two finished sessions to compare. */
  protected readonly picked = signal<string[]>([]);

  protected pick(id: string): void {
    this.picked.update((p) => (p.includes(id) ? p.filter((x) => x !== id) : [...p, id].slice(-2)));
  }
  protected readonly day = fmtDay;
  protected readonly plural = plural;
  protected readonly score = score;

  constructor() {
    void this.load();
    this.api.get<Exercise[]>('/api/coach/exercises').then((list) => this.exercises.set(list), () => this.exercises.set([]));
    const query = inject(ActivatedRoute).snapshot.queryParamMap;
    const wanted = query.get('offre');
    const job = query.get('metier');
    this.api.get<{ paths: { id: string; title: string; status: string }[] }>('/api/career/paths').then((b) => {
      this.jobs.set(b.paths.filter((p) => p.status === 'chosen' || p.id === job));
      if (job && b.paths.some((p) => p.id === job)) this.source = 'offer:' + job;
    }, () => undefined);
    this.api.get<{ items: { id: string; title: string; company: string; stage: string }[] }>('/api/career/applications').then((l) => {
      const open = l.items.filter((a) => a.stage !== 'rejected' && a.stage !== 'dropped').slice(0, 30);
      this.offers.set(open);
      if (wanted && open.some((o) => o.id === wanted)) this.source = 'offer:' + wanted;
    }, () => this.offers.set([]));
  }

  protected async startExercise(e: Exercise): Promise<void> {
    this.busy.set(true);
    try {
      const { sessionId } = await this.api.post<{ sessionId: string }>(`/api/coach/exercises/${e.id}/start`);
      await this.router.navigate(['/app/entrainement/seances', sessionId]);
    } catch (err) {
      this.error.set(messageOf(err));
    } finally {
      this.busy.set(false);
    }
  }

  protected async decline(e: Exercise): Promise<void> {
    this.busy.set(true);
    try {
      const saved = await this.api.post<Exercise>(`/api/coach/exercises/${e.id}/decline`);
      this.exercises.update((list) => list.map((x) => (x.id === e.id ? saved : x)));
    } catch (err) {
      this.error.set(messageOf(err));
    } finally {
      this.busy.set(false);
    }
  }

  protected forJob(): boolean {
    return this.jobs().some((j) => this.source === 'offer:' + j.id);
  }

  private async load(): Promise<void> {
    try {
      this.home.set(await this.api.get<Home>('/api/coach/practice'));
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  protected freeText(): string {
    const h = this.home();
    if (!h || h.freeLeft == null) return '';
    if (h.period === 'month') {
      if (h.freeLeft > 0) return `${plural(h.freeLeft, 'entretien', 'entretiens')} encore ce mois-ci (sur ${h.freePerWeek}). Un entretien compte quand son rapport est prêt.`;
      return h.open ? 'Terminez ou supprimez la séance déjà commencée pour en ouvrir une autre.'
        : `Vos ${h.freePerWeek} entretiens du mois sont faits. Ils reviennent le 1er du mois.`;
    }
    return h.freeLeft > 0
      ? `${plural(h.freeLeft, 'séance', 'séances')} encore cette semaine.`
      : 'Vos séances de la semaine sont faites. Revenez dans quelques jours.';
  }

  protected async start(): Promise<void> {
    // Inside the click: lets the browser play the AI's voice when the session opens.
    if (this.mode === 'audio') unlockSpeech();
    this.busy.set(true);
    this.error.set('');
    this.needsPass.set(false);
    try {
      const offer = this.source.startsWith('offer:') ? this.source.slice(6) : null;
      const session = await this.api.post<Session>('/api/coach/practice/sessions', {
        source: offer ? 'offer' : this.source, offerId: offer, count: this.count, language: this.language,
        thinkSeconds: this.think, mode: this.mode, style: this.style,
      });
      await this.router.navigate(['/app/entrainement/seances', session.id]);
    } catch (e) {
      this.error.set(messageOf(e));
      this.needsPass.set((e as ApiError).code === 'pass_required');
    } finally {
      this.busy.set(false);
    }
  }
}
