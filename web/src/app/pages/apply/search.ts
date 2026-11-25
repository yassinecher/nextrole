import { Component, computed, inject, input, output, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay, fmtDayShort, initials } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CompaniesView, Detail, Ranked, SearchView } from './model';
import { pageOf, Pager } from '../../core/pager';

type Zone = 'all' | 'tunisia' | 'world';

/** One offer of the search: its score, where it was found, what the CV does not show. */
@Component({
  selector: 'nr-job-card',
  imports: [RouterLink, Icon],
  template: `
    @let j = job();
    <article class="job card" style="gap: 8px">
      <div class="row between" style="gap: 12px; align-items: flex-start">
        <div style="min-width: 0">
          <h3 class="t14" style="margin: 0">{{ j.title }}</h3>
          <p class="c11 c-sec">{{ where(j.company, j.location) }}{{ j.remote ? ' · à distance' : '' }}</p>
        </div>
        <span class="badge" [class.bd-s]="j.score >= 70" [class.bd-n]="j.score < 70" [attr.aria-label]="j.score + ' % de correspondance'">{{ j.score }}&nbsp;%</span>
      </div>
      <p class="c11 c-sec">Trouvée sur {{ j.source }} · {{ fmtDayShort(j.postedAt ?? j.foundAt) }}</p>
      @if (j.matched.length || j.missing.length) {
        <div class="row wrap" style="gap: 4px">
          @for (m of j.matched; track m) { <span class="chip static">{{ m }}</span> }
          @if (j.missing.length) { <span class="chip static miss">manque : {{ j.missing.join(', ') }}</span> }
        </div>
      }
      <div class="act row wrap" style="gap: 8px">
        @if (j.applicationId) {
          <span class="mine badge bd-s">Dans vos candidatures</span>
          <a class="btn btn-secondary btn-sm" [routerLink]="['/app/candidatures', j.applicationId]">Ouvrir ma candidature<svg nrIcon="arrow-right"></svg></a>
        } @else {
          <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="add.emit(j)">
            @if (busy()) { <span class="spin"></span> } {{ addLabel() }}</button>
        }
        <a class="btn btn-ghost btn-sm" [href]="j.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a>
      </div>
    </article>
  `,
})
export class JobCard {
  readonly job = input.required<Ranked>();
  readonly busy = input(false);
  readonly addLabel = input('Préparer ma candidature');
  readonly add = output<Ranked>();
  protected readonly fmtDayShort = fmtDayShort;

  protected where(...parts: string[]): string {
    return parts.filter(Boolean).join(' · ');
  }
}

abstract class SearchBase {
  protected readonly api = inject(Api);
  protected readonly router = inject(Router);
  protected readonly toast = inject(Toaster);
  protected readonly data = signal<SearchView | null>(null);
  protected readonly error = signal('');
  protected readonly adding = signal('');
  protected readonly fmtDay = fmtDay;

