import { Component, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CRITERIA, CRITERION_LABEL, FeedbackView, fmtSeconds, SpokenView, TranscriptView, KIND_LABEL, LANG_IN, mean, PracticeTabs, Question, score, Session, STYLE_LABEL } from './common';

/**
 * S15: the report of a session: the means, then each question with the answer, its correction and another
 * possible answer. The corrections of the last answers are still being written when a call ends: they come
 * in here one by one, then the means are counted again.
 */
@Component({
  selector: 'nr-practice-report',
  imports: [RouterLink, Icon, PracticeTabs, FeedbackView, SpokenView, TranscriptView],
  template: `
    <main class="main">
      <nr-practice-tabs />
      @if (loadError()) {
        <div class="callout danger" role="alert">{{ loadError() }}</div>
      } @else if (!session()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let s = session()!;
        <div class="ph">
          <div class="hd"><h1 class="d28">Rapport de séance</h1>
            <p class="b13 c-sec">{{ s.title }} · {{ answered() }} réponse{{ answered() > 1 ? 's' : '' }} {{ how[s.mode] }} {{ langIn[s.language] }} · {{ styleLabel[s.style ?? 'guided'] }} · {{ day(s.createdAt) }}</p></div>
          <div class="row wrap">
            <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="retry()"><svg nrIcon="rotate"></svg>Refaire cette séance</button>
            <a class="btn btn-primary" routerLink="/app/entrainement"><svg nrIcon="plus"></svg>Nouvelle séance</a>
          </div>
        </div>
        <div class="grid4">
          <div class="metric"><span class="c11 c-sec">Avis moyen</span><b class="d28">{{ score(s.summary?.score) }}<span class="b13 c-sec"> / 5</span></b><span class="c11 c-sec">Sur {{ answered() }} réponse{{ answered() > 1 ? 's' : '' }}</span></div>
          @for (c of criteria; track c) {
            <div class="metric"><span class="c11 c-sec">{{ criterionLabel[c] }}</span><b class="d28">{{ score(s.summary?.scores?.[c]) }}<span class="b13 c-sec"> / 5</span></b></div>
          }
        </div>
        @if (s.summary?.report; as r) {
          <section class="card rp" aria-labelledby="h-report" dir="auto">
            <h2 class="h16" id="h-report">Le rapport du recruteur</h2>
            <p class="p13" style="margin: 0">{{ r.verdict }}</p>
            <div class="grid2" style="gap: 16px">
              <div class="col" style="gap: 6px"><b class="t13">Vos points forts</b>
                @for (x of r.strengths; track $index) { <span class="li"><svg nrIcon="check"></svg>{{ x }}</span> }</div>
              <div class="col" style="gap: 6px"><b class="t13">À travailler</b>
                @for (x of r.improve; track $index) { <span class="li"><svg nrIcon="arrow-right"></svg>{{ x }}</span> }</div>
            </div>
            @if (r.recruiter) { <p class="callout brand" style="margin: 0"><span><b>Ce que le recruteur attendait :</b> {{ r.recruiter }}</span></p> }
            @if (r.next.length) {
              <div class="col" style="gap: 6px"><b class="t13">Vos prochains entraînements</b>
                @for (x of r.next; track $index) { <span class="li"><svg nrIcon="play"></svg>{{ x }}</span> }</div>
            }
          </section>
        } @else if (s.status === 'done' && answered() > 0 && anyReading()) {
          <div class="loading" role="status"><span class="spin"></span>Le rapport détaillé se prépare…</div>
        }
        @if (s.summary?.spoken; as sp) {
          <section class="card" aria-labelledby="h-oral">
            <h2 class="h16" id="h-oral">À l’oral</h2>
            <div class="grid3" style="gap: 12px">
              <div class="metric"><span class="c11 c-sec">Débit moyen</span><b class="d28">{{ sp.wpm ?? '—' }}<span class="b13 c-sec"> mots/min</span></b><span class="c11 c-sec">repère : 110 à 170</span></div>
              <div class="metric"><span class="c11 c-sec">Mots de remplissage</span><b class="d28">{{ sp.fillers }}</b><span class="c11 c-sec">{{ fillerWords(sp.fillerWords) || 'aucun' }}</span></div>
              <div class="metric"><span class="c11 c-sec">Silences de 3 s ou plus</span><b class="d28">{{ sp.pauses }}</b><span class="c11 c-sec">sur {{ sp.answers }} réponse{{ sp.answers > 1 ? 's' : '' }}</span></div>
              @if (sp.seconds) { <div class="metric"><span class="c11 c-sec">Votre temps de parole</span><b class="d28">{{ time(sp.seconds) }}</b><span class="c11 c-sec">repère : 1 à 2 min par réponse</span></div> }
              @if (sp.aiSeconds) { <div class="metric"><span class="c11 c-sec">Temps de parole de l’IA</span><b class="d28">{{ time(sp.aiSeconds) }}</b><span class="c11 c-sec">questions comprises</span></div> }
              @if (sp.aiDelay) { <div class="metric"><span class="c11 c-sec">L’IA vous répond en</span><b class="d28">{{ score(sp.aiDelay) }}<span class="b13 c-sec"> s</span></b><span class="c11 c-sec">après votre dernier mot</span></div> }
            </div>
            <p class="c11 c-sec">Ces chiffres comptent des mots, des secondes et des silences, rien d’autre.</p>
          </section>
        }
        <div class="cols">
          <div class="mc">
            @for (q of s.questions; track q.id) {
              <section class="card" [attr.aria-label]="'Question ' + q.position">
                <div class="row between wrap"><span class="ov c-brand">Question {{ q.position }} · {{ kindLabel[q.kind] }}</span>
                  @if (q.feedback) { <span class="badge bd-s">{{ score(mean(q.feedback)) }} / 5</span> } @else if (!q.answer) { <span class="badge bd-n">Pas de réponse</span> }</div>
                <h2 class="h16">{{ q.text }}</h2>
                @if (q.answer) {
                  @if (q.metrics) { <nr-transcript [text]="q.answer" [fillers]="q.metrics.fillers" /> }
                  @else { <p class="p13 c-sec" style="white-space: pre-wrap">{{ q.answer }}</p> }
                  @if (q.feedback && !reading()[q.id]) {
                    <nr-feedback [feedback]="q.feedback" />
                    @if (!q.feedback.better) { <div><button class="btn btn-secondary btn-sm" type="button" (click)="correct(q, true)">Voir la réponse corrigée</button></div> }
                  } @else if (reading()[q.id]) { <div class="loading" role="status"><span class="spin"></span>L’IA corrige cette réponse…</div> }
                  @else { <div class="callout warn">L’IA n’a pas pu corriger cette réponse. <button class="btn btn-secondary btn-sm" type="button" (click)="correct(q)">Réessayer</button></div> }
                  @if (q.metrics) { <nr-spoken [metrics]="q.metrics" /> }
                }
              </section>
            }
          </div>
          <aside class="sc">
            <section class="card" aria-label="Comment lire ce rapport">
              <h2 class="h16">Comment lire ce rapport</h2>
              <p class="p12"><b>Répond à la question :</b> la réponse dit-elle ce qu’on vous demande ?</p>
              <p class="p12"><b>Structure :</b> la situation, ce que vous avez fait, le résultat, dans cet ordre.</p>
              <p class="p12"><b>Exemples concrets :</b> des faits et des chiffres plutôt que des qualités.</p>
              <p class="c11 c-sec">Ce rapport ne mesure ni vos émotions, ni votre stress, ni votre apparence. L’avis vient de l’IA, à partir de vos mots.</p>
            </section>
            <a class="btn btn-secondary btn-block" routerLink="/app/entrainement/progres"><svg nrIcon="chart"></svg>Mes progrès</a>
          </aside>
        </div>
      }
    </main>
  `,
})
export class PracticeReport {
  protected fillerWords(w: Record<string, number> | undefined): string {
    return Object.entries(w ?? {}).map(([k, n]) => `« ${k} » ×${n}`).join(' · ');
  }

