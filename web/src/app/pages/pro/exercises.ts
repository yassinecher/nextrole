import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { ago, fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { Exercise, EXERCISE_STATUS, ExerciseQuestion, exerciseFacts, ORIGIN_LABEL, Shares } from '../coaching/common';
import { Feedback, FeedbackView, Kind, KIND_LABEL, KINDS, score } from '../practice/common';

interface ResultLine { position: number; kind: Kind; text: string; answered: boolean; feedback: Feedback | null; score: number | null }
interface ExerciseFile { exercise: Exercise; shares: Shares; weaknesses: string | null; result: ResultLine[] | null }

/** The exercises a coach prepared for their clients. */
@Component({
  selector: 'nr-pro-exercises',
  imports: [FormsModule, RouterLink, Icon, Modal],
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Exercices</h1>
        <p class="b13 c-sec">Préparez avec l’IA un entraînement sur mesure : de vraies questions d’entretien, pour un client.</p></div>
        <button class="btn btn-primary" type="button" (click)="openNew()"><svg nrIcon="plus"></svg>Nouvel exercice</button></div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!list()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!list()!.length) {
        <div class="empty card"><b>Pas encore d’exercice</b><span class="b13 c-sec">Choisissez un client : l’IA vous propose des questions d’après vos notes sur l’entreprise et ses points faibles.</span></div>
      } @else {
        <div class="tbl-box">
          <table class="tbl">
            <thead><tr><th scope="col">Exercice</th><th scope="col">Client</th><th scope="col">Questions</th><th scope="col">À faire avant</th><th scope="col">État</th><th scope="col">Modifié</th></tr></thead>
            <tbody>
              @for (e of list(); track e.id) {
                <tr>
                  <td><a class="t13" [routerLink]="['/pro/exercices', e.id]">{{ e.title }}</a></td>
                  <td>{{ e.candidateName }}</td>
                  <td>{{ e.questionCount }}</td>
                  <td>{{ e.dueOn ? day(e.dueOn) : '—' }}</td>
                  <td><span class="badge" [class]="status[e.status].badge">{{ status[e.status].label }}</span></td>
                  <td class="c-sec">{{ ago(e.updatedAt) }}</td>
                </tr>
              }
            </tbody>
          </table>
        </div>
      }
    </main>
    @if (creating()) {
      <nr-modal title="Nouvel exercice" (closed)="creating.set(false)">
        <form class="col" style="gap: 14px" (ngSubmit)="create()">
          <label class="field"><span class="lbl">Pour quel client ?</span>
            <span class="sel" style="width: 100%"><select name="client" [(ngModel)]="clientId" required>
              @for (c of clients(); track c.id) { <option [value]="c.id">{{ c.name }}</option> }
            </select><svg nrIcon="chevron-down"></svg></span>
            @if (!clients().length) { <span class="hint">Vos clients s’affichent ici dès leur première réservation payée.</span> }</label>
          <label class="field"><span class="lbl">Titre</span>
            <span class="input"><input name="title" maxlength="120" [(ngModel)]="title" placeholder="Entretien RH chez …"></span></label>
          @if (createError()) { <p class="callout danger" role="alert">{{ createError() }}</p> }
          <div class="row" style="justify-content: flex-end"><button class="btn btn-ghost" type="button" (click)="creating.set(false)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="!clientId || busy()">Créer</button></div>
        </form>
      </nr-modal>
    }
  `,
})
export class ProExercisesPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly list = signal<Exercise[] | null>(null);
  protected readonly clients = signal<{ id: string; name: string }[]>([]);
  protected readonly creating = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly createError = signal('');
  protected readonly status = EXERCISE_STATUS;
  protected readonly day = fmtDay;
  protected readonly ago = ago;
  protected clientId = '';
  protected title = '';

  constructor() {
    this.api.get<Exercise[]>('/api/coach/pro/exercises').then((l) => this.list.set(l), (e) => this.error.set(messageOf(e)));
  }

  protected async openNew(): Promise<void> {
    this.createError.set('');
    this.creating.set(true);
    try {
      const clients = await this.api.get<{ id: string; name: string }[]>('/api/coach/pro/clients');
      this.clients.set(clients);
      this.clientId = clients[0]?.id ?? '';
    } catch (e) {
      this.createError.set(messageOf(e));
    }
  }

  protected async create(): Promise<void> {
    this.busy.set(true);
    try {
      const name = this.clients().find((c) => c.id === this.clientId)?.name.split(' ')[0] ?? '';
      const e = await this.api.post<Exercise>('/api/coach/pro/exercises',
        { candidateId: this.clientId, title: this.title.trim() || `Entraînement pour ${name}` });
      await this.router.navigate(['/pro/exercices', e.id]);
    } catch (e) {
      this.createError.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}

/** S59: prepare an exercise with the AI: the sources, the questions, the instructions and the date, then send. */
@Component({
  selector: 'nr-pro-exercise',
  imports: [FormsModule, RouterLink, Icon, Confirm, FeedbackView],
  styleUrl: '../../../design/boards/S59-pro-exercise-ai.css',
  template: `
    <main class="main">
      <a class="tnote" routerLink="/pro/exercices"><svg nrIcon="arrow-left" class="ic-14"></svg>Exercices</a>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!file()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let e = file()!.exercise;
        <div class="ph">
          <div class="hd"><span class="badge" [class]="status[e.status].badge" style="align-self: flex-start">{{ status[e.status].label }}</span>
            @if (draft()) {
              <label class="sr-only" for="ex-title">Titre</label>
              <span class="input" style="width: 420px; max-width: 100%"><input id="ex-title" name="title" maxlength="120" [(ngModel)]="title" class="h18"></span>
            } @else { <h1 class="d28">{{ e.title }}</h1> }
            <p class="b13 c-sec">Pour {{ e.candidateName }}@if (e.sentAt) { · envoyé le {{ day(e.sentAt) }} }</p></div>
          @if (draft()) {
            <div class="row" style="gap: 8px">
              <button class="btn btn-ghost" type="button" (click)="askDelete(e)"><svg nrIcon="trash"></svg>Supprimer</button>
              <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="save()">Enregistrer le brouillon</button>
              <button class="btn btn-primary" type="button" [disabled]="busy() || !questions().length" (click)="askSend(e)"><svg nrIcon="send"></svg>Envoyer à {{ first(e.candidateName) }}</button>
            </div>
          }
        </div>
        @if (saveError()) { <p class="callout danger" role="alert">{{ saveError() }}</p> }
        <div class="cols">
          <div class="mc">
            @if (draft()) {
              <section class="card" aria-labelledby="h-src">
                <h2 class="h16" id="h-src">1. Les sources de l’IA</h2>
                <div class="srcb"><span class="tile"><svg nrIcon="trend"></svg></span>
                  <div class="tx"><b class="t13">Ses points faibles</b>
                    @if (file()!.weaknesses) { <p class="b12 c-sec" style="white-space: pre-line">{{ file()!.weaknesses }}</p> }
                    @else { <p class="b12 c-sec">{{ first(e.candidateName) }} ne partage pas ses progrès : l’IA ne s’appuie que sur vos notes.</p> }</div></div>
                <label class="field"><span class="lbl">Vos notes sur l’entreprise et le poste</span>
                  <span class="input area"><textarea name="company" maxlength="2000" style="min-height: 110px" [(ngModel)]="companyNotes"
                    placeholder="Ce que vous savez de l’entretien : le poste, l’équipe, les questions habituelles, ce que le recruteur cherche."></textarea></span>
                  <span class="hint"><svg nrIcon="lock" class="ic-12"></svg> Jamais montrées à {{ first(e.candidateName) }}. Sans nom ni coordonnées : elles partent à l’IA.</span></label>
              </section>
              <section class="card" aria-labelledby="h-q">
                <div class="card-h"><h2 class="h16" id="h-q">2. Les questions</h2><span class="c11m c-sec">{{ questions().length }} sur 12</span></div>
                <div class="col" style="gap: 10px; padding: 12px; border-radius: 10px; background: #f6f8f6">
                  <span class="lbl">Préparer avec l’IA</span>
                  <div class="row wrap" style="gap: 6px">
                    @for (k of kinds; track k) {
                      <button type="button" class="chip static" [style.background]="picked().has(k) ? '#173a2c' : null" [style.color]="picked().has(k) ? '#fff' : null"
                              [attr.aria-pressed]="picked().has(k)" (click)="toggleKind(k)">{{ kindLabel[k] }}</button>
                    }
                  </div>
                  <div class="row wrap between" style="gap: 10px">
                    <div class="seg" role="group" aria-label="Nombre de questions">
                      @for (n of [3, 5, 8]; track n) { <button type="button" [class.is-active]="count === n" [attr.aria-pressed]="count === n" (click)="count = n">{{ n }} questions</button> }
                    </div>
                    <div class="seg" role="group" aria-label="Langue">
                      <button type="button" [class.is-active]="language === 'fr'" [attr.aria-pressed]="language === 'fr'" (click)="language = 'fr'">Français</button>
                      <button type="button" [class.is-active]="language === 'en'" [attr.aria-pressed]="language === 'en'" (click)="language = 'en'">English</button>
                      <button type="button" [class.is-active]="language === 'ar'" [attr.aria-pressed]="language === 'ar'" (click)="language = 'ar'" lang="ar">عربي</button>
                    </div>
                    <button class="btn btn-accent btn-sm" type="button" [disabled]="suggesting() || questions().length >= 12" (click)="suggest()">
                      <svg nrIcon="sparkle"></svg>{{ suggesting() ? 'L’IA prépare les questions…' : 'Proposer des questions' }}</button>
                  </div>
                  @if (suggestError()) { <p class="callout danger" role="alert">{{ suggestError() }}</p> }
                </div>
                @for (q of questions(); track $index; let i = $index) {
                  <div class="qq">
                    <span class="n">{{ i + 1 }}</span>
                    <div class="bd">
                      <div class="row wrap" style="gap: 8px">
                        <span class="sel"><select [ngModel]="q.kind" (ngModelChange)="patch(i, { kind: $event })" [attr.aria-label]="'Type de la question ' + (i + 1)">
                          @for (k of kinds; track k) { <option [value]="k">{{ kindLabel[k] }}</option> }
                        </select><svg nrIcon="chevron-down"></svg></span>
                        <span class="src" [class.ai]="q.origin === 'notes' || q.origin === 'weakness' || q.origin === 'general'" [class.me]="q.origin === 'own' || q.origin === 'bank'">{{ originLabel[q.origin] }}</span>
                      </div>
                      <span class="input area"><textarea [ngModel]="q.text" (ngModelChange)="patch(i, { text: $event })" maxlength="600" style="min-height: 52px" [attr.aria-label]="'Question ' + (i + 1)"></textarea></span>
                      <span class="input area"><textarea [ngModel]="q.expects ?? ''" (ngModelChange)="patch(i, { expects: $event })" maxlength="600" style="min-height: 40px"
                        placeholder="Ce qu’on attend d’une bonne réponse (facultatif)" [attr.aria-label]="'Ce qu’on attend, question ' + (i + 1)"></textarea></span>
                    </div>
                    <span class="acts">
                      <button class="ib ib-ghost ib-sm" type="button" aria-label="Monter" [disabled]="i === 0" (click)="move(i, -1)"><svg nrIcon="chevron-up"></svg></button>
                      <button class="ib ib-ghost ib-sm" type="button" aria-label="Descendre" [disabled]="i === questions().length - 1" (click)="move(i, 1)"><svg nrIcon="chevron-down"></svg></button>
                      <button class="ib ib-ghost ib-sm" type="button" aria-label="Retirer" (click)="removeQuestion(i)"><svg nrIcon="trash"></svg></button>
                    </span>
                  </div>
                } @empty {
                  <p class="b13 c-sec">Pas encore de question. Laissez l’IA en proposer, puis gardez, modifiez ou retirez.</p>
                }
                <button class="btn btn-ghost btn-sm" type="button" style="align-self: flex-start" [disabled]="questions().length >= 12" (click)="addOwn()"><svg nrIcon="plus"></svg>Ajouter ma question</button>
              </section>
              <section class="card" aria-labelledby="h-set">
                <h2 class="h16" id="h-set">3. Consigne et date</h2>
                <label class="field"><span class="lbl">Votre consigne pour {{ first(e.candidateName) }}</span>
                  <span class="input area"><textarea name="instructions" maxlength="1000" style="min-height: 80px" [(ngModel)]="instructions"
                    placeholder="Par exemple : répondez comme le jour de l’entretien, en 2 minutes par question."></textarea></span></label>
                <div class="grid2">
                  <div class="field"><span class="lbl">Temps pour réfléchir</span>
                    <div class="seg" role="group" aria-label="Temps pour réfléchir">
                      @for (t of [0, 15, 30]; track t) { <button type="button" [class.is-active]="think === t" [attr.aria-pressed]="think === t" (click)="think = t">{{ t ? t + ' s' : 'Aucun' }}</button> }
                    </div></div>
                  <label class="field"><span class="lbl">À faire avant le</span>
                    <span class="input"><input type="date" name="due" [(ngModel)]="dueOn"></span></label>
                </div>
                <label class="check"><input type="checkbox" name="video" [(ngModel)]="requiresVideo">Demander l’analyse vidéo (cadrage, lumière, regard caméra)</label>
                <span class="hint">Seulement le cadrage, la lumière et le regard. Jamais les émotions. L’image ne quitte pas son ordinateur.</span>
              </section>
            } @else {
              <section class="card" aria-labelledby="h-qs">
                <h2 class="h16" id="h-qs">Les questions</h2>
                @for (q of e.questions ?? []; track $index; let i = $index) {
                  <div class="bk"><span class="b13"><b>{{ i + 1 }}.</b> {{ q.text }}</span><span class="badge bd-n">{{ kindLabel[q.kind] }}</span></div>
                }
              </section>
              @if (file()!.result; as result) {
                <section class="card" aria-labelledby="h-res">
                  <h2 class="h16" id="h-res">Le résultat de {{ first(e.candidateName) }}</h2>
                  <p class="c11 c-sec">Les notes et les avis de l’IA, car {{ first(e.candidateName) }} partage ses progrès avec vous. Jamais ses réponses.</p>
                  @for (r of result; track r.position) {
                    <div class="col" style="gap: 8px; padding: 12px 0; border-top: 1px solid var(--border-default)">
                      <div class="row between wrap"><b class="t13">{{ r.position }}. {{ r.text }}</b>
                        <span class="badge" [class]="r.answered ? 'bd-s' : 'bd-o'">{{ r.answered ? (r.score != null ? score(r.score) + ' / 5' : 'Répondu') : 'Pas encore' }}</span></div>
                      <nr-feedback [feedback]="r.feedback" />
                    </div>
                  }
                </section>
              } @else if (e.status === 'started' || e.status === 'done') {
                <div class="callout"><svg nrIcon="lock"></svg><span>{{ first(e.candidateName) }} ne partage pas ses progrès : vous ne voyez pas le résultat.</span></div>
              }
            }
          </div>
          <aside class="sc">
            @if (!draft()) {
              <section class="card" aria-labelledby="h-given">
                <h2 class="h16" id="h-given">Votre consigne</h2>
                <span class="c11 c-sec">{{ facts() }}@if (e.dueOn) { · avant le {{ day(e.dueOn) }} }</span>
                <p class="b13" [class.c-sec]="!e.instructions" style="white-space: pre-line">{{ e.instructions || 'Pas de consigne.' }}</p>
              </section>
            } @else {
            <section class="card" aria-labelledby="h-prev">
              <h2 class="h16" id="h-prev">Ce que {{ first(e.candidateName) }} verra</h2>
              <div class="prev">
                <span class="ov c-brand">Exercice de votre coach</span>
                <b class="h16">{{ title || e.title }}</b>
                <span class="c11 c-sec">{{ facts() }}@if (dueOn) { · avant le {{ day(dueOn) }} }</span>
                @if (instructions) { <p class="b12" style="white-space: pre-line">{{ instructions }}</p> }
                <div class="row" style="gap: 6px"><span class="btn btn-ghost btn-sm" aria-hidden="true">Refuser</span><span class="btn btn-primary btn-sm" aria-hidden="true">Commencer</span></div>
              </div>
              <span class="shr"><svg nrIcon="check" class="ok"></svg>Les questions s’ouvrent au début de l’exercice</span>
              <span class="shr"><svg nrIcon="lock" class="ok"></svg>Vos notes sur l’entreprise restent privées</span>
              <span class="shr"><svg nrIcon="check" class="ok"></svg>Un avis de l’IA sur chaque réponse</span>
            </section>
            <div class="callout"><svg nrIcon="shield"></svg><span class="b12">L’IA propose, vous décidez. Rien n’est envoyé sans vous.</span></div>
            }
          </aside>
        </div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class ProExercisePage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;

  protected readonly file = signal<ExerciseFile | null>(null);
  protected readonly questions = signal<ExerciseQuestion[]>([]);
  protected readonly picked = signal(new Set<Kind>(['behavioral', 'motivation', 'technical']));
  protected readonly error = signal('');
  protected readonly saveError = signal('');
  protected readonly suggestError = signal('');
  protected readonly busy = signal(false);
  protected readonly suggesting = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly status = EXERCISE_STATUS;
  protected readonly kinds = KINDS;
  protected readonly kindLabel = KIND_LABEL;
  protected readonly originLabel = ORIGIN_LABEL;
  protected readonly day = fmtDay;
  protected readonly score = score;
  protected readonly draft = computed(() => this.file()?.exercise.status === 'draft');
  protected title = '';
  protected instructions = '';
  protected companyNotes = '';
  protected language: 'fr' | 'en' | 'ar' = 'fr';
  protected think = 0;
  protected dueOn = '';
  protected requiresVideo = false;
  protected count = 5;

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const f = await this.api.get<ExerciseFile>(`/api/coach/pro/exercises/${this.id}`);
      const e = f.exercise;
      this.file.set(f);
      this.questions.set(e.questions ?? []);
      this.title = e.title;
      this.instructions = e.instructions ?? '';
      this.companyNotes = e.companyNotes ?? '';
      this.language = e.language;
      this.think = e.thinkSeconds;
      this.dueOn = e.dueOn ?? '';
      this.requiresVideo = e.requiresVideo;
    } catch (e) {
      this.error.set((e as ApiError).status === 404 ? 'Cet exercice n’existe pas.' : messageOf(e));
    }
  }

  protected first(name: string | null): string {
    return name?.split(' ')[0] || 'votre client';
  }

  protected facts(): string {
    const e = this.file()!.exercise;
    return this.draft()
      ? exerciseFacts({ questionCount: this.questions().length, thinkSeconds: this.think, requiresVideo: this.requiresVideo })
      : exerciseFacts(e);
  }

  protected toggleKind(k: Kind): void {
    const next = new Set(this.picked());
    if (!next.delete(k)) next.add(k);
    this.picked.set(next);
  }

  protected patch(i: number, change: Partial<ExerciseQuestion>): void {
    this.questions.update((list) => list.map((q, j) => (j === i ? { ...q, ...change } : q)));
  }

  protected move(i: number, step: number): void {
    this.questions.update((list) => {
      const next = [...list];
      [next[i], next[i + step]] = [next[i + step], next[i]];
      return next;
    });
  }

  protected removeQuestion(i: number): void {
    this.questions.update((list) => list.filter((_, j) => j !== i));
  }

  protected addOwn(): void {
    this.questions.update((list) => [...list, { kind: 'behavioral', text: '', expects: null, origin: 'own' }]);
  }

  protected async suggest(): Promise<void> {
    this.suggesting.set(true);
    this.suggestError.set('');
    try {
      const room = 12 - this.questions().length;
      const r = await this.api.post<{ questions: ExerciseQuestion[] }>(`/api/coach/pro/exercises/${this.id}/suggest`, {
        kinds: [...this.picked()], count: Math.min(this.count, room, 8), language: this.language,
        companyNotes: this.companyNotes.trim() || null, instructions: this.instructions.trim() || null,
      });
      this.questions.update((list) => [...list, ...r.questions].slice(0, 12));
    } catch (e) {
      this.suggestError.set(messageOf(e));
    } finally {
      this.suggesting.set(false);
    }
  }

  private body(): unknown {
    return {
      title: this.title.trim(), instructions: this.instructions.trim() || null, companyNotes: this.companyNotes.trim() || null,
      language: this.language, thinkSeconds: this.think, requiresVideo: this.requiresVideo, dueOn: this.dueOn || null,
      questions: this.questions().filter((q) => q.text.trim()).map((q) => ({ ...q, text: q.text.trim(), expects: q.expects?.trim() || null })),
    };
  }

  protected async save(quiet = false): Promise<boolean> {
    this.busy.set(true);
    this.saveError.set('');
    try {
      const e = await this.api.put<Exercise>(`/api/coach/pro/exercises/${this.id}`, this.body());
      this.file.update((f) => (f ? { ...f, exercise: e } : f));
      this.questions.set(e.questions ?? []);
      if (!quiet) this.toast.ok('Brouillon enregistré.');
      return true;
    } catch (e) {
      const fields = Object.values((e as ApiError).fields ?? {});
      this.saveError.set(fields.length ? fields.join(' ') : messageOf(e));
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  protected askSend(e: Exercise): void {
    this.ask.set({
      title: `Envoyer à ${this.first(e.candidateName)} ?`,
      text: `${this.first(e.candidateName)} le reçoit dans sa Salle d’entraînement, avec un message. Après l’envoi, l’exercice ne change plus.`,
      confirm: 'Envoyer',
      run: async () => {
        if (!(await this.save(true))) throw new Error(this.saveError());
        const sent = await this.api.post<Exercise>(`/api/coach/pro/exercises/${this.id}/send`);
        this.file.update((f) => (f ? { ...f, exercise: sent } : f));
        this.toast.ok('Exercice envoyé.');
      },
    });
  }

  protected askDelete(e: Exercise): void {
    this.ask.set({
      title: 'Supprimer cet exercice ?',
      text: `Le brouillon « ${e.title} » est supprimé.`,
      confirm: 'Supprimer',
      danger: true,
      run: async () => {
        await this.api.delete(`/api/coach/pro/exercises/${this.id}`);
        await this.router.navigateByUrl('/pro/exercices');
      },
    });
  }
}
