import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { Api } from '../../core/api';
import { score } from '../practice/common';

/** GET /api/career/stats: what the candidate's own applications say (career, sprint phase 2 §6). */
export interface MyStats {
  total: number; stages: Record<string, number>; sent: number; answered: number; interviews: number;
  responseRate: number | null; interviewRate: number | null; daysToAnswer: number | null;
  weeks: { start: string; added: number; sent: number }[];
}

/** Bars of the chart (validated pair: CVD ΔE 9.1; the lighter one is relieved by the legend and the table). */
const ADDED = '#d18b2a';
const SENT = '#1f8a5b';

/**
 * « Mes 8 dernières semaines » on the dashboard: offers added and applications sent per week (grouped bars, one
 * axis), the median time to an answer and the notes of the training room. Every figure is counted, none estimated;
 * the same numbers are in a table for screen readers.
 */
@Component({
  selector: 'nr-my-stats',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (data(); as d) {
      <section class="card ms" aria-labelledby="h-ms">
        <div class="ms-hd"><h2 class="h16" id="h-ms">Mes 8 dernières semaines</h2>
          <ul class="ms-lg c11 c-sec" aria-hidden="true"><li><i [style.background]="added"></i>Offres ajoutées</li><li><i [style.background]="sentC"></i>Candidatures envoyées</li></ul></div>
        <div class="body">
          @if (d.total) {
            <figure class="chart" aria-hidden="true">
              <div class="plot">
                @for (w of d.weeks; track w.start; let last = $last) {
                  <div class="wk" [class.now]="last" tabindex="-1">
                    <div class="bars">
                      <span class="bar" [style.height.%]="pct(w.added)" [style.background]="added"></span>
                      <span class="bar" [style.height.%]="pct(w.sent)" [style.background]="sentC"></span>
                    </div>
                    <span class="tip" role="presentation"><b>{{ weekLabel(w.start, last) }}</b>
                      <span><i [style.background]="added"></i>{{ w.added }} ajoutée{{ w.added > 1 ? 's' : '' }}</span>
                      <span><i [style.background]="sentC"></i>{{ w.sent }} envoyée{{ w.sent > 1 ? 's' : '' }}</span></span>
                    <span class="x c11 c-sec">{{ last ? 'Cette sem.' : short(w.start) }}</span>
                  </div>
                }
              </div>
            </figure>
          } @else {
            <div class="empty no-mark nil"><b>Pas encore de chiffres</b><span>Ajoutez une offre à vos candidatures : vos semaines s’afficheront ici.</span></div>
          }
          <dl class="facts">
            <div><dt class="c11 c-sec">Délai de réponse</dt>
              <dd>@if (d.daysToAnswer !== null) { <b class="h16">{{ d.daysToAnswer }} jour{{ d.daysToAnswer > 1 ? 's' : '' }}</b><span class="c11 c-sec">en moyenne (médiane), après l’envoi</span> }
                @else { <b class="h16">—</b><span class="c11 c-sec">Après une première réponse</span> }</dd></div>
            <div><dt class="c11 c-sec">Taux d’entretien</dt>
              <dd>@if (d.interviewRate !== null) { <b class="h16">{{ d.interviewRate }} %</b><span class="c11 c-sec">{{ d.interviews }} sur {{ d.sent }} envoyées</span> }
                @else { <b class="h16">—</b><span class="c11 c-sec">Dès 3 candidatures envoyées</span> }</dd></div>
            <div><dt class="c11 c-sec">Notes d’entraînement</dt>
              <dd>@if (notes().length) {
                  <b class="h16">{{ fmt(notes()[notes().length - 1]) }}/5</b>
                  @if (notes().length > 1) {
                    <svg class="spark" viewBox="0 0 100 28" preserveAspectRatio="none" role="img" [attr.aria-label]="'Notes, de la plus ancienne à la plus récente : ' + notesText()">
                      <polyline [attr.points]="sparkPoints()" fill="none" [attr.stroke]="sentC" stroke-width="2" vector-effect="non-scaling-stroke" stroke-linejoin="round" stroke-linecap="round" />
                    </svg>
                    <span class="c11 c-sec">{{ trend() }}</span>
                  } @else { <span class="c11 c-sec">Votre première note</span> }
                } @else { <b class="h16">—</b><span class="c11 c-sec">Après une séance notée</span> }</dd></div>
          </dl>
        </div>
        <details class="ms-tbl"><summary class="c11 c-sec">Voir le tableau</summary>
          <table class="b13">
            <caption class="c11 c-sec">Offres ajoutées et candidatures envoyées, par semaine (du lundi)</caption>
            <thead><tr><th scope="col">Semaine</th><th scope="col">Ajoutées</th><th scope="col">Envoyées</th></tr></thead>
            <tbody>@for (w of d.weeks; track w.start; let last = $last) { <tr><th scope="row">{{ weekLabel(w.start, last) }}</th><td>{{ w.added }}</td><td>{{ w.sent }}</td></tr> }</tbody>
          </table>
        </details>
      </section>
    }
  `,
  styles: `
    .ms { gap: 14px; }
    .ms-hd { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 6px 16px; }
    .ms-hd h2 { margin: 0; }
    .ms-lg { display: flex; flex-wrap: wrap; gap: 4px 14px; margin: 0; padding: 0; list-style: none; }
    .ms-lg li { display: inline-flex; align-items: center; gap: 6px; white-space: nowrap; }
    .ms-lg i, .tip i { display: inline-block; width: 10px; height: 10px; border-radius: 3px; flex: none; }
    .tip span { display: inline-flex; align-items: center; gap: 6px; }
    .body { display: grid; grid-template-columns: minmax(0, 1fr) 220px; gap: 20px; align-items: stretch; }
    .chart { margin: 0; min-width: 0; padding-bottom: 26px; }
    .plot { display: grid; grid-template-columns: repeat(8, minmax(0, 1fr)); gap: 6px; height: 160px; padding-top: 6px;
      border-bottom: 1px solid var(--border-default); background: repeating-linear-gradient(to top, transparent 0 39px, var(--bg-muted) 39px 40px); }
    .wk { position: relative; display: flex; flex-direction: column; justify-content: flex-end; min-width: 0; outline: none; }
    .bars { display: flex; align-items: flex-end; justify-content: center; gap: 2px; height: 100%; }
    .bar { width: min(14px, 40%); min-height: 2px; border-radius: 4px 4px 0 0; }
    .x { position: absolute; inset-block-start: calc(100% + 6px); inset-inline: 0; text-align: center; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .now .x { color: var(--text-primary); font-weight: 600; }
    .tip { position: absolute; inset-block-end: calc(100% + 4px); inset-inline-start: 50%; transform: translateX(-50%); z-index: 2; display: none;
      flex-direction: column; gap: 2px; padding: 8px 10px; border-radius: 10px; background: var(--bg-brand-strong); color: #fff;
      font: 400 12px/16px var(--font); white-space: nowrap; pointer-events: none; }
    :host-context([dir=rtl]) .tip { transform: translateX(50%); }
    .wk:hover .tip { display: flex; }
    .wk:hover .bars { background: var(--bg-subtle); border-radius: 6px 6px 0 0; }
    .facts { margin: 0; display: flex; flex-direction: column; gap: 14px; }
    .facts div { display: flex; flex-direction: column; gap: 2px; padding-bottom: 12px; border-bottom: 1px solid var(--border-default); }
    .facts div:last-child { border-bottom: 0; padding-bottom: 0; }
    .facts dd { margin: 0; display: flex; flex-direction: column; gap: 2px; }
    .spark { width: 100%; height: 28px; overflow: visible; }
    .nil { padding: 28px 16px; }
    .ms-tbl summary { cursor: pointer; margin-top: 18px; }
    .ms-tbl table { width: 100%; border-collapse: collapse; margin-top: 8px; }
    .ms-tbl th, .ms-tbl td { padding: 4px 8px; text-align: start; border-bottom: 1px solid var(--border-default); font-variant-numeric: tabular-nums; }
    @media (max-width: 560px) { .wk:nth-child(even):not(.now) .x { visibility: hidden; } .x { overflow: visible; } }
    @media (max-width: 900px) { .body { grid-template-columns: 1fr; } .facts { flex-direction: row; flex-wrap: wrap; } .facts div { flex: 1 1 160px; border: 0; } }
  `,
})
export class MyStatsCard {
  private readonly api = inject(Api);
  /** The training room's notes (out of 5), the newest first, as coach gives them. */
  readonly scores = input<(number | null)[]>([]);
  protected readonly data = signal<MyStats | null>(null);
  protected readonly added = ADDED;
  protected readonly sentC = SENT;
  protected readonly fmt = score;

  private readonly max = computed(() => Math.max(1, ...(this.data()?.weeks ?? []).flatMap((w) => [w.added, w.sent])));
  /** The last 10 notes, oldest first. */
  protected readonly notes = computed(() => this.scores().filter((s): s is number => s !== null).slice(0, 10).reverse());
  protected readonly notesText = computed(() => this.notes().map((n) => score(n)).join(', '));
  protected readonly sparkPoints = computed(() => {
    const n = this.notes();
    return n.map((v, i) => `${(i / Math.max(1, n.length - 1)) * 100},${28 - (v / 5) * 26 - 1}`).join(' ');
  });
  protected readonly trend = computed(() => {
    const n = this.notes();
    const diff = n[n.length - 1] - n[0];
    if (Math.abs(diff) < 0.25) return `Stable sur ${n.length} séances`;
    return `${diff > 0 ? 'En hausse' : 'En baisse'} de ${score(Math.abs(diff))} sur ${n.length} séances`;
  });

  constructor() {
    void this.api.get<MyStats>('/api/career/stats').then((d) => this.data.set(d)).catch(() => undefined);
  }

  protected pct(v: number): number {
    return (v / this.max()) * 100;
  }

  protected short(start: string): string {
    return new Date(start + 'T12:00:00').toLocaleDateString('fr-FR', { day: 'numeric', month: 'short' });
  }

  protected weekLabel(start: string, current: boolean): string {
    return current ? 'Cette semaine' : `Semaine du ${new Date(start + 'T12:00:00').toLocaleDateString('fr-FR', { day: 'numeric', month: 'long' })}`;
  }
}
