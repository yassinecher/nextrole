import { Component, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { ExperienceView } from '../paths/experience';
import { Compared, ProfileQuestion } from '../paths/model';
import { ProfileQuestions } from '../paths/questions';

/** level: missing (nowhere in the CV), named (in a list only) or shown (in a job or a project); by: the word that shows it. */
interface Need { name: string; level: 'missing' | 'named' | 'shown'; by: string | null }
interface OfferQuestionsView { asked: boolean; stale: boolean; needs: Need[]; experience: Compared | null; questions: ProfileQuestion[] }

/**
 * « Ce que cette offre demande »: each skill of the offer with how well the CV shows it, the experience in two figures, and the
 * questions about the gaps, drawn from this very offer.
 */
@Component({
  selector: 'nr-offer-questions',
  imports: [Icon, ExperienceView, ProfileQuestions],
  styles: `
    :host { display: flex; flex-direction: column; gap: 14px; min-width: 0; }
    .g { display: flex; flex-direction: column; gap: 6px; }
    .sk { display: flex; flex-wrap: wrap; gap: 6px; }
    .t { display: inline-flex; align-items: center; gap: 4px; min-height: 24px; padding: 2px 8px; border-radius: var(--r-sm); font: 500 12px/16px var(--font); }
    .t.ok { background: var(--bg-success); color: var(--text-brand); }
    .t.named { background: var(--bg-warning); color: var(--text-warning); }
    .t.no { border: 1px dashed var(--border-strong); color: var(--text-secondary); }
  `,
  template: `
    @if (view(); as v) {
      @for (g of groups(); track g.level) {
        <div class="g"><span class="c11m c-sec">{{ g.label }}</span>
          <span class="sk">@for (n of g.needs; track n.name) { <span class="t" [class.ok]="g.level === 'shown'" [class.named]="g.level === 'named'" [class.no]="g.level === 'missing'"
            [attr.title]="n.by && n.by !== n.name ? 'Vu dans « ' + n.by + ' »' : null">@if (g.level === 'shown') { <svg nrIcon="check" class="ic-12"></svg> }{{ n.name }}</span> }</span></div>
      } @empty { <p class="b13 c-sec" style="margin: 0">Cette offre ne cite aucun outil précis.</p> }
      @if (withExperience() && v.experience && v.experience.asked > 0) { <nr-experience [compared]="v.experience" /> }

      @if (v.stale) {
        <p class="callout brand" style="margin: 0" role="status"><svg nrIcon="sparkle"></svg><span>Votre profil a changé depuis ce CV. {{ staleText() }}</span></p>
      }
      @if (open().length) {
        <nr-profile-questions [questions]="v.questions" [heading]="'Questions de cette offre'" [bare]="true" (changed)="after()" />
      } @else if (!v.asked) {
        <div class="row wrap" style="gap: 8px 12px"><button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="ask()">
          @if (busy()) { <span class="spin"></span>Nous lisons l’offre… } @else { <svg nrIcon="message"></svg>Renforcer mon CV pour cette offre }</button>
          <span class="c11 c-sec">Quelques questions sur ce que votre CV ne montre pas.</span></div>
      } @else {
        <p class="b13 c-sec" style="margin: 0">Plus de question pour cette offre.
          @if (missing()) { <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="ask()">@if (busy()) { <span class="spin"></span> }En chercher d’autres</button> }</p>
      }
    } @else if (error()) {
      <p class="callout danger" style="margin: 0" role="alert">{{ error() }}</p>
    } @else {
      <div class="loading"><span class="spin"></span>Chargement…</div>
    }
    @if (view() && error()) { <p class="callout danger" style="margin: 0" role="alert">{{ error() }}</p> }
  `,
})
export class OfferQuestions {
  private readonly api = inject(Api);

  readonly applicationId = input.required<string>();
  readonly staleText = input('Refaites le CV et la lettre pour en tenir compte.');
  /** False where the page already shows the experience of this offer. */
  readonly withExperience = input(true);
  /** Changes when the CV of this offer is made again: the state is read again. */
  readonly made = input<string | null>(null);
  /** An answer entered the profile after the CV of this offer was made. */
  readonly stale = output<boolean>();

  protected readonly view = signal<OfferQuestionsView | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly open = computed(() => (this.view()?.questions ?? []).filter((q) => q.status === 'open' || q.status === 'answered'));
  protected readonly missing = computed(() => (this.view()?.needs ?? []).some((n) => n.level !== 'shown'));
  protected readonly groups = computed(() => {
    const needs = this.view()?.needs ?? [];
    return ([['shown', 'Dans un projet ou un emploi de votre CV'], ['named', 'Cité dans votre CV, sans dire où'], ['missing', 'Absent de votre CV']] as const)
      .map(([level, label]) => ({ level, label, needs: needs.filter((n) => n.level === level) })).filter((g) => g.needs.length);
  });

  constructor() {
    effect(() => {
      this.applicationId();
      this.made();
      untracked(() => void this.load());
    });
  }

  private url(): string {
    return `/api/career/applications/${this.applicationId()}/questions`;
  }

  private take(v: OfferQuestionsView): void {
    this.view.set(v);
    this.error.set('');
    this.stale.emit(v.stale);
  }

  private async load(): Promise<void> {
    try {
      this.take(await this.api.get<OfferQuestionsView>(this.url()));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected after(): void {
    void this.load();
  }

  protected async ask(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    try {
      this.take(await this.api.post<OfferQuestionsView>(this.url()));
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
