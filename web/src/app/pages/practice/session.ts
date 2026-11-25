import { Component, computed, inject, input, OnDestroy, signal, viewChild } from '@angular/core';
import { canSpeak, hush, speak, SpeechLang, whisperLang } from '../../core/speech';
import { Voice } from '../../core/voice';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { FeedbackView, KIND_LABEL, MODE_LABEL, Question, Session, SpokenView, TranscriptView } from './common';
import { Recorded, Recorder } from './recorder';
import { NgTemplateOutlet } from '@angular/common';

/** S03 and M3: one question at a time, a written or spoken answer (audio, video), then the AI's feedback on its content. */
@Component({
  selector: 'nr-practice-session',
  imports: [FormsModule, NgTemplateOutlet, RouterLink, Icon, Confirm, FeedbackView, Voice, Recorder, SpokenView, TranscriptView],
  styles: `.replay { width: 100%; max-width: 560px; border-radius: 12px; background: #0f1f19; } audio { width: 100%; max-width: 560px; }`,
  styleUrl: '../../../design/boards/S03-coach-session.css',
  template: `
    <main class="main">
      @if (loadError()) {
        <div class="callout danger" role="alert">{{ loadError() }} <a routerLink="/app/entrainement">Retour à mes séances</a></div>
      } @else if (!session()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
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
              <span class="c11 c-sec">{{ s.language === 'en' ? 'en anglais' : s.language === 'tn' ? 'en derja' : 'en français' }} · créée le {{ day(s.createdAt) }}</span>
              @if (s.mode !== 'text' && speechOk) {
                <label class="check" style="gap: 8px"><input type="checkbox" [checked]="call()" (change)="toggleCall()" />
                  <span class="b13"><b>Mode appel</b> · l’IA lit la question, le micro s’ouvre seul</span></label>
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
              <div class="row between"><h2 class="h16" id="h-questions">Questions</h2><span class="c11m c-sec">{{ answeredCount() }} sur {{ s.questions.length }} répondues</span></div>
              <div>
                @for (q of s.questions; track q.id; let i = $index) {
                  <button type="button" class="lrow q" [class.is-selected]="i === index()" [attr.aria-current]="i === index() ? 'true' : null" (click)="go(i)"
                          style="width: 100%; text-align: left; background: none; border: 0; cursor: pointer">
                    <span class="qn" [class.done]="!!q.answer">{{ q.position }}</span>
                    <span class="grow col" style="gap: 2px"><b class="t13">{{ q.text }}</b><span class="c11 c-sec">{{ kindLabel[q.kind] }} · {{ status(q) }}</span></span>
                  </button>
                }
              </div>
            </section>
            <div class="callout brand"><svg nrIcon="shield"></svg><span>L’avis porte sur vos réponses, jamais sur vos émotions ni sur votre apparence.</span></div>
          </aside>
          <div class="mc">
            @if (current(); as q) {
              <section class="card" [attr.aria-labelledby]="'h-q' + q.position">
                <div class="row between wrap"><span class="ov c-brand">Question {{ q.position }} sur {{ s.questions.length }}</span><span class="badge bd-a">{{ kindLabel[q.kind] }}</span></div>
                <h2 class="h18" [id]="'h-q' + q.position">{{ q.text }}</h2>
                @if (q.expects) { <p class="b13 c-sec">{{ q.expects }}</p> }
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
                    <span class="c11 c-sec">Transcription automatique, relue par vous. @if (!replays()[q.id]) { Le son n’est pas gardé : il n’est plus disponible. }</span>
                  } @else {
                    <p class="p13" style="white-space: pre-wrap">{{ q.answer }}</p>
                  }
                  <div class="row wrap">
                    <button class="btn btn-secondary btn-sm" type="button" (click)="redo(q)"><svg nrIcon="refresh"></svg>Refaire cette réponse</button>
                    <button class="btn btn-ghost btn-sm" type="button" (click)="clear(q)">Supprimer cette réponse</button>
                  </div>
                } @else if (countdown() > 0) {
                  <div class="callout brand" aria-live="polite"><svg nrIcon="timer"></svg><span>Réfléchissez : <b>{{ countdown() }} s</b>. La zone de réponse s’ouvre ensuite.</span>
                    <button class="btn btn-ghost btn-sm" type="button" (click)="stopCountdown()">Répondre maintenant</button></div>
                } @else if (s.mode !== 'text' && !pending()) {
                  @if (call()) {
                    <div class="callout brand" aria-live="polite"><svg [nrIcon]="calling() === 'speaking' ? 'sparkle' : 'mic'"></svg>
                      <span>{{ calling() === 'speaking' ? 'L’IA lit la question…' : 'À vous : parlez, l’enregistrement s’arrête après un silence de 3 secondes.' }}</span>
                      @if (calling() === 'speaking') { <button class="btn btn-ghost btn-sm" type="button" (click)="skipSpeech()">Passer</button> }</div>
                  }
                  <nr-recorder #rec [mode]="s.mode === 'video' ? 'video' : 'audio'" [lang]="s.language" [auto]="call()" [disabled]="busy() || calling() === 'speaking'" (recorded)="took($event)" />
                  <ul class="c11 c-sec" style="margin: 0; padding-left: 18px">
                    <li>Parlez comme au recruteur : la situation, ce que vous avez fait, le résultat.</li>
                    <li>Vous relisez la transcription avant de l’envoyer. Le son reste dans ce navigateur, pour la réécoute.</li>
                  </ul>
                  @if (q.answer) { <div><button class="btn btn-ghost btn-sm" type="button" (click)="editing.set(false)">Annuler</button></div> }
                } @else if (pending(); as p) {
                  <ng-container *ngTemplateOutlet="replay; context: { $implicit: { url: p.replay, kind: p.kind } }" />
                  <nr-spoken [metrics]="p.metrics" />
                  <form class="col" (ngSubmit)="send(q)">
                    <label class="field"><span class="lbl">Transcription : corrigez les mots mal reconnus</span>
                      <span class="input area"><textarea name="answer" rows="7" maxlength="6000" [(ngModel)]="draft"></textarea></span></label>
                    <div class="row between wrap">
                      <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="retake()"><svg nrIcon="refresh"></svg>Refaire l’enregistrement</button>
                      <button class="btn btn-primary" type="submit" [disabled]="busy() || !draft.trim()">{{ busy() ? 'L’IA lit votre réponse…' : 'Envoyer ma réponse' }}</button>
                    </div>
                  </form>
                } @else {
                  <form class="col" (ngSubmit)="send(q)">
                    <label class="field"><span class="sr-only">Votre réponse</span>
                      <span class="input area"><textarea name="answer" rows="9" maxlength="6000" [(ngModel)]="draft"
                        placeholder="Écrivez comme vous parleriez au recruteur. Pour une situation vécue : la situation, ce que vous avez fait, le résultat."></textarea></span>
                      <span class="hint">{{ words() }} mots · environ {{ minutes() }} à l’oral</span></label>
                    <div class="row wrap" style="gap: 8px"><nr-voice [lang]="voiceLang(s.language)" [disabled]="busy()" (text)="addVoice('draft', $event)" />
                      <span class="c11 c-sec">Parlez comme en entretien ; vous relisez le texte avant de l’envoyer.</span></div>
                    <div class="row between wrap">
                      @if (q.answer) { <button class="btn btn-ghost" type="button" (click)="editing.set(false)">Annuler</button> } @else { <span></span> }
                      <button class="btn btn-primary" type="submit" [disabled]="busy() || !draft.trim()">{{ busy() ? 'L’IA lit votre réponse…' : 'Envoyer ma réponse' }}</button>
                    </div>
                  </form>
                }
              </section>

              @if (q.answer && !editing()) {
                <section class="card" aria-labelledby="h-feedback">
                  <div class="card-h"><span class="row"><span class="lg lg-g lg-s"><svg nrIcon="sparkle"></svg></span><h2 class="h16" id="h-feedback">Avis sur le contenu</h2></span>
                    <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="ask(q)">{{ busy() ? 'Un instant…' : 'Redemander l’avis' }}</button></div>
                  @if (q.feedback) {
                    <nr-feedback [feedback]="q.feedback" />
                  } @else {
                    <div class="callout warn" role="status">{{ q.feedbackError || 'Pas encore d’avis sur cette réponse.' }}</div>
                  }
                </section>
              }

              <div class="row between wrap">
                <button class="btn btn-secondary" type="button" [disabled]="index() === 0" (click)="go(index() - 1)">← Question précédente</button>
                @if (index() < s.questions.length - 1) {
                  <button class="btn btn-primary" type="button" (click)="go(index() + 1)">Question suivante →</button>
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
    <nr-confirm [(ask)]="confirm" />
  `,
})
export class PracticeSession implements OnDestroy {
  readonly id = input.required<string>();

  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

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
  }

  private timer: ReturnType<typeof setInterval> | null = null;

  protected readonly kindLabel = KIND_LABEL;
  protected readonly modeLabel = MODE_LABEL;
  protected readonly day = fmtDay;
  protected readonly current = computed(() => this.session()?.questions[this.index()] ?? null);
  protected readonly answeredCount = computed(() => this.session()?.questions.filter((q) => !!q.answer).length ?? 0);

  constructor() {
    queueMicrotask(() => void this.load());
  }

  ngOnDestroy(): void {
    this.endCall();
    this.stopCountdown();
    Object.values(this.replays()).forEach((r) => URL.revokeObjectURL(r.url));
    const p = this.pending();
    if (p) URL.revokeObjectURL(p.replay);
  }

  protected took(r: Recorded): void {
    this.pending.set(r);
    this.draft = r.text;
    // Mode appel: no review step, the answer goes at once, like in a real call.
    const q = this.current();
    if (this.call() && q) void this.send(q).then(() => this.afterCallAnswer());
  }

  /** « Mode appel »: the browser's voice reads each question, then the microphone opens by itself. */
  protected readonly speechOk = canSpeak();
  protected readonly call = signal(false);
  protected readonly calling = signal<'idle' | 'speaking' | 'listening'>('idle');
  private readonly rec = viewChild<Recorder>('rec');
  private callRun = 0;
  protected voiceLang = whisperLang;

  private lang(): SpeechLang {
    const l = this.session()?.language;
    return l === 'en' || l === 'tn' ? l : 'fr';
  }

  protected toggleCall(): void {
    this.call.update((v) => !v);
    if (this.call()) void this.askAloud();
    else this.endCall();
  }

  protected skipSpeech(): void {
    hush();
  }

  private endCall(): void {
    this.callRun++;
    hush();
    this.calling.set('idle');
  }

  /** Reads the current question aloud, then starts the recording. */
  private async askAloud(): Promise<void> {
    const q = this.current();
    if (!this.call() || !q || q.answer) return;
    const run = ++this.callRun;
    this.stopCountdown();
    this.calling.set('speaking');
    await speak(q.text, this.lang());
    if (run !== this.callRun || !this.call()) return;
    this.calling.set('listening');
    // The recorder is drawn once « speaking » is over.
    setTimeout(() => void this.rec()?.begin(), 50);
  }

  /** After an answer in mode appel: one tip aloud, then the next question, or the end. */
  private async afterCallAnswer(): Promise<void> {
    const run = this.callRun;
    const q = this.current();
    const s = this.session();
    if (!this.call() || !q || !s) return;
    const lang = this.lang();
    const tip = q.feedback?.improve?.[0] ?? q.feedback?.strengths?.[0] ?? '';
    const next = s.questions.findIndex((x, i) => i > this.index() && !x.answer);
    const after = next >= 0 ? s.questions.findIndex((x) => !x.answer) : -1;
    const bridge = lang === 'tn' ? (next >= 0 ? 'باهي. السؤال الجاي.' : 'يعطيك الصحة، كمّلنا.')
      : lang === 'en' ? (next >= 0 ? 'Thank you. Next question.' : 'Thank you, that was the last one.')
      : next >= 0 ? 'Merci. Question suivante.' : 'Merci, c’était la dernière question.';
    this.calling.set('speaking');
    await speak(tip ? `${tip} ${bridge}` : bridge, lang);
    if (run !== this.callRun || !this.call()) return;
    const target = next >= 0 ? next : after;
    if (target >= 0) {
      this.go(target);
      void this.askAloud();
    } else {
      this.endCall();
      this.call.set(false);
    }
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
      const next = s.questions.findIndex((q) => !q.answer);
      this.go(next >= 0 ? next : 0);
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  protected status(q: Question): string {
    if (!q.answer) return 'pas encore de réponse';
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

  protected go(i: number): void {
    this.index.set(i);
    this.editing.set(false);
    this.retake();
    const q = this.session()?.questions[i];
    this.draft = q?.answer ?? '';
    this.stopCountdown();
    if (q && !q.answer && (this.session()?.thinkSeconds ?? 0) > 0) this.startCountdown(this.session()!.thinkSeconds);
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

  protected async send(q: Question): Promise<void> {
    this.busy.set(true);
    try {
      const p = this.pending();
      const updated = await this.api.put<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/answer`,
        { answer: this.draft.trim(), metrics: p?.metrics ?? null });
      this.replace(updated);
      this.editing.set(false);
      if (p) {
        const old = this.replays()[q.id];
        if (old) URL.revokeObjectURL(old.url);
        this.replays.update((r) => ({ ...r, [q.id]: { url: p.replay, kind: p.kind } }));
        this.pending.set(null);
      }
      if (updated.feedbackError) this.toast.error(updated.feedbackError);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async ask(q: Question): Promise<void> {
    this.busy.set(true);
    try {
      const updated = await this.api.post<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/feedback`);
      this.replace(updated);
      if (updated.feedbackError) this.toast.error(updated.feedbackError);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected clear(q: Question): void {
    this.confirm.set({
      title: 'Supprimer cette réponse ?', text: 'La réponse et son avis sont effacés. La question reste.', confirm: 'Supprimer', danger: true,
      run: async () => {
        this.replace(await this.api.delete<Question>(`/api/coach/practice/sessions/${this.id()}/questions/${q.id}/answer`));
        this.draft = '';
      },
    });
  }

  protected remove(): void {
    this.confirm.set({
      title: 'Supprimer la séance ?', text: 'Les questions, vos réponses et les avis sont effacés pour de bon.', confirm: 'Supprimer', danger: true,
      run: async () => {
        await this.api.delete(`/api/coach/practice/sessions/${this.id()}`);
        this.toast.ok('Séance supprimée.');
        await this.router.navigate(['/app/entrainement']);
      },
    });
  }

  protected async finish(): Promise<void> {
    this.busy.set(true);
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
