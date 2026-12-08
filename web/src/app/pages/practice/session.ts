import { Component, computed, effect, inject, input, OnDestroy, signal, untracked } from '@angular/core';
import { unlockSpeech, whisperLang } from '../../core/speech';
import { stopAllAudio } from '../../core/audio';
import { PracticeCall, SpokenAnswer } from './call';
import { Voice } from '../../core/voice';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { FeedbackView, KIND_LABEL, LANG_IN, MODE_LABEL, Question, Session, SpokenView, STYLE_LABEL, TranscriptView } from './common';
import { Recorded, Recorder } from './recorder';
import { NgTemplateOutlet } from '@angular/common';

/** S03 and M3: one question at a time, a written or spoken answer (audio, video), then the AI's feedback on its content. */
@Component({
  selector: 'nr-practice-session',
  imports: [FormsModule, NgTemplateOutlet, RouterLink, Icon, Confirm, FeedbackView, Voice, Recorder, SpokenView, TranscriptView, PracticeCall],
  styles: `.replay { width: 100%; max-width: 560px; border-radius: 12px; background: #0f1f19; } audio { width: 100%; max-width: 560px; }`,
  styleUrl: '../../../design/boards/S03-coach-session.css',
  template: `
    <main class="main">
      @if (loadError()) {
        <div class="callout danger" role="alert">{{ loadError() }} <a routerLink="/app/entrainement">Retour à mes séances</a></div>
      } @else if (!session()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let s = session()!;
        <div class="ph">
          <div class="hd"><a class="c11s" routerLink="/app/entrainement">← Mes séances</a>
            <h1 class="d28">{{ s.title }}</h1>
            <div class="row wrap" style="gap: 10px">
              <div class="seg" role="radiogroup" aria-label="Mode de réponse">
                @for (m of modes; track m.v) {
                  <button type="button" role="radio" [attr.aria-checked]="s.mode === m.v" [class.is-active]="s.mode === m.v" [disabled]="busy()" (click)="setMode(m.v)"><svg [nrIcon]="m.icon"></svg>{{ m.label }}</button>
                }
              </div>
              <span class="badge" [class.bd-a]="s.style === 'real'" [class.bd-n]="s.style !== 'real'">{{ styleLabel[s.style ?? 'guided'] }}</span>
              <span class="c11 c-sec">{{ langIn[s.language] }} · créée le {{ day(s.createdAt) }}</span>
              @if (s.mode !== 'video' && s.status === 'open') {
                <button class="btn btn-primary btn-sm" type="button" (click)="openCall()"><svg nrIcon="mic"></svg>Appel vocal</button>
              }</div></div>
          <div class="row wrap">
            @if (answeredCount() > 0) {
              <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="finish()">Terminer et voir le rapport</button>
            }
            <button class="btn btn-danger" type="button" (click)="remove()">Supprimer la séance</button>
          </div>
        </div>
        <div class="cols">
          <aside class="sc">
            <section class="card" aria-labelledby="h-questions">
              <div class="row between"><h2 class="h16" id="h-questions">Questions</h2><span class="c11m c-sec">{{ answeredCount() }} sur {{ s.planned }} répondues</span></div>
              <div class="prog" role="img" [attr.aria-label]="answeredCount() + ' réponses sur ' + s.planned"><span [style.width.%]="(answeredCount() / s.planned) * 100"></span></div>
              <div>
                @for (q of s.questions; track q.id; let i = $index) {
                  <button type="button" class="lrow q" [class.is-selected]="i === index()" [attr.aria-current]="i === index() ? 'true' : null" (click)="go(i)"
                          style="width: 100%; text-align: start; border-width: 0 0 1px; cursor: pointer">
                    <span class="qn" [class.done]="!!q.answer">{{ q.position }}</span>
                    <span class="grow col" style="gap: 2px"><b class="t13">{{ q.text }}</b><span class="c11 c-sec">{{ kindLabel[q.kind] }} · {{ status(q) }}</span></span>
                  </button>
                }
                @for (n of later(); track n) {
                  <div class="lrow q" aria-disabled="true"><span class="qn">{{ n }}</span>
                    <span class="grow col" style="gap: 2px"><span class="t13 c-sec">{{ writing() && n === s.questions.length + 1 ? "En préparation…" : "À venir" }}</span>
                      <span class="c11 c-sec">Écrite d’après vos réponses précédentes</span></span></div>
                }
              </div>
            </section>
            <div class="callout brand"><svg nrIcon="shield"></svg><span>L’avis porte sur vos réponses, jamais sur vos émotions ni sur votre apparence.</span></div>
          </aside>
          <div class="mc">
            @if (current(); as q) {
              <section class="card" [attr.aria-labelledby]="'h-q' + q.position">
                <div class="row between wrap"><span class="ov c-brand">Question {{ q.position }} sur {{ s.planned }}</span><span class="badge bd-a">{{ kindLabel[q.kind] }}</span></div>
                <h2 class="h18" [id]="'h-q' + q.position">{{ q.text }}</h2>
                @if (q.expects) {
                  <details class="hintbox"><summary class="t13 c-brand" style="cursor: pointer">Indice : ce que le recruteur attend</summary>
                    <p class="b13 c-sec" style="margin: 6px 0 0" dir="auto">{{ q.expects }}</p></details>
                } @else if (s.style === 'real' && s.status === 'open') {
                  <p class="c11 c-sec">Entretien réel : pas d’indice. Répondez comme devant le recruteur.</p>
                }
              </section>

              <section class="card" aria-labelledby="h-answer">
                <div class="card-h"><h2 class="h16" id="h-answer">Votre réponse</h2>
                  <span class="row" style="gap: 8px">
                    @if (q.metrics && q.takes) { <span class="badge bd-n">Prise {{ q.takes }}</span> }
                    @if (q.feedback) { <span class="badge bd-s"><span class="dot"></span>Avec avis</span> }
                    @else if (q.answer) { <span class="badge bd-n">Sans avis</span> }</span></div>
                @if (q.answer && !editing()) {
                  @if (q.metrics) {
                    @if (replays()[q.id]; as r) { <ng-container *ngTemplateOutlet="replay; context: { $implicit: r }" /> }
                    <nr-spoken [metrics]="q.metrics" />
                    <b class="t13">Transcription</b>
                    <nr-transcript [text]="q.answer" [fillers]="q.metrics.fillers" />
                    <span class="c11 c-sec">Transcription automatique, relue par vous. @if (!replays()[q.id]) { Le son n’est pas gardé : il n’est plus disponible. }</span>
                  } @else {
                    <p class="p13" style="white-space: pre-wrap">{{ q.answer }}</p>
                  }
                  <div class="row wrap">
                    <button class="btn btn-secondary btn-sm" type="button" (click)="redo(q)"><svg nrIcon="refresh"></svg>Refaire cette réponse</button>
                    <button class="btn btn-ghost btn-sm" type="button" (click)="clear(q)">Supprimer cette réponse</button>
                  </div>
                } @else if (countdown() > 0) {
                  <div class="callout brand" aria-live="polite"><svg nrIcon="timer"></svg><span>Réfléchissez : <b>{{ countdown() }} s</b>. La zone de réponse s’ouvre ensuite.</span>
                    <button class="btn btn-ghost btn-sm" type="button" (click)="stopCountdown()">Répondre maintenant</button></div>
                } @else if (s.mode !== 'text' && !pending()) {
                  <nr-recorder #rec [mode]="s.mode === 'video' ? 'video' : 'audio'" [lang]="s.language" [disabled]="busy()" (recorded)="took($event)" />
                  <ul class="c11 c-sec" style="margin: 0; padding-inline-start: 18px">
                    <li>Parlez comme au recruteur : la situation, ce que vous avez fait, le résultat.</li>
                    <li>Vous relisez la transcription avant de l’envoyer. Le son reste dans ce navigateur, pour la réécoute.</li>
                  </ul>
                  @if (q.answer) { <div><button class="btn btn-ghost btn-sm" type="button" (click)="editing.set(false)">Annuler</button></div> }
                } @else if (pending(); as p) {
                  <ng-container *ngTemplateOutlet="replay; context: { $implicit: { url: p.replay, kind: p.kind } }" />
                  <nr-spoken [metrics]="p.metrics" />
                  <form class="col" (ngSubmit)="send(q)">
                    <label class="field"><span class="lbl">Transcription : corrigez les mots mal reconnus</span>
                      <span class="input area"><textarea name="answer" rows="7" maxlength="6000" [(ngModel)]="draft" (ngModelChange)="keep($event)"></textarea></span></label>
                    <div class="row between wrap">
                      <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="retake()"><svg nrIcon="refresh"></svg>Refaire l’enregistrement</button>
                      <button class="btn btn-primary" type="submit" [disabled]="busy() || !draft.trim()">{{ busy() ? 'L’IA lit votre réponse…' : 'Envoyer ma réponse' }}</button>
                    </div>
                  </form>
                } @else {
                  <form class="col" (ngSubmit)="send(q)">
                    <label class="field"><span class="sr-only">Votre réponse</span>
                      <span class="input area"><textarea name="answer" rows="9" maxlength="6000" [(ngModel)]="draft" (ngModelChange)="keep($event)"
                        placeholder="Écrivez comme vous parleriez au recruteur. Pour une situation vécue : la situation, ce que vous avez fait, le résultat."></textarea></span>
                      <span class="hint">{{ words() }} mots · environ {{ minutes() }} à l’oral</span></label>
                    <div class="row wrap" style="gap: 8px"><nr-voice [lang]="voiceLang(s.language)" [disabled]="busy()" (text)="addVoice('draft', $event)" />
                      <span class="c11 c-sec">Parlez comme en entretien ; vous relisez le texte avant de l’envoyer.</span></div>
                    <div class="row between wrap">
                      @if (q.answer) { <button class="btn btn-ghost" type="button" (click)="editing.set(false)">Annuler</button> } @else { <span></span> }
                      <button class="btn btn-primary" type="submit" [disabled]="busy() || !draft.trim()">{{ busy() ? 'L’IA lit votre réponse…' : 'Envoyer ma réponse' }}</button>
                    </div>
                  </form>
                }
              </section>

              @if (q.answer && !editing() && s.style === 'real' && s.status === 'open') {
                <p class="callout brand" role="status"><svg nrIcon="sparkle"></svg><span>Entretien réel : l’avis sur chaque réponse arrive à la fin, dans le rapport détaillé.</span></p>
              } @else if (q.answer && !editing()) {
                <section class="card" aria-labelledby="h-feedback">
                  <div class="card-h"><span class="row"><span class="lg lg-g lg-s"><svg nrIcon="sparkle"></svg></span><h2 class="h16" id="h-feedback">Avis sur le contenu</h2></span>
                    <button class="btn btn-ghost btn-sm" type="button" [disabled]="reading()[q.id]" (click)="ask(q)">{{ reading()[q.id] ? "Un instant…" : "Redemander l’avis" }}</button></div>
                  @if (reading()[q.id]) {
                    <div class="loading" role="status"><span class="spin"></span>L’IA lit votre réponse… Vous pouvez passer à la question suivante, l’avis vous attend ici.</div>
                  } @else if (q.feedback) {
                    <nr-feedback [feedback]="q.feedback" />
                  } @else {
                    <div class="callout warn" role="status">{{ q.feedbackError || 'Pas encore d’avis sur cette réponse.' }}</div>
                  }
                </section>
              }

              <div class="row between wrap">
                <button class="btn btn-secondary" type="button" [disabled]="index() === 0" (click)="go(index() - 1)">← Question précédente</button>
                @if (index() < s.questions.length - 1 || s.questions.length < s.planned) {
                  <button class="btn btn-primary" type="button" [disabled]="preparing()" (click)="goNext()">{{ preparing() ? "Question suivante en préparation…" : "Question suivante →" }}</button>
                } @else {
                  <button class="btn btn-primary" type="button" [disabled]="busy() || answeredCount() === 0" (click)="finish()">Terminer et voir le rapport</button>
                }
              </div>
            }
          </div>
        </div>
      }
    </main>
    <ng-template #replay let-r>
      @if (r.kind === 'video') { <video class="replay" [src]="r.url" controls playsinline aria-label="Votre réponse filmée"></video> }
      @else { <audio [src]="r.url" controls aria-label="Votre réponse enregistrée"></audio> }
    </ng-template>
    @if (callOpen() && session(); as s) {
      <nr-practice-call [session]="s" [start0]="index()" [save]="spoken" [asked]="asked" (needNext)="prepareNext()" (moved)="go($event, false)" (closed)="closeCall()" (stopped)="callStopped()" />
    }
    <nr-confirm [(ask)]="confirm" />
  `,
})
export class PracticeSession implements OnDestroy {
  readonly id = input.required<string>();
  /** The question shown, from the address (?q=2): back and forward move between questions. */
  readonly q = input<string | undefined>(undefined);

  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  protected readonly styleLabel = STYLE_LABEL;
  protected readonly langIn = LANG_IN;
  protected readonly session = signal<Session | null>(null);
  protected readonly loadError = signal('');
  protected readonly index = signal(0);
  protected readonly busy = signal(false);
  protected readonly editing = signal(false);
  protected readonly countdown = signal(0);
  protected readonly confirm = signal<Ask | null>(null);
  /** The spoken answer just recorded, before it is sent. */
  protected readonly pending = signal<Recorded | null>(null);
  /** Replays of this visit, by question: object URLs of this browser, never uploaded. */
  protected readonly replays = signal<Record<string, { url: string; kind: 'audio' | 'video' }>>({});
  protected readonly modes = [
    { v: 'text' as const, label: 'Écrit', icon: 'pen' as const },
    { v: 'audio' as const, label: 'Audio', icon: 'mic' as const },
    { v: 'video' as const, label: 'Vidéo', icon: 'video' as const },
  ];
  protected draft = '';
  protected addVoice(prop: 'answer' | 'draft' | 'body', text: string): void {
    const self = this as unknown as Record<string, string>;
    self[prop] = self[prop].trim() ? `${self[prop].trim()} ${text}` : text;
    if (prop === 'draft') this.keep(this.draft);
  }

