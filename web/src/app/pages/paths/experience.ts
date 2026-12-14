import { Component, computed, input } from '@angular/core';
import { Icon } from '../../core/icons';
import { Compared, ExperienceTotal, yearsText } from './model';

/**
 * The experience in two figures, never added up: all the work together, and what was done as an employee in a company.
 * Freelance is real experience; it is not a job in a company, and neither is an internship.
 */
@Component({
  selector: 'nr-experience',
  imports: [Icon],
  styles: `
    :host { display: flex; flex-direction: column; gap: 10px; min-width: 0; }
    .fig { display: grid; grid-template-columns: repeat(auto-fit, minmax(124px, 1fr)); gap: 8px; margin: 0; }
    .fig > div { display: flex; flex-direction: column; gap: 2px; padding: 10px 12px; border-radius: var(--r-md); background: var(--bg-subtle); min-width: 0; }
    dt { font: 500 11px/15px var(--font); color: var(--text-secondary); }
    dd { margin: 0; font: 600 15px/20px var(--font); }
    dd.none { color: var(--text-secondary); font-weight: 500; }
    p { margin: 0; }
  `,
  template: `
    @let t = total();
    @if (t) {
      <dl class="fig">
        <div><dt>{{ t.software ? 'Développement, en tout' : 'Expérience, en tout' }}</dt><dd [class.none]="t.development <= 0">{{ t.development > 0 ? years(t.development) : 'Non datée' }}</dd></div>
        <div><dt>Salarié en entreprise</dt><dd [class.none]="t.company <= 0">{{ t.company > 0 ? years(t.company) : 'Aucun' }}</dd></div>
        @if (t.freelance > 0) { <div><dt>En freelance</dt><dd>{{ years(t.freelance) }}</dd></div> }
        @if (t.internshipMonths > 0) { <div><dt>En stage</dt><dd>{{ t.internshipMonths }} mois</dd></div> }
      </dl>
    }
    @if (compared()?.note; as n) {
      <p class="callout" [class.warn]="level() === 'short'" [class.brand]="level() === 'ok'"><svg [nrIcon]="level() === 'ok' ? 'check' : 'info'"></svg><span>{{ n }}</span></p>
    }
  `,
})
export class ExperienceView {
  /** Against what an offer or a job asks. */
  readonly compared = input<Compared | null>(null);
  /** The person's figures alone. */
  readonly figures = input<ExperienceTotal | null>(null);
  protected readonly total = computed(() => this.figures() ?? this.compared()?.total ?? null);
  protected readonly level = computed(() => this.compared()?.level ?? 'ok');
  protected readonly years = yearsText;
}