  protected async fetch(zone: Zone, limit: number, page = 0): Promise<void> {
    try {
      this.data.set(await this.api.get<SearchView>('/api/career/search', { zone, limit, page }));
      this.error.set('');
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async add(j: Ranked, open: boolean): Promise<void> {
    this.adding.set(j.id);
    try {
      const d = await this.api.post<Detail>('/api/career/applications', { jobId: j.id });
      if (open) {
        void this.router.navigate(['/app/candidatures', d.id]);
      } else {
        this.toast.ok('Ajoutée à vos candidatures');
        this.data.update((v) => v && { ...v, items: v.items.map((x) => (x.id === j.id ? { ...x, applicationId: d.id } : x)) });
      }
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.adding.set('');
    }
  }
}

/** S02: the offers of the deep search, ranked against the candidate's CV and profile. */
@Component({
  selector: 'nr-job-search',
  imports: [RouterLink, Icon, JobCard, Pager],
  styleUrl: '../../../design/boards/S02-job-search.css',
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Offres</h1>
          <p class="b13 c-sec" style="max-width: 720px">Une recherche approfondie, classée selon vos mots-clés et votre CV. C’est vous qui postulez, depuis votre messagerie ou le site de l’offre.</p></div>
        <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="kanban"></svg>Mes candidatures</a>
      </div>
      <div class="seg" role="tablist" aria-label="Offres ou entreprises">
        <button type="button" role="tab" [attr.aria-selected]="view() === 'offers'" [class.is-active]="view() === 'offers'" (click)="show('offers')">Offres trouvées</button>
        <button type="button" role="tab" [attr.aria-selected]="view() === 'companies'" [class.is-active]="view() === 'companies'" (click)="show('companies')">Entreprises</button>
        <button type="button" role="tab" [attr.aria-selected]="view() === 'google'" [class.is-active]="view() === 'google'" (click)="show('google')">Recherches Google</button>
      </div>
      @if (view() === 'google') {
        <section class="card" aria-labelledby="h-hidden" style="display: flex; flex-direction: column; gap: 12px">
          <div><h2 class="h16" id="h-hidden">Offres cachées</h2>
            <p class="b13 c-sec">Les offres qui ne passent pas par les sites d’emploi. Chaque lien ouvre Google dans un nouvel onglet : c’est vous qui cherchez, nextrole n’y va pas.</p></div>
          @if (!keywords().length) {
            <p class="callout">Ajoutez le poste visé et vos compétences dans <a routerLink="/app/profil">votre profil</a> : les recherches s’en servent.</p>
          }
          @for (g of searches(); track g.label) {
            <div class="row between wrap" style="gap: 12px; padding: 10px 0; border-top: 1px solid #e4e7e3">
              <div style="min-width: 0; flex: 1 1 320px"><b class="t13">{{ g.label }}</b>
                <p class="c11 c-sec" style="margin: 2px 0 0; font-family: ui-monospace, monospace; overflow-wrap: anywhere">{{ g.query }}</p></div>
              <a class="btn btn-secondary btn-sm" [href]="g.url" target="_blank" rel="noopener noreferrer">Ouvrir dans Google<svg nrIcon="arrow-up-right"></svg></a>
            </div>
          }
        </section>
        @if (keywords().length) {
          <section class="card" aria-labelledby="h-gjobs" style="display: flex; flex-direction: column; gap: 10px">
            <div><h2 class="h16" id="h-gjobs">Google Jobs</h2>
              <p class="b13 c-sec">Rassemble LinkedIn, Indeed, Bayt… Une recherche par mot-clé, à Tunis.</p></div>
            <div class="row wrap" style="gap: 8px">
              @for (k of keywords(); track k) {
                <a class="chip" [href]="jobsUrl(k)" target="_blank" rel="noopener noreferrer">{{ k }}<svg nrIcon="arrow-up-right"></svg></a>
              }
            </div>
          </section>
          <section class="card" aria-labelledby="h-lijobs" style="display: flex; flex-direction: column; gap: 10px">
            <div><h2 class="h16" id="h-lijobs">LinkedIn Emplois</h2>
              <p class="b13 c-sec">Les offres LinkedIn en Tunisie, des 7 derniers jours. Le lien ouvre LinkedIn dans votre navigateur : nextrole n’y va pas.</p></div>
            <div class="row wrap" style="gap: 8px">
              @for (k of keywords(); track k) {
                <a class="chip" [href]="linkedinUrl(k)" target="_blank" rel="noopener noreferrer">{{ k }}<svg nrIcon="arrow-up-right"></svg></a>
              }
            </div>
          </section>
        }
      } @else if (view() === 'companies') {
        @if (companies(); as c) {
          <p class="b13"><b>{{ c.total }} entreprise(s)</b><span class="c-sec">, apprises des offres qui vous correspondent. Meilleure correspondance d’abord.</span></p>
          <div style="display: flex; flex-direction: column; gap: 10px">
            @for (co of pageOf(c.items, companyPage(), pageSize); track co.name) {
              <details class="card">
                <summary class="row between" style="cursor: pointer; gap: 12px">
                  <span class="row" style="gap: 10px"><span class="av av-s" aria-hidden="true">{{ initials(co.name) }}</span>
                    <span class="b13"><b>{{ co.name }}</b><br><span class="c11 c-sec">{{ co.location || (co.zone === 'world' ? 'À distance' : 'Tunisie') }}</span></span></span>
                  <span class="row" style="gap: 8px"><span class="badge">{{ co.offers }} offre(s)</span><span class="badge bd-s">{{ co.bestScore }} %</span></span>
                </summary>
                <div style="display: flex; flex-direction: column; gap: 10px; margin-top: 12px">
                  @for (j of co.top; track j.id) {
                    <nr-job-card [job]="j" [busy]="adding() === j.id" (add)="add($event, true)" />
                  }
                </div>
              </details>
            } @empty {
              <div class="card"><p class="b13">Pas encore d’entreprise. Elles apparaissent avec les offres trouvées par la recherche.</p></div>
            }
          </div>
          <nr-pager [total]="c.items.length" [size]="pageSize" [(page)]="companyPage" label="Pages des entreprises" />
          <p class="c11 c-sec">Le radar n’apprend que des offres publiées. Il ne visite pas les sites des entreprises et ne devine aucune adresse e-mail.</p>
        } @else if (!error()) {
          <div class="loading"><span class="spin"></span>Chargement…</div>
        }
      } @else {
      <div class="row wrap between" style="gap: 12px">
        <div class="seg" role="group" aria-label="Où chercher">
          <button type="button" [class.is-active]="zone() === 'all'" (click)="go('all')">Tunisie et monde</button>
          <button type="button" [class.is-active]="zone() === 'tunisia'" (click)="go('tunisia')">Tunisie</button>
          <button type="button" [class.is-active]="zone() === 'world'" (click)="go('world')">Monde (à distance)</button>
        </div>
        @if (data(); as d) {
          <span class="c11 c-sec">@if (d.lastRun) { Dernière recherche le {{ fmtDay(d.lastRun) }} } @else { Pas encore de recherche }</span>
        }
      </div>
      @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      @if (data(); as d) {
        <p class="b13"><b>{{ d.total }} offre(s)</b>, classées selon votre CV
          @if (d.keywords.length) { <span class="c-sec"> · mots-clés : {{ d.keywords.join(', ') }}</span> }
          @else { <span class="c-sec"> · ajoutez le poste visé dans <a routerLink="/app/profil">votre profil</a> pour trier les offres.</span> }</p>
        <div class="grid2" style="gap: 12px">
          @for (j of d.items; track j.id) {
            <nr-job-card [job]="j" [busy]="adding() === j.id" (add)="add($event, true)" />
          } @empty {
            <div class="card"><p class="b13">Aucune offre pour l’instant. La recherche est partagée par tous les membres et passe régulièrement : revenez bientôt, ou collez une offre dans <a routerLink="/app/candidatures">Mes candidatures</a>.</p></div>
          }
        </div>
        <nr-pager [total]="d.total" [size]="pageSize" [page]="page()" (pageChange)="goPage($event)" label="Pages des offres" />
      } @else if (!error()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      }
      }
    </main>
  `,
})
export class JobSearch extends SearchBase {
  protected readonly zone = signal<Zone>('all');
  protected readonly view = signal<'offers' | 'companies' | 'google'>('offers');
  /** The search's keywords (target and skills), at most six for the queries. */
  protected readonly keywords = computed(() => (this.data()?.keywords ?? []).slice(0, 6));
  /** S12: searches the user opens in Google themself (no automatic traffic). */
  protected readonly searches = computed(() => {
    const k = this.keywords();
    if (!k.length) return [];
    const any = '(' + k.map((w) => (/\s/.test(w) ? `"${w}"` : w)).join(' OR ') + ')';
    const list: { label: string; query: string; when: string }[] = [
      { label: 'Posts LinkedIn « on recrute » (7 jours)', query: `site:linkedin.com/posts (recrute OR recrutons OR "nous recrutons") ${any} Tunisie`, when: 'qdr:w' },
      { label: 'Groupes et pages Facebook (7 jours)', query: `site:facebook.com (recrute OR recrutons OR "offre d'emploi") ${any} Tunisie`, when: 'qdr:w' },
      { label: 'Pages carrières des entreprises', query: `(site:jobs.lever.co OR site:boards.greenhouse.io OR site:apply.workable.com OR site:jobs.ashbyhq.com) ${any} (Tunisia OR remote)`, when: '' },
      { label: 'Offres publiées en PDF (30 jours)', query: `("offre d'emploi" OR "avis de recrutement") ${any} Tunisie filetype:pdf`, when: 'qdr:m' },
      { label: 'Adresses de recrutement publiées (30 jours)', query: `("rh@" OR "recrutement@" OR "careers@") ${any} (Tunis OR Sfax OR Sousse)`, when: 'qdr:m' },
    ];
    return list.map((g) => ({ ...g, url: 'https://www.google.com/search?q=' + encodeURIComponent(g.query) + (g.when ? '&tbs=' + g.when : '') }));
  });

  /** LinkedIn's own job search, opened by the user: Tunisia, last 7 days. */
  protected linkedinUrl(k: string): string {
    return 'https://www.linkedin.com/jobs/search/?keywords=' + encodeURIComponent(k) + '&location=' + encodeURIComponent('Tunisie') + '&f_TPR=r604800';
  }

  protected jobsUrl(k: string): string {
    return 'https://www.google.com/search?ibp=htl;jobs&q=' + encodeURIComponent(k + ' Tunis');
  }
  protected readonly companies = signal<CompaniesView | null>(null);
  protected readonly initials = initials;
  protected readonly pageOf = pageOf;
  protected readonly pageSize = 20;
  protected readonly page = signal(0);
  protected readonly companyPage = signal(0);

  protected goPage(p: number): void {
    this.page.set(p);
    void this.fetch(this.zone(), this.pageSize, p);
  }

  protected async show(v: 'offers' | 'companies' | 'google'): Promise<void> {
    this.view.set(v);
    if (v === 'companies' && !this.companies()) {
      try {
        this.companies.set(await this.api.get<CompaniesView>('/api/career/search/companies'));
        this.error.set('');
      } catch (e) {
        this.error.set(messageOf(e));
      }
    }
  }

  constructor() {
    super();
    void this.fetch('all', this.pageSize);
  }

  protected go(z: Zone): void {
    this.zone.set(z);
    this.page.set(0);
    this.data.set(null);
    void this.fetch(z, this.pageSize);
  }
}

/** S25: step 3 of the start, the first offers for the new profile. */
@Component({
  selector: 'nr-first-offers',
  imports: [RouterLink, Icon, JobCard],
  styleUrl: '../../../design/boards/S25-onboarding-offers.css',
  template: `
    <main class="main" style="max-width: 1040px; margin: 0 auto">
      <span class="ov c-brand">Étape 3 sur 3</span>
      <div class="ph"><div class="hd"><h1 class="d28">Vos premières offres</h1>
        <p class="b13 c-sec">Classées selon votre nouveau profil. Ajoutez celles qui vous intéressent : la plateforme prépare un CV et une lettre pour chacune.</p></div></div>
      @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      <div class="cols" style="align-items: flex-start">
        <div class="mc" style="display: flex; flex-direction: column; gap: 12px; min-width: 0">
          @if (data(); as d) {
            @for (j of d.items; track j.id) {
              <nr-job-card [job]="j" [busy]="adding() === j.id" addLabel="Ajouter à mes candidatures" (add)="add($event, false)" />
            } @empty {
              <div class="card"><p class="b13">Pas encore d’offre pour votre profil. La recherche passe régulièrement : vous les trouverez dans Offres.</p></div>
            }
          } @else if (!error()) {
            <div class="loading"><span class="spin"></span>Chargement…</div>
          }
        </div>
        <aside class="sc" style="display: flex; flex-direction: column; gap: 16px; min-width: 0">
          <section class="card why" aria-labelledby="h-why">
            <h2 class="h16" id="h-why">Pourquoi ces offres ?</h2>
            <p class="b13 c-sec">Leur titre est proche du poste que vous visez. Le pourcentage dit quelle part des compétences demandées votre CV montre.</p>
          </section>
          <section class="card" aria-labelledby="h-ready">
            <h2 class="h16" id="h-ready">Votre espace est prêt</h2>
            <p class="b13 c-sec">Rien n’est envoyé à votre place. C’est vous qui postulez, depuis votre messagerie ou le site de l’offre.</p>
            <a class="btn btn-primary" routerLink="/app">Aller à mon espace<svg nrIcon="arrow-right"></svg></a>
            <a class="btn btn-secondary" routerLink="/app/profil/cv"><svg nrIcon="file-text"></svg>Voir mon CV</a>
            <a class="btn btn-ghost" routerLink="/app/candidatures">Mes candidatures</a>
          </section>
        </aside>
      </div>
    </main>
  `,
})
export class FirstOffers extends SearchBase {
  constructor() {
    super();
    void this.fetch('all', 6);
  }
}
