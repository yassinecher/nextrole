import { Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay, fmtDayShort, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Criterion, CRITERIA, CRITERION_LABEL, Kind, KIND_LABEL, MODE_LABEL, PracticeTabs, score, SessionItem } from './common';

interface Spoken { answers: number; wpm?: number; fillers: number; pauses: number }

interface Progress {
  answers: number;
  criteria: Record<Criterion, number | null>;
  kinds: { kind: Kind; answers: number; score: number | null; weakest: Criterion | null }[];
  advice: string[];
  spoken?: { recent: Spoken | null; before: Spoken | null };
  sessions: SessionItem[];
  /** Mean of the last five answers, and of the first five (from six answers on). */
  recent?: number;
  first?: number | null;
  /** The weakest kind of question and criterion of the last answers. */
  focus: Kind | null;
  weakest: Criterion | null;
}

const TIPS: Record<Criterion, string> = {
  answers: 'Répondez d’abord à la question en une phrase, puis donnez les détails.',
  structure: 'Suivez l’ordre : la situation, ce que vous avez fait, le résultat.',
  examples: 'Citez un projet ou un stage précis, avec un chiffre (temps gagné, utilisateurs, délai).',
};

/** S36: the sessions from the first to the last, the three criteria, each type of question. */
@Component({
  selector: 'nr-practice-progress',
  imports: [RouterLink, Icon, PracticeTabs],
  template: `
    <main class="main">
      <nr-practice-tabs />
      <div class="ph">
        <div class="hd"><h1 class="d28">Mes progrès</h1>
          <p class="b13 c-sec">Vos séances, de la première à la dernière, et l’avis sur le contenu de vos réponses.</p></div>
        <a class="btn btn-primary" routerLink="/app/entrainement"><svg nrIcon="plus"></svg>Nouvelle séance</a>
      </div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!data()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!data()!.answers) {
        <div class="empty card"><b>Pas encore de réponse avec avis</b><span class="b13 c-sec">Faites une première séance : vos progrès s’afficheront ici.</span>
          <a class="btn btn-primary" routerLink="/app/entrainement">Commencer une séance</a></div>
      } @else {
        @let d = data()!;
        <section class="card" aria-labelledby="h-where">
          <div class="card-h"><h2 class="h16" id="h-where">Où vous en êtes</h2><span class="badge" [class]="'badge ' + level().tone">{{ level().label }}</span></div>
          <div class="row wrap" style="gap: 28px; align-items: flex-start">
            <div class="col" style="gap: 2px"><span class="c11 c-sec">Vos 5 dernières réponses</span><b class="d28">{{ score(d.recent) }}<span class="b13 c-sec"> sur 5</span></b>
              @if (d.first != null) { <span class="c11" [class.c-warn]="(d.recent ?? 0) < d.first">{{ trendText(d) }}</span> }</div>
            <div class="col grow" style="gap: 6px; min-width: 240px">
              @if (d.weakest) {
                <span class="t13"><b>À travailler :</b> {{ criterionLabel[d.weakest].toLowerCase() }}@if (d.focus) {, surtout les questions « {{ kindLabel[d.focus].toLowerCase() }} »}.</span>
                <span class="b13 c-sec">{{ tips[d.weakest] }}</span>
              } @else {
                <span class="t13">Vos réponses sont solides sur les trois critères. Visez des questions plus difficiles : une séance sur une offre.</span>
              }
              <div class="row wrap" style="gap: 8px">
                <button class="btn btn-primary btn-sm" type="button" [disabled]="starting()" (click)="focused(d.focus)"><svg nrIcon="play"></svg>{{ starting() ? 'L’IA prépare vos questions…' : d.focus ? 'Séance ciblée sur ce point' : 'Nouvelle séance' }}</button>
              </div>
              @if (startError()) { <p class="hint err" role="alert">{{ startError() }}</p> }
            </div>
          </div>
          <p class="c11 c-sec">Les questions de chaque séance partent de votre profil et de vos points faibles, et ne reviennent jamais deux fois.</p>
        </section>
        <div class="cols">
          <div class="mc">
            <section class="card" aria-label="Avis sur le contenu">
              <div class="card-h"><h2 class="h16">Avis sur le contenu</h2><span class="c11 c-sec">{{ plural(d.answers, 'réponse', 'réponses') }} avec avis</span></div>
              <div class="row" style="align-items: flex-end; gap: 24px">
                <b class="d40">{{ score(overall()) }}<span class="b13 c-sec"> sur 5</span></b>
                <div class="row" style="align-items: flex-end; gap: 10px; height: 96px" role="img" [attr.aria-label]="trendLabel()">
                  @for (s of trend(); track s.id) {
                    <span class="col" style="align-items: center; gap: 4px">
                      <span class="c11m">{{ score(s.score) }}</span>
                      <span [style.height.px]="(s.score ?? 0) * 14" style="width: 28px; border-radius: 6px 6px 2px 2px; background: var(--bg-brand-emphasis)"></span>
                      <span class="c11 c-sec">{{ dayShort(s.createdAt) }}</span>
                    </span>
                  }
                </div>
              </div>
            </section>

            <section class="card" aria-label="Par type de question">
              <div class="card-h"><h2 class="h16">Par type de question</h2><span class="c11 c-sec">L’avis moyen et le critère le plus faible</span></div>
              <div class="tbl-box">
                <table class="tbl">
                  <thead><tr><th scope="col">Type</th><th scope="col">Réponses</th><th scope="col">Avis moyen</th><th scope="col">Critère le plus faible</th><th scope="col"><span class="sr-only">Action</span></th></tr></thead>
                  <tbody>
                    @for (k of d.kinds; track k.kind) {
                      <tr>
                        <td class="t13">{{ kindLabel[k.kind] }}</td>
                        <td>{{ k.answers }}</td>
                        <td>{{ score(k.score) }} / 5</td>
                        <td>{{ k.weakest ? criterionLabel[k.weakest] : '—' }}</td>
                        <td>@if ((k.score ?? 5) < 3.5) { <a class="t13" routerLink="/app/entrainement/questions" [queryParams]="{ type: k.kind }">S’entraîner</a> }</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
              @if (weakest(); as w) {
                <div class="callout warn"><svg nrIcon="info"></svg><span>À travailler en priorité : <b>{{ kindLabel[w.kind].toLowerCase() }}</b>, surtout le critère « {{ criterionLabel[w.weakest!] }} ».</span></div>
              }
            </section>

            <section class="card" aria-label="Mes séances">
              <div class="card-h"><h2 class="h16">Mes séances</h2><span class="c11m c-sec">{{ plural(d.sessions.length, 'séance', 'séances') }}</span></div>
              <div class="tbl-box">
                <table class="tbl">
                  <thead><tr><th scope="col">Date</th><th scope="col">Questions</th><th scope="col">Mode</th><th scope="col">Réponses</th><th scope="col">Avis</th></tr></thead>
                  <tbody>
                    @for (s of d.sessions; track s.id) {
                      <tr>
                        <td>{{ day(s.createdAt) }}</td>
                        <td><a class="t13" [routerLink]="s.status === 'done' ? ['/app/entrainement/seances', s.id, 'rapport'] : ['/app/entrainement/seances', s.id]">{{ s.title }}</a></td>
                        <td>{{ modeLabel[s.mode] ?? s.mode }}</td>
                        <td>{{ s.answered }}</td>
                        <td>{{ score(s.score) }}</td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
              <p class="c11 c-sec">Avis : moyenne sur 5 des trois critères.</p>
            </section>
          </div>
          <aside class="sc">
            <section class="card" aria-label="Les trois critères">
              <div class="card-h"><h2 class="h16">Les trois critères</h2><span class="c11 c-sec">{{ plural(d.answers, 'réponse', 'réponses') }}</span></div>
              @for (c of criteria; track c) {
                <div class="col" style="gap: 6px">
                  <div class="row between"><span class="t13">{{ criterionLabel[c] }}</span><b class="t13">{{ score(d.criteria[c]) }}</b></div>
                  <span class="prog"><span [style.width.%]="(d.criteria[c] ?? 0) * 20"></span></span>
                </div>
              }
            </section>
            @if (d.spoken?.recent; as r) {
              <section class="card" aria-labelledby="h-oral">
                <h2 class="h16" id="h-oral">À l’oral</h2>
                <p class="c11 c-sec">Vos {{ r.answers }} dernières réponses dites{{ d.spoken?.before ? ', comparées aux précédentes' : '' }}.</p>
                <div class="row between"><span class="t13">Débit</span><b class="t13">{{ r.wpm ?? '—' }} mots/min @if (d.spoken?.before?.wpm; as b) { <span class="c11 c-sec">(avant : {{ b }})</span> }</b></div>
                <div class="row between"><span class="t13">« euh » et autres, par réponse</span><b class="t13">{{ per(r.fillers, r.answers) }} @if (d.spoken?.before; as b) { <span class="c11 c-sec">(avant : {{ per(b.fillers, b.answers) }})</span> }</b></div>
                <div class="row between"><span class="t13">Longs silences, par réponse</span><b class="t13">{{ per(r.pauses, r.answers) }} @if (d.spoken?.before; as b) { <span class="c11 c-sec">(avant : {{ per(b.pauses, b.answers) }})</span> }</b></div>
                <p class="c11 c-sec">Repère pour le débit : 110 à 170 mots par minute.</p>
              </section>
            }
            <section class="card" aria-label="Les derniers conseils">
              <h2 class="h16">Les derniers conseils</h2>
              @for (a of d.advice; track $index) {
                <span class="li"><svg nrIcon="arrow-right"></svg>{{ a }}</span>
              } @empty { <p class="c11 c-sec">Aucun conseil pour l’instant.</p> }
            </section>
          </aside>
        </div>
      }
    </main>
  `,
})
export class PracticeProgress {
  protected per(n: number, answers: number): string {
    return answers ? (Math.round((n / answers) * 10) / 10).toLocaleString('fr-FR') : '—';
  }