  private timer: ReturnType<typeof setInterval> | null = null;

  protected readonly kindLabel = KIND_LABEL;
  protected readonly modeLabel = MODE_LABEL;
  protected readonly day = fmtDay;
  protected readonly current = computed(() => this.session()?.questions[this.index()] ?? null);
  /** Numbers of the questions not written yet. */
  protected readonly later = computed(() => {
    const s = this.session();
    return s ? Array.from({ length: Math.max(0, s.planned - s.questions.length) }, (_, k) => s.questions.length + k + 1) : [];
  });
  protected readonly answeredCount = computed(() => this.session()?.questions.filter((q) => !!q.answer).length ?? 0);

  constructor() {
    queueMicrotask(() => void this.load());
    // Back and forward in the browser: the question of the address.
    effect(() => {
      const n = Number(this.q()) - 1;
      untracked(() => {
        if (this.session() && n >= 0 && n !== this.index()) this.go(n, false);
      });
    });
  }

  ngOnDestroy(): void {
    stopAllAudio();
    this.stopCountdown();
    Object.values(this.replays()).forEach((r) => URL.revokeObjectURL(r.url));
    const p = this.pending();
    if (p) URL.revokeObjectURL(p.replay);
  }

  protected took(r: Recorded): void {
    this.pending.set(r);
    this.draft = r.text;
  }

