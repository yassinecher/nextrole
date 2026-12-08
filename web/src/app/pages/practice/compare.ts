import { Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { CRITERIA, CRITERION_LABEL, Criterion, KIND_LABEL, LANG_IN, mean, PracticeTabs, Question, score, Session, STYLE_LABEL } from './common';

/**
 * Two finished sessions side by side: the notes, criterion by criterion, then the questions asked in both with each answer.
 * Reading and comparing never counts as an interview: nothing is sent to the AI.
 */
@Component({
  selector: 'nr-practice-compare',
  imports: [RouterLink, PracticeTabs],
  styles: `
    .cmp { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 12px; }
    .cmp-tbl { width: 100%; border-collapse: collapse; font: 400 13px/18px var(--font); }
    .cmp-tbl th, .cmp-tbl td { padding: 8px 10px; border-bottom: 1px solid var(--border-default); text-align: start; }
    .cmp-tbl td.n { font-variant-numeric: tabular-nums; white-space: nowrap; }
    .up { color: var(--text-brand); font-weight: 600; }
    .down { color: var(--text-danger, #b42318); font-weight: 600; }
    @media (max-width: 760px) { .cmp { grid-template-columns: 1fr; } }
  `,
  template: `
    <main class="main">
      <nr-practice-tabs />
      <div class="ph"><div class="hd"><a class="c11s" routerLink="/app/entrainement">← Mes séances</a>
        <h1 class="d28">Comparer deux séances</h1>
        <p class="b13 c-sec">Relire et comparer ne compte pas comme un entretien.</p></div></div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (pair(); as p) {
        <section class="card" aria-labelledby="h-notes">
          <h2 class="h16" id="h-notes">Les notes</h2>
          <div class="tbl-box"><table class="cmp-tbl">
            <thead><tr><th scope="col"></th>
              <th scope="col">{{ day(p[0].createdAt) }}<br><span class="c11 c-sec">{{ facts(p[0]) }}</span></th>
              <th scope="col">{{ day(p[1].createdAt) }}<br><span class="c11 c-sec">{{ facts(p[1]) }}</span></th>
              <th scope="col">Écart</th></tr></thead>
            <tbody>
              <tr><th scope="row">Avis moyen</th><td class="n">{{ score(p[0].summary?.score) }} / 5</td><td class="n">{{ score(p[1].summary?.score) }} / 5</td>
                <td class="n" [class.up]="gap(p[0].summary?.score, p[1].summary?.score) > 0" [class.down]="gap(p[0].summary?.score, p[1].summary?.score) < 0">{{ gapText(p[0].summary?.score, p[1].summary?.score) }}</td></tr>
              @for (c of criteria; track c) {
                <tr><th scope="row">{{ label[c] }}</th><td class="n">{{ score(note(p[0], c)) }}</td><td class="n">{{ score(note(p[1], c)) }}</td>
                  <td class="n" [class.up]="gap(note(p[0], c), note(p[1], c)) > 0" [class.down]="gap(note(p[0], c), note(p[1], c)) < 0">{{ gapText(note(p[0], c), note(p[1], c)) }}</td></tr>
              }
            </tbody>
          </table></div>
          <p class="c11 c-sec">L’écart va de la plus ancienne séance à la plus récente.</p>
        </section>
        @if (p[0].summary?.report || p[1].summary?.report) {
          <div class="cmp">
            @for (s of p; track s.id) {
              <section class="card" [attr.aria-label]="'Rapport du ' + day(s.createdAt)" dir="auto">
                <h2 class="h16">Rapport du {{ day(s.createdAt) }}</h2>
                <p class="p13" style="margin: 0">{{ s.summary?.report?.verdict || 'Pas de rapport détaillé pour cette séance.' }}</p>
              </section>
            }
          </div>
        }
        <section class="card" aria-labelledby="h-same">
          <h2 class="h16" id="h-same">Les mêmes questions</h2>
          @for (row of same(); track row[0].id) {
            <div class="col" style="gap: 8px; padding: 10px 0; border-top: 1px solid var(--border-default)">
              <b class="t13" dir="auto">{{ row[0].text }}</b><span class="c11 c-sec">{{ kindLabel[row[0].kind] }}</span>
              <div class="cmp">
                @for (q of row; track q.id) {
                  <div class="col" style="gap: 4px"><span class="c11 c-sec">{{ $index === 0 ? day(p[0].createdAt) : day(p[1].createdAt) }} ·
                    {{ q.feedback ? score(mean(q.feedback)) + ' / 5' : 'sans avis' }}</span>
                    <p class="p13 c-sec" style="margin: 0; white-space: pre-wrap" dir="auto">{{ q.answer || 'Pas de réponse' }}</p></div>
                }
              </div>
            </div>
          } @empty {
            <p class="b13 c-sec">Aucune question en commun. « Refaire cette séance », dans un rapport, repose les mêmes questions.</p>
          }
        </section>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class PracticeCompare {
  private readonly api = inject(Api);
  protected readonly sessions = signal<Session[] | null>(null);
  protected readonly error = signal('');
  protected readonly criteria = CRITERIA;
  protected readonly label = CRITERION_LABEL;
  protected readonly kindLabel = KIND_LABEL;
  protected readonly day = fmtDay;
  protected readonly score = score;
  protected readonly mean = mean;
  /** The older one first. */
  protected readonly pair = computed(() => {
    const s = this.sessions();
    return s && s.length === 2 ? [...s].sort((a, b) => a.createdAt.localeCompare(b.createdAt)) : null;
  });
  /** The questions asked in both, by their words. */
  protected readonly same = computed<Question[][]>(() => {
    const p = this.pair();
    if (!p) return [];
    const key = (t: string) => t.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
    const later = new Map(p[1].questions.map((q) => [key(q.text), q]));
    return p[0].questions.filter((q) => later.has(key(q.text))).map((q) => [q, later.get(key(q.text))!]);
  });

  constructor() {
    const m = inject(ActivatedRoute).snapshot.queryParamMap;
    const ids = [m.get('a'), m.get('b')].filter((x): x is string => !!x && /^[0-9a-f-]{36}$/.test(x));
    if (ids.length !== 2 || ids[0] === ids[1]) {
      this.error.set('Choisissez deux séances différentes dans « Mes séances ».');
      return;
    }
    Promise.all(ids.map((id) => this.api.get<Session>(`/api/coach/practice/sessions/${id}`)))
      .then((list) => this.sessions.set(list), (e) => this.error.set(messageOf(e)));
  }

  protected facts(s: Session): string {
    return `${STYLE_LABEL[s.style ?? 'guided']} · ${LANG_IN[s.language]}`;
  }

  protected note(s: Session, c: Criterion): number | undefined {
    return s.summary?.scores?.[c];
  }

  protected gap(a: number | undefined | null, b: number | undefined | null): number {
    return a == null || b == null ? 0 : Math.round((b - a) * 10) / 10;
  }

  protected gapText(a: number | undefined | null, b: number | undefined | null): string {
    if (a == null || b == null) return '—';
    const g = this.gap(a, b);
    return g === 0 ? '=' : (g > 0 ? '+' : '−') + score(Math.abs(g));
  }
}