  readonly id = input.required<string>();

  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  protected readonly session = signal<Session | null>(null);
  protected readonly loadError = signal('');
  protected readonly busy = signal(false);
  protected readonly criteria = CRITERIA;
  protected readonly criterionLabel = CRITERION_LABEL;
  protected readonly kindLabel = KIND_LABEL;
  protected readonly how = { text: 'à l’écrit', audio: 'à l’oral', video: 'en vidéo' };
  protected readonly langIn = LANG_IN;
  protected readonly styleLabel = STYLE_LABEL;
  protected anyReading(): boolean {
    return Object.values(this.reading()).some(Boolean);
  }
  protected readonly day = fmtDay;
  protected readonly score = score;
  protected readonly mean = mean;
  protected readonly time = fmtSeconds;
  /** Answers being corrected now. */
  protected readonly reading = signal<Record<string, boolean>>({});

  constructor() {
    queueMicrotask(() => void this.load());
  }

  protected answered(): number {
    return this.session()?.questions.filter((q) => !!q.answer).length ?? 0;
  }

  private async load(): Promise<void> {
    try {
      let s = await this.api.get<Session>(`/api/coach/practice/sessions/${this.id()}`);
      if (s.status !== 'done' || !s.summary) s = await this.api.post<Session>(`/api/coach/practice/sessions/${this.id()}/finish`);
      const missing = s.questions.filter((q) => q.answer && !q.feedback);
      this.reading.set(Object.fromEntries(missing.map((q) => [q.id, true])));
      this.session.set(s);
      await Promise.all(missing.map((q) => this.correct(q)));
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  /** The correction of one answer (the one being written, if there is one), then the means with it. again: a new one. */
  protected async correct(q: Question, again = false): Promise<void> {
    this.reading.update((r) => ({ ...r, [q.id]: true }));
    try {
      const url = `/api/coach/practice/sessions/${this.id()}`;
      const updated = await this.api.post<Question>(`${url}/questions/${q.id}/feedback?again=${again}`);
      this.session.update((s) => (s ? { ...s, questions: s.questions.map((x) => (x.id === q.id ? updated : x)) } : s));
      if (updated.feedback) {
        const done = await this.api.post<Session>(`${url}/finish`);
        this.session.update((s) => (s ? { ...s, summary: done.summary } : s));
      }
    } catch {
      // « Réessayer » is shown.
    } finally {
      this.reading.update((r) => ({ ...r, [q.id]: false }));
    }
  }

  protected async retry(): Promise<void> {
    this.busy.set(true);
    try {
      const s = await this.api.post<Session>(`/api/coach/practice/sessions/${this.id()}/retry`);
      await this.router.navigate(['/app/entrainement/seances', s.id]);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
