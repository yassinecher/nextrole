import { Component, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CRITERIA, CRITERION_LABEL, FeedbackView, KIND_LABEL, mean, MODE_LABEL, PracticeTabs, score, Session } from './common';

/** S15: the report of a session: the means, then each question with the answer and its feedback. */
@Component({
  selector: 'nr-practice-report',
  imports: [RouterLink, Icon, PracticeTabs, FeedbackView],
  template: `
    <main class="main">
      <nr-practice-tabs />
      @if (loadError()) {
        <div class="callout danger" role="alert">{{ loadError() }}</div>
      } @else if (!session()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      } @else {
        @let s = session()!;
        <div class="ph">
          <div class="hd"><h1 class="d28">Rapport de séance</h1>
            <p class="b13 c-sec">{{ s.title }} · réponses {{ (modeLabel[s.mode] ?? '').toLowerCase() }}s ·{{ answered() }} réponse{{ answered() > 1 ? 's' : '' }} · {{ s.language === 'en' ? 'anglais' : 'français' }} · {{ day(s.createdAt) }}</p></div>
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
        <div class="cols">
          <div class="mc">
            @for (q of s.questions; track q.id) {
              <section class="card" [attr.aria-label]="'Question ' + q.position">
                <div class="row between wrap"><span class="ov c-brand">Question {{ q.position }} · {{ kindLabel[q.kind] }}</span>
                  @if (q.feedback) { <span class="badge bd-s">{{ score(mean(q.feedback)) }} / 5</span> } @else if (!q.answer) { <span class="badge bd-n">Pas de réponse</span> }</div>
                <h2 class="h16">{{ q.text }}</h2>
                @if (q.answer) {
                  <p class="p13 c-sec" style="white-space: pre-wrap">{{ q.answer }}</p>
                  @if (q.feedback) { <nr-feedback [feedback]="q.feedback" /> }
                  @else { <p class="callout warn">Pas d’avis sur cette réponse. <a [routerLink]="['/app/entrainement/seances', s.id]">Redemander l’avis</a></p> }
                }
              </section>
            }
          </div>
          <aside class="sc">
            <section class="card" aria-label="Comment lire ce rapport">
              <h2 class="h16">Comment lire ce rapport</h2>
              <p class="p12"><b>Répond à la question :</b> la réponse dit-elle ce qu’on vous demande ?</p>
              <p class="p12"><b>Structure :</b> la situation, ce que vous avez fait, le résultat, dans cet ordre.</p>
              <p class="p12"><b>Exemples concrets :</b> des faits et des chiffres plutôt que des qualités.</p>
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
  protected readonly modeLabel = MODE_LABEL;
  protected readonly day = fmtDay;
  protected readonly score = score;
  protected readonly mean = mean;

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
      this.session.set(s);
    } catch (e) {
      this.loadError.set(messageOf(e));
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