  private readonly api = inject(Api);
  private readonly router = inject(Router);
  protected readonly tips = TIPS;
  protected readonly starting = signal(false);
  protected readonly startError = signal('');

  /** Ready or not, from the mean of the last five answers. */
  protected readonly level = computed(() => {
    const r = this.data()?.recent ?? 0;
    return r >= 4 ? { label: 'Prêt pour l’entretien', tone: 'bd-s' } : r >= 3 ? { label: 'En progrès', tone: 'bd-a' } : { label: 'À travailler', tone: 'bd-w' };
  });

  protected trendText(d: Progress): string {
    const diff = Math.round(((d.recent ?? 0) - (d.first ?? 0)) * 10) / 10;
    if (diff === 0) return 'Comme à vos débuts : changez une chose à la fois, en suivant les conseils.';
    return `${diff > 0 ? '+' : ''}${score(diff)} depuis vos 5 premières réponses (${score(d.first)})`;
  }

  /** A general session of 5 questions, the weak kind asked first and twice. */
  protected async focused(focus: Kind | null): Promise<void> {
    this.starting.set(true);
    this.startError.set('');
    try {
      const s = await this.api.post<{ id: string }>('/api/coach/practice/sessions', { source: 'general', count: 5, language: 'fr', ...(focus ? { focus } : {}) });
      await this.router.navigate(['/app/entrainement/seances', s.id]);
    } catch (e) {
      this.startError.set(messageOf(e));
    } finally {
      this.starting.set(false);
    }
  }

