import { Component, inject, input, output, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay, fmtDayShort } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Detail, Ranked, SearchView } from './model';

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

  protected async fetch(zone: Zone, limit: number): Promise<void> {
    try {
      this.data.set(await this.api.get<SearchView>('/api/career/search', { zone, limit }));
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
  imports: [RouterLink, Icon, JobCard],
  styleUrl: '../../../design/boards/S02-job-search.css',
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Offres</h1>
          <p class="b13 c-sec" style="max-width: 720px">Une recherche approfondie, classée selon vos mots-clés et votre CV. C’est vous qui postulez, depuis votre messagerie ou le site de l’offre.</p></div>
        <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="kanban"></svg>Mes candidatures</a>
      </div>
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
      } @else if (!error()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class JobSearch extends SearchBase {
  protected readonly zone = signal<Zone>('all');

  constructor() {
    super();
    void this.fetch('all', 60);
  }

  protected go(z: Zone): void {
    this.zone.set(z);
    this.data.set(null);
    void this.fetch(z, 60);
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
