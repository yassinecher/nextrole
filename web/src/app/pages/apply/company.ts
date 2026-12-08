import { Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDay, initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CONTRACT_LABEL, COUNTRY_LABEL, CompanyPage, Contract, Detail, Insight, MODE_LABEL, Ranked } from './model';
import { JobCard } from './search';

/**
 * An employer's page (sprint phase 3): only what its public offers, found on the sites nextrole may read, say about it.
 * No visit to the company's own site, no guessed e-mail, nothing about the people who work there.
 */
@Component({
  selector: 'nr-company',
  imports: [RouterLink, Icon, JobCard],
  styles: `
    .cp-head { display: flex; flex-wrap: wrap; align-items: center; gap: 16px; }
    .cp-head h1 { margin: 0; overflow-wrap: anywhere; }
    .cp-facts { display: grid; grid-template-columns: repeat(auto-fill, minmax(200px, 1fr)); gap: 14px 24px; }
    .cp-facts dt { font: 600 12px/16px var(--font); color: var(--text-secondary); }
    .cp-facts dd { margin: 2px 0 0; font: 400 14px/20px var(--font); color: var(--text-primary); }
    .cp-list { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
    @media (max-width: 760px) { .cp-list { grid-template-columns: 1fr; } }
  `,
  template: `
    <main class="main">
      <a class="btn btn-ghost btn-sm" routerLink="/app/offres" style="align-self: flex-start"><svg nrIcon="arrow-left"></svg>Offres</a>
      @if (page(); as c) {
        <section class="card" aria-labelledby="h-co" style="display: flex; flex-direction: column; gap: 18px">
          <div class="cp-head">
            <span class="av av-l" aria-hidden="true">{{ initials(c.name) }}</span>
            <div style="min-width: 0">
              <h1 class="d28" id="h-co">{{ c.name }}</h1>
              <p class="b13 c-sec">{{ plural(c.offers, 'offre trouvée', 'offres trouvées') }} ces dernières semaines</p>
            </div>
          </div>
          <dl class="cp-facts" style="margin: 0">
            @if (c.places.length) { <div><dt>Lieux</dt><dd>{{ c.places.join(', ') }}</dd></div> }
            @if (c.countries.length) { <div><dt>Pays</dt><dd>{{ countries(c) }}</dd></div> }
            @if (c.contracts.length) { <div><dt>Contrats proposés</dt><dd>{{ contracts(c) }}</dd></div> }
            @if (c.modes.length) { <div><dt>Mode de travail</dt><dd>{{ modes(c) }}</dd></div> }
            <div><dt>Publiée sur</dt><dd>{{ c.sources.join(', ') }}</dd></div>
            @if (c.firstSeen) { <div><dt>Vue pour la première fois</dt><dd>{{ fmtDay(c.firstSeen) }}</dd></div> }
          </dl>
        </section>
        <h2 class="h16" style="margin: 0">Ses offres</h2>
        <div class="cp-list">
          @for (j of c.items; track j.id) {
            <nr-job-card [job]="j" [busy]="adding() === j.id" [explaining]="explaining() === j.id" (add)="add($event)" (explain)="explain($event)" />
          }
        </div>
        <p class="c11 c-sec">Cette page ne montre que ce que disent les offres publiées. nextrole ne visite pas le site de l’entreprise et ne cherche pas ses employés.</p>
      } @else if (missing()) {
        <div class="card empty" role="status">
          <h1 class="h16">Pas d’offre de cette entreprise en ce moment</h1>
          <p class="b13 c-sec">Ses offres ont peut-être expiré. Elle reviendra ici si elle publie à nouveau.</p>
          <a class="btn btn-primary btn-sm" routerLink="/app/offres">Voir les offres</a>
        </div>
      } @else if (error()) {
        <div class="card" role="alert" style="display: flex; flex-direction: column; gap: 10px; align-items: flex-start">
          <h1 class="h16">La page n’a pas pu être chargée</h1>
          <p class="b13 c-sec">{{ error() }}</p>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()"><svg nrIcon="refresh"></svg>Réessayer</button>
        </div>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class CompanyPageView {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  private readonly route = inject(ActivatedRoute);
  protected readonly page = signal<CompanyPage | null>(null);
  protected readonly missing = signal(false);
  protected readonly error = signal('');
  protected readonly adding = signal('');
  protected readonly explaining = signal('');
  protected readonly initials = initials;
  protected readonly plural = plural;
  protected readonly fmtDay = fmtDay;
  private slug = '';

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((m) => {
      this.slug = m.get('slug') ?? '';
      void this.load();
    });
  }

  protected async load(): Promise<void> {
    this.page.set(null);
    this.missing.set(false);
    this.error.set('');
    try {
      this.page.set(await this.api.get<CompanyPage>('/api/career/search/companies/' + encodeURIComponent(this.slug)));
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) this.missing.set(true);
      else this.error.set(messageOf(e));
    }
  }

  protected countries(c: CompanyPage): string {
    return c.countries.map((x) => COUNTRY_LABEL[x] ?? x).join(', ');
  }

  protected contracts(c: CompanyPage): string {
    return c.contracts.map((x) => CONTRACT_LABEL[x as Contract] ?? x).join(', ');
  }

  protected modes(c: CompanyPage): string {
    return c.modes.map((x) => MODE_LABEL[x] ?? x).join(', ');
  }

  protected async explain(j: Ranked): Promise<void> {
    this.explaining.set(j.id);
    try {
      const r = await this.api.post<Insight>(`/api/career/search/${j.id}/insight`, {});
      this.page.update((p) => p && { ...p, items: p.items.map((x) => (x.id === j.id ? { ...x, summary: r.summary, why: r.why, needsProfile: r.needsProfile } : x)) });
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.explaining.set('');
    }
  }

  protected async add(j: Ranked): Promise<void> {
    this.adding.set(j.id);
    try {
      const d = await this.api.post<Detail>('/api/career/applications', { jobId: j.id });
      void this.router.navigate(['/app/candidatures', d.id]);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.adding.set('');
    }
  }
}