  protected readonly data = signal<Progress | null>(null);
  protected readonly error = signal('');
  protected readonly criteria = CRITERIA;
  protected readonly criterionLabel = CRITERION_LABEL;
  protected readonly kindLabel = KIND_LABEL;
  protected readonly modeLabel = MODE_LABEL;
  protected readonly day = fmtDay;
  protected readonly dayShort = fmtDayShort;
  protected readonly plural = plural;
  protected readonly score = score;

  /** The last six sessions with a score, oldest first. */
  protected readonly trend = computed(() => (this.data()?.sessions ?? []).filter((s) => s.score != null).slice(0, 6).reverse());
  protected readonly overall = computed(() => {
    const c = this.data()?.criteria;
    const values = c ? CRITERIA.map((k) => c[k]).filter((v): v is number => v != null) : [];
    return values.length ? values.reduce((a, b) => a + b, 0) / values.length : null;
  });
  protected readonly weakest = computed(() => {
    const kinds = (this.data()?.kinds ?? []).filter((k) => k.score != null && k.weakest);
    return kinds.length ? kinds[kinds.length - 1] : null;
  });

  constructor() {
    void this.load();
  }

  protected trendLabel(): string {
    return 'Avis par séance : ' + this.trend().map((s) => score(s.score)).join(', ');
  }

  private async load(): Promise<void> {
    try {
      this.data.set(await this.api.get<Progress>('/api/coach/practice/progress'));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }
}
