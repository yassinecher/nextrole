import { Component, computed, inject, input, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';

interface CountryRow { code: string; name: string; steps: number; sources: number; done: number }
interface Source { id: string; kind: string; label: string; url: string; note: string }
interface Step { id: string; group: string; text: string; source: string }
interface Country { code: string; name: string; sources: Source[]; steps: Step[]; missing: string[] }
interface Detail { country: Country; checked: string; centres: string; advice: { id: string; text: string }[]; done: string[] }

const GROUPS: { id: string; label: string }[] = [
  { id: 'visa', label: 'Visa et permis de travail' },
  { id: 'documents', label: 'Documents' },
  { id: 'diploma', label: 'Diplômes' },
];
const MISSING: Record<string, string> = {
  visa: 'le visa et le permis de travail', documents: 'les documents', diploma: 'la reconnaissance des diplômes',
  centre: 'le centre de dépôt des visas', route: 'la voie pour les travailleurs qualifiés',
};

const STYLES = `
  .ab-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 12px; }
  .ab-c { display: flex; flex-direction: column; gap: 6px; padding: 16px; text-decoration: none; color: inherit; }
  .ab-c b { font: 600 16px/22px var(--font); }
  .ab-step { display: flex; gap: 10px; align-items: flex-start; padding: 10px 0; border-bottom: 1px solid var(--border-default); }
  .ab-step input { margin-top: 4px; width: 18px; height: 18px; flex: none; }
  .ab-step p { margin: 0; font: 400 14px/21px var(--font); }
  .ab-step a { font: 400 12px/16px var(--font); }
  .ab-src { padding: 10px 0; border-bottom: 1px solid var(--border-default); font: 400 13px/19px var(--font); }
`;

/** Working abroad: the countries; each checklist only from official pages, with links and the date they were read. */
@Component({
  selector: 'nr-abroad',
  imports: [RouterLink, Icon],
  styles: STYLES,
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Travailler à l’étranger</h1>
        <p class="b13 c-sec" style="max-width: 720px">Préparez votre départ pays par pays. Chaque étape vient d’un site officiel, avec son lien. Nous n’ajoutons rien que nous n’avons pas vérifié.</p></div></div>
      @if (list(); as l) {
        <div class="ab-grid">
          @for (c of l.countries; track c.code) {
            <a class="card ab-c" [routerLink]="'/app/etranger/' + c.code">
              <svg nrIcon="globe" class="ic-14" aria-hidden="true"></svg>
              <b>{{ c.name }}</b>
              @if (c.steps) {
                <span class="c11 c-sec">{{ c.done }} sur {{ c.steps }} étapes · {{ c.sources }} source{{ c.sources > 1 ? 's' : '' }} officielle{{ c.sources > 1 ? 's' : '' }}</span>
              } @else {
                <span class="c11 c-sec">Pas encore de source vérifiée</span>
              }
            </a>
          }
        </div>
        <p class="c11 c-sec">Sources lues le {{ day(l.checked) }}. Les règles changent : vérifiez toujours sur le site officiel avant une démarche.</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class AbroadPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly day = fmtDay;
  protected readonly list = signal<{ checked: string; countries: CountryRow[] } | null>(null);

  constructor() {
    this.api.get<{ checked: string; countries: CountryRow[] }>('/api/career/abroad').then((l) => this.list.set(l), (e) => {
      this.toast.error(messageOf(e));
      this.list.set({ checked: '', countries: [] });
    });
  }
}

/** One country's checklist: steps by group, each with its official page; what has no checked source is said. */
@Component({
  selector: 'nr-abroad-country',
  imports: [RouterLink, Icon],
  styles: STYLES,
  template: `
    <main class="main">
      <a class="t13" routerLink="/app/etranger">← Tous les pays</a>
      @if (detail(); as d) {
        <div class="ph"><div class="hd"><h1 class="d28">{{ d.country.name }}</h1>
          <p class="b13 c-sec">{{ !d.country.steps.length ? '' : d.done.length ? progress() : 'Cochez les étapes au fur et à mesure.' }} Sources lues le {{ day(d.checked) }}.</p></div></div>
        <div class="cols" style="align-items: flex-start">
          <div class="mc" style="display: flex; flex-direction: column; gap: 16px; min-width: 0">
            @if (!d.country.steps.length) {
              <p class="callout" role="note">Nous n’avons pas encore de source officielle vérifiée pour ce pays. Nous préférons ne rien dire plutôt que deviner :
                consultez le site de l’ambassade du pays en Tunisie.</p>
            }
            @for (g of groups; track g.id) {
              @if (stepsOf(g.id).length) {
                <section class="card" [attr.aria-labelledby]="'h-' + g.id">
                  <h2 class="h16" [id]="'h-' + g.id">{{ g.label }}</h2>
                  @for (s of stepsOf(g.id); track s.id) {
                    <div class="ab-step">
                      <input type="checkbox" [id]="'s-' + s.id" [checked]="d.done.includes(s.id)" (change)="tick(s.id, $any($event.target).checked)" />
                      <div><label class="b13" [for]="'s-' + s.id"><p>{{ s.text }}</p></label>
                        <a [href]="source(s.source)?.url" target="_blank" rel="noopener noreferrer">Source : {{ source(s.source)?.label }}<svg nrIcon="external" class="ic-12"></svg></a></div>
                    </div>
                  }
                </section>
              }
            }
            @if (d.country.missing.length) {
              <p class="c11 c-sec">Pas encore de source vérifiée pour : {{ missing(d.country.missing) }}. Renseignez-vous sur les sites officiels.</p>
            }
            <section class="card" aria-labelledby="h-advice">
              <h2 class="h16" id="h-advice">Pour s’installer <span class="badge bd-n">Conseils, pas des obligations</span></h2>
              @for (a of d.advice; track a.id) {
                <div class="ab-step"><input type="checkbox" [id]="'a-' + a.id" [checked]="d.done.includes('conseil-' + a.id)" (change)="tick('conseil-' + a.id, $any($event.target).checked)" />
                  <label class="b13" [for]="'a-' + a.id"><p>{{ a.text }}</p></label></div>
              }
            </section>
          </div>
          <aside class="sc" style="display: flex; flex-direction: column; gap: 16px">
            <section class="card" aria-labelledby="h-src">
              <h2 class="h16" id="h-src">Sources officielles</h2>
              @for (s of d.country.sources; track s.id) {
                <div class="ab-src"><a [href]="s.url" target="_blank" rel="noopener noreferrer"><b>{{ s.label }}</b><svg nrIcon="external" class="ic-12"></svg></a>
                  <br><span class="c-sec">{{ s.note }}</span></div>
              } @empty {
                <p class="b13 c-sec">Aucune pour le moment.</p>
              }
            </section>
            <section class="card" aria-labelledby="h-tls">
              <h2 class="h16" id="h-tls">Rendez-vous visa : TLScontact, VFS…</h2>
              <p class="b13">{{ d.centres }}</p>
            </section>
            <a class="btn btn-secondary" routerLink="/app/aide">Une question ? Écrivez-nous</a>
          </aside>
        </div>
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class AbroadCountryPage {
  readonly code = input.required<string>();
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly day = fmtDay;
  protected readonly groups = GROUPS;
  protected readonly detail = signal<Detail | null>(null);
  protected readonly error = signal('');
  protected readonly progress = computed(() => {
    const d = this.detail();
    if (!d) return '';
    const done = d.country.steps.filter((s) => d.done.includes(s.id)).length;
    return `${done} sur ${d.country.steps.length} étapes faites.`;
  });

  constructor() {
    setTimeout(() => this.api.get<Detail>(`/api/career/abroad/${this.code()}`).then((d) => this.detail.set(d), (e) => this.error.set(messageOf(e))));
  }

  protected stepsOf(group: string): Step[] {
    return this.detail()?.country.steps.filter((s) => s.group === group) ?? [];
  }

  protected source(id: string): Source | undefined {
    return this.detail()?.country.sources.find((s) => s.id === id);
  }

  protected missing(list: string[]): string {
    return list.map((m) => MISSING[m] ?? m).join(', ');
  }

  protected async tick(step: string, done: boolean): Promise<void> {
    try {
      this.detail.set(await this.api.put<Detail>(`/api/career/abroad/${this.code()}/steps/${step}`, { done }));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }
}