  /** The voice call (default for an audio session): full screen, like a phone call. */
  protected readonly callOpen = signal(false);
  protected voiceLang = whisperLang;
  /** Spoken answers being saved: the report waits for them. */
  private readonly spokenSaves = new Set<Promise<void>>();

  protected openCall(): void {
    unlockSpeech();
    if (this.session()?.mode === 'text') void this.setMode('audio');
    this.stopCountdown();
    this.callOpen.set(true);
  }

  /** The call closed for writing: the page shows the question the call was on. */
  protected closeCall(): void {
    this.callOpen.set(false);
  }

  /**
   * An answer of the call: saved at once (no AI wait), then the next question is written from it and its
   * corrections are prepared for the report, in the background.
   */
  protected readonly spoken = (a: SpokenAnswer): Promise<void> => {
    const save = (async () => {
      try {
        const updated = await this.api.put<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${a.question.id}/answer`,
          { answer: a.text, metrics: a.metrics, withFeedback: false, more: a.more });
        this.replace(updated);
        this.forget(a.question.id);
        // A longer version of an answer already given: its next question is there.
        if (a.next && this.session()?.questions.at(-1)?.id === a.question.id) void this.prepareNext();
        void this.ask(updated, false);
      } catch (e) {
        this.toast.error(messageOf(e));
      }
    })();
    this.spokenSaves.add(save);
    void save.finally(() => this.spokenSaves.delete(save));
    return save;
  };

  /** The question the voice of the call has just asked is now the next one of the session. */
  protected readonly asked = async (text: string): Promise<void> => {
    for (let attempt = 0; attempt < 3; attempt++) {
      try {
        return this.grow(await this.api.post<Session>(`/api/coach/practice/sessions/${this.id()}/next`, { text }));
      } catch (e) {
        if (attempt === 2) this.toast.error(messageOf(e));
        else await new Promise((r) => setTimeout(r, 600));
      }
    }
  };

  /** New questions came; the ones there keep what is being done with them. */
  private grow(v: Session): void {
    this.session.update((old) => (old ? { ...old, planned: v.planned, questions: v.questions.map((q) => old.questions.find((o) => o.id === q.id) ?? q) } : old));
  }

  /** « Arrêter » in the call: every answer saved, then the report. */
  protected async callStopped(): Promise<void> {
    await Promise.allSettled([...this.spokenSaves]);
    this.callOpen.set(false);
    if (this.answeredCount() > 0) await this.finish();
  }

  protected retake(): void {
    const p = this.pending();
    if (p) URL.revokeObjectURL(p.replay);
    this.pending.set(null);
    this.draft = '';
  }

  protected async setMode(mode: 'text' | 'audio' | 'video'): Promise<void> {
    if (this.session()?.mode === mode) return;
    this.busy.set(true);
    try {
      const s = await this.api.put<Session>(`/api/coach/practice/sessions/${this.id()}/mode`, { mode });
      this.session.update((old) => (old ? { ...old, mode: s.mode } : old));
      this.retake();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  private async load(): Promise<void> {
    try {
      const s = await this.api.get<Session>(`/api/coach/practice/sessions/${this.id()}`);
      this.session.set(s);
      const asked = Number(this.q()) - 1;
      const next = s.questions.findIndex((q) => !q.answer);
      this.go(asked >= 0 && asked < s.questions.length ? asked : next >= 0 ? next : 0, false);
      // Voice by default: an open audio session with questions left starts as a call.
      if (s.mode === 'audio' && s.status === 'open' && next >= 0) this.callOpen.set(true);
      // One question ahead, in writing; a call asks for its own.
      if (!this.callOpen() && s.questions.every((q, i) => q.answer || i === s.questions.length - 1)) void this.prepareNext();
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  protected status(q: Question): string {
    if (!q.answer) return this.drafts()[q.id] ? 'brouillon gardé' : 'pas encore de réponse';
    if (this.reading()[q.id]) return 'avis en cours';
    return q.feedback ? 'répondue, avec avis' : 'répondue, sans avis';
  }

  protected words(): number {
    return this.draft.trim() ? this.draft.trim().split(/\s+/).length : 0;
  }

  /** At about 130 words a minute, as people speak in an interview. */
  protected minutes(): string {
    const seconds = Math.round((this.words() / 130) * 60);
    return seconds < 60 ? `${seconds} s` : `${Math.floor(seconds / 60)} min ${String(seconds % 60).padStart(2, '0')} s`;
  }

  /**
   * Shows question i and puts its number in the address (?q=), so that the browser's back and forward
   * buttons move between questions. The answers stay on the server; an unsent draft stays in this tab.
   */
  protected go(i: number, push = true): void {
    const s = this.session();
    if (!s || i < 0 || i >= s.questions.length) return;
    this.index.set(i);
    this.editing.set(false);
    this.retake();
    const q = s.questions[i];
    this.draft = q.answer ?? this.drafts()[q.id] ?? '';
    this.stopCountdown();
    if (!q.answer && !this.draft && s.thinkSeconds > 0 && !this.callOpen()) this.startCountdown(s.thinkSeconds);
    // An answer left without feedback (page closed during the reading): the feedback is asked again, once.
    if (q.answer && !q.feedback && !q.feedbackError) void this.ask(q, false, this.session()?.style === 'real');
    if (String(i + 1) !== this.q()) {
      void this.router.navigate([], { queryParams: { q: i + 1 }, queryParamsHandling: 'merge', replaceUrl: !push });
    }
  }

  /** Asks the server to write the next question while the candidate answers (one call at a time). */
  protected readonly preparing = signal(false);
  private nextCall: Promise<void> | null = null;
  protected readonly writing = signal(false);
  protected prepareNext(): Promise<void> {
    const s = this.session();
    if (!s || s.questions.length >= s.planned) return Promise.resolve();
    if (this.nextCall) return this.nextCall;
    this.writing.set(true);
    this.nextCall = this.api.post<Session>(`/api/coach/practice/sessions/${this.id()}/next`)
      .then((v) => this.grow(v))
      .catch((e) => this.toast.error(messageOf(e)))
      .finally(() => {
        this.nextCall = null;
        this.writing.set(false);
      });
    return this.nextCall;
  }

  protected async goNext(): Promise<void> {
    if (this.index() >= (this.session()?.questions.length ?? 0) - 1) {
      this.preparing.set(true);
      await this.prepareNext();
      this.preparing.set(false);
    }
    if (this.index() < (this.session()?.questions.length ?? 0) - 1) this.go(this.index() + 1);
  }

  protected redo(q: Question): void {
    this.retake();
    this.draft = this.session()?.mode === 'text' ? q.answer ?? '' : '';
    this.editing.set(true);
  }

  private startCountdown(seconds: number): void {
    this.countdown.set(seconds);
    this.timer = setInterval(() => {
      this.countdown.update((v) => v - 1);
      if (this.countdown() <= 0) this.stopCountdown();
    }, 1000);
  }

  protected stopCountdown(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.countdown.set(0);
  }

  private replace(q: Question): void {
    this.session.update((s) => (s ? { ...s, questions: s.questions.map((x) => (x.id === q.id ? q : x)) } : s));
  }

  /**
   * Saves the answer at once (no AI wait), then the feedback and the next question are written at the
   * same time, in the background: the candidate can read on or go to the next question meanwhile.
   * Resolves when the feedback is there (mode appel reads its first tip aloud).
   */
  protected async send(q: Question): Promise<void> {
    this.busy.set(true);
    let saved = false;
    try {
      const p = this.pending();
      const updated = await this.api.put<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/answer`,
        { answer: this.draft.trim(), metrics: p?.metrics ?? null, withFeedback: false });
      this.replace(updated);
      this.editing.set(false);
      this.forget(q.id);
      saved = true;
      if (p) {
        const old = this.replays()[q.id];
        if (old) URL.revokeObjectURL(old.url);
        this.replays.update((r) => ({ ...r, [q.id]: { url: p.replay, kind: p.kind } }));
        this.pending.set(null);
      }
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
    if (saved) {
      void this.prepareNext();
      // A real interview goes on at once: the AI reads the answer meanwhile, the candidate sees it in the report.
      if (this.session()?.style === 'real') void this.ask(q, true, true);
      else await this.ask(q, true);
    }
  }

  /** Questions whose feedback the AI is writing now. */
  protected readonly reading = signal<Record<string, boolean>>({});

  /** again: a new feedback even if there is one; otherwise the one there (or one written now). */
  protected async ask(q: Question, again = true, quiet = false): Promise<void> {
    if (this.reading()[q.id]) return;
    if (quiet) {
      try {
        await this.api.post<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/feedback?again=${again}`);
      } catch {
        // Read again at the end, when the report is made.
      }
      return;
    }
    this.reading.update((r) => ({ ...r, [q.id]: true }));
    try {
      const updated = await this.api.post<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/feedback?again=${again}`);
      this.replace(updated);
      if (updated.feedbackError && this.current()?.id === q.id) this.toast.error(updated.feedbackError);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.reading.update((r) => ({ ...r, [q.id]: false }));
    }
  }

  // ---------------------------------------------------------------- drafts kept per question (this tab only)

  private drafts(): Record<string, string> {
    try {
      return JSON.parse(sessionStorage.getItem(`nr-drafts-${this.id()}`) ?? '{}') as Record<string, string>;
    } catch {
      return {};
    }
  }

  private writeDrafts(d: Record<string, string>): void {
    try {
      sessionStorage.setItem(`nr-drafts-${this.id()}`, JSON.stringify(d));
    } catch {
      // Private mode or full storage: the draft only lives in the page.
    }
  }

  /** Keeps what is being written, so that going back and forth never loses it. */
  protected keep(text: string): void {
    const q = this.current();
    if (!q || this.pending()) return;
    const d = this.drafts();
    if (text.trim()) d[q.id] = text;
    else delete d[q.id];
    this.writeDrafts(d);
  }

  private forget(questionId: string): void {
    const d = this.drafts();
    delete d[questionId];
    this.writeDrafts(d);
  }

  protected clear(q: Question): void {
    this.confirm.set({
      title: 'Supprimer cette réponse ?', text: 'La réponse et son avis sont effacés. La question reste.', confirm: 'Supprimer', danger: true,
      run: async () => {
        this.replace(await this.api.delete<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/answer`));
        this.draft = '';
      },
    });
  }

  protected remove(): void {
    this.confirm.set({
      title: 'Supprimer la séance ?', text: 'Les questions, vos réponses et les avis sont effacés pour de bon.', confirm: 'Supprimer', danger: true,
      run: async () => {
        await this.api.delete(`/api/coach/practice/sessions/${this.id()}`);
        this.toast.ok('Séance supprimée.');
        await this.router.navigate(['/app/entrainement']);
      },
    });
  }

  protected async finish(): Promise<void> {
    this.busy.set(true);
    this.toast.ok('Le rapport se prépare : l’IA relit vos réponses…');
    try {
      await this.api.post(`/api/coach/practice/sessions/${this.id()}/finish`);
      await this.router.navigate(['/app/entrainement/seances', this.id(), 'rapport']);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
