import { Component, computed, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { fmtDateTime, fmtDay, plural } from '../../core/format';
import { Overview, Run, STOPPED } from './auto-model';

/** What the applications became: the figures, the sendings of the last four weeks, the companies and the last searches. */
@Component({
  selector: 'nr-auto-overview',
  imports: [RouterLink],
  styles: `
    :host { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
    .chart { margin: 0; padding-bottom: 22px; min-width: 0; }
    .plot { display: grid; grid-template-columns: repeat(28, minmax(0, 1fr)); gap: 2px; height: 120px; border-bottom: 1px solid var(--border-strong); }
    .d { position: relative; display: flex; align-items: flex-end; justify-content: center; min-width: 0; }
    .d i { display: block; width: min(16px, 100%); border-radius: 4px 4px 0 0; background: #1f8a5b; }
    .d:hover { background: var(--bg-subtle); }
    .tip { display: none; position: absolute; bottom: calc(100% - 24px); inset-inline-start: 50%; transform: translateX(-50%); z-index: 2; padding: 6px 10px; border-radius: 8px; background: var(--bg-brand-strong); color: #fff; font: 400 12px/16px var(--font); white-space: nowrap; pointer-events: none; }
    .d:nth-child(-n + 4) .tip { inset-inline-start: 0; transform: none; }
    .d:nth-last-child(-n + 4) .tip { inset-inline-start: auto; inset-inline-end: 0; transform: none; }
    .d:hover .tip { display: block; }
    .x { position: absolute; top: calc(100% + 5px); inset-inline-start: 0; white-space: nowrap; }
    .x.last { inset-inline-start: auto; inset-inline-end: 0; }
    .ln { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; padding: 11px 0; border-top: 1px solid var(--border-default); font: 400 13px/18px var(--font); }
    .ln:first-of-type { border-top: 0; padding-top: 2px; }
    .ln > div { flex: 1 1 240px; min-width: 0; overflow-wrap: anywhere; }
  `,
  template: `
    @let o = overview();
    <div class="grid4">
      <div class="metric"><span class="c11 c-sec">Candidatures préparées</span><b class="d28">{{ o.prepared }}</b><span class="c11 c-sec">{{ plural(o.judged, 'offre lue', 'offres lues') }} en 30 jours</span></div>
      <div class="metric"><span class="c11 c-sec">Envoyées</span><b class="d28">{{ o.sent }}</b><span class="c11 c-sec">{{ o.planned }} prévue{{ o.planned > 1 ? 's' : '' }}@if (o.failed) {, {{ o.failed }} en échec}</span></div>
      <div class="metric"><span class="c11 c-sec">Réponses</span><b class="d28">{{ o.answers }}</b><span class="c11 c-sec">notées dans vos candidatures</span></div>
      <div class="metric"><span class="c11 c-sec">Entretiens</span><b class="d28">{{ o.interviews }}</b><span class="c11 c-sec">obtenus</span></div>
    </div>

    <section class="card" aria-labelledby="o-days">
      <div class="row between wrap"><h2 class="h16" id="o-days">E-mails envoyés, 4 dernières semaines</h2><span class="b13 c-sec">{{ plural(total(), 'envoi', 'envois') }}@if (top() > 0) {, {{ top() }} au plus en un jour}</span></div>
      @if (total()) {
        <figure class="chart" aria-hidden="true"><div class="plot">
          @for (d of o.days; track d.day) {
            <div class="d"><i [style.height.%]="(d.sent / top()) * 92"></i><span class="tip">{{ fmtDay(d.day) }} : <b>{{ plural(d.sent, 'envoi', 'envois') }}</b></span>
              @if ($first) { <span class="x c11 c-sec">{{ fmtDay(d.day) }}</span> } @else if ($last) { <span class="x last c11 c-sec">Aujourd’hui</span> }</div>
          }
        </div></figure>
        <details><summary class="c11 c-sec" style="cursor: pointer">Voir les jours d’envoi</summary>
          <table class="tbl" style="margin-top: 8px"><thead><tr><th scope="col">Jour</th><th scope="col">Envois</th></tr></thead>
            <tbody>@for (d of sent(); track d.day) { <tr><td>{{ fmtDay(d.day) }}</td><td>{{ d.sent }}</td></tr> }</tbody></table></details>
      } @else { <p class="b13 c-sec" style="margin: 0">Pas encore d’envoi. Approuvez une candidature pour commencer.</p> }
    </section>

    <section class="card" aria-labelledby="o-co">
      <h2 class="h16" id="o-co">Entreprises contactées</h2>
      <div>
        @for (c of o.contacted; track c.name + c.lastAt) {
          <div class="ln"><div>@if (c.key) { <a [routerLink]="['/app/entreprises', c.key.replaceAll(' ', '-')]"><b>{{ c.name }}</b></a> } @else { <b>{{ c.name || 'Entreprise non précisée' }}</b> }<br><span class="c11 c-sec">{{ c.titles }}@if (c.emails) { · {{ c.emails }} }</span></div>
            <span class="c11 c-sec">{{ plural(c.positions, 'poste', 'postes') }} · {{ fmtDay(c.lastAt) }}</span>
            <span class="badge" [class.bd-s]="c.answered" [class.bd-n]="!c.answered">{{ c.answered ? 'A répondu' : 'En attente' }}</span></div>
        } @empty { <p class="b13 c-sec" style="margin: 0">Aucune pour l’instant.</p> }
      </div>
    </section>

    <section class="card" aria-labelledby="o-runs">
      <h2 class="h16" id="o-runs">Dernières recherches</h2>
      <div>
        @for (r of runs(); track r.id) {
          <div class="ln"><div><b>{{ fmtDateTime(r.startedAt) }}</b><br><span class="c11 c-sec">{{ told(r) }}</span></div>
            <span class="badge bd-n">{{ r.byPerson ? 'Lancée par vous' : 'Recherche du jour' }}</span></div>
        } @empty { <p class="b13 c-sec" style="margin: 0">Aucune pour l’instant.</p> }
      </div>
    </section>
  `,
})
export class AutoOverview {
  readonly overview = input.required<Overview>();
  readonly runs = input<Run[]>([]);
  protected readonly plural = plural;
  protected readonly fmtDay = fmtDay;
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly total = computed(() => this.overview().days.reduce((n, d) => n + d.sent, 0));
  protected readonly top = computed(() => Math.max(0, ...this.overview().days.map((d) => d.sent)));
  protected readonly sent = computed(() => this.overview().days.filter((d) => d.sent).reverse());

  protected told(r: Run): string {
    return r.result ? resultText(r.result) : r.endedAt ? 'Sans résultat.' : 'En cours…';
  }
}

/** « 84 offres lues, 3 candidatures préparées, 12 écartées. » */
export function resultText(r: NonNullable<Run['result']>): string {
  const parts = [
    r.judged ? plural(r.judged, 'offre lue', 'offres lues') : '',
    r.offers ? plural(r.offers, 'candidature préparée', 'candidatures préparées') : '',
    r.spontaneous ? plural(r.spontaneous, 'candidature spontanée', 'candidatures spontanées') : '',
    r.left ? plural(r.left, 'offre écartée', 'offres écartées') : '',
  ].filter(Boolean).join(', ');
  const stop = r.status === 'stopped' ? STOPPED[r.reason ?? ''] ?? 'Un service ne répondait pas. Nouvel essai bientôt.' : '';
  if (!stop && !r.offers && !r.spontaneous) return (parts ? parts + '. ' : '') + 'Aucune nouvelle offre ne correspond.';
  return [parts ? parts + '.' : '', stop].filter(Boolean).join(' ');
}
