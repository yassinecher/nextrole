import { Component, DestroyRef, computed, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, ParamMap, Router, RouterLink } from '@angular/router';
import { Api, Params, messageOf } from '../../core/api';
import { fmtDay, initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CONTRACT_LABEL, COUNTRY_LABEL, CompaniesView, Contract, Detail, EXP_LABEL, Facet, Insight, LANG_LABEL, MODE_LABEL, Ranked, SearchView, companySlug, scored } from './model';
import { Pager } from '../../core/pager';
import { offerDate } from './dates';
import { FilterMenu, FilterOption } from './filter-menu';
import { CompanyLook } from './company-look';
import { OfferContact } from './contact';
import { AutoItem } from './auto-item';
import { API as AUTO_API, Item as AutoItemView, LEFT } from './auto-model';

type Zone = 'all' | 'tunisia' | 'world';

const CARD_STYLES = `
  .jc { display: flex; flex-direction: column; gap: 10px; padding: 18px 20px; }
  .jc-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
  .jc h3 { margin: 0; font: 600 15px/21px var(--font); color: var(--text-primary); overflow-wrap: anywhere; }
  .jc .co { margin: 2px 0 0; font: 400 13px/18px var(--font); color: var(--text-secondary); }
  .jc .co b { font-weight: 600; color: var(--text-primary); }
  .tags { display: flex; flex-wrap: wrap; gap: 6px; }
  .tag { display: inline-flex; align-items: center; gap: 4px; height: 24px; padding: 0 8px; border-radius: var(--r-sm);
    background: var(--bg-muted); color: var(--text-primary); font: 600 12px/16px var(--font); }
  .tag.soft { font-weight: 500; color: var(--text-secondary); }
  .tag.done { background: var(--bg-success); color: var(--text-brand); }
  .why { margin: 0; font: 400 13px/19px var(--font); color: var(--text-primary); display: -webkit-box; -webkit-line-clamp: 1;
    -webkit-box-orient: vertical; overflow: hidden; }
  .why b { font-weight: 600; }
  .sum { margin: 0; font: 400 13px/19px var(--font); color: var(--text-secondary); display: -webkit-box; -webkit-line-clamp: 2;
    -webkit-box-orient: vertical; overflow: hidden; }
  .meta { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; font: 400 12px/16px var(--font); color: var(--text-secondary); }
  .meta time { font-weight: 600; color: var(--text-primary); }
  .meta a { color: var(--text-secondary); }
  .acts { display: flex; flex-wrap: wrap; gap: 8px; margin-top: auto; padding-top: 2px; }
  .score { flex: none; }
  .co a { color: inherit; text-decoration: underline; text-decoration-color: var(--border-strong); text-underline-offset: 2px; }
  .co a:hover { text-decoration-color: currentColor; }
  .xp { font: 400 13px/19px var(--font); }
  .xp summary { cursor: pointer; width: fit-content; font-weight: 600; color: var(--text-brand); }
  .xp ul { margin: 8px 0 0; padding-inline-start: 18px; display: flex; flex-direction: column; gap: 2px; }
  .xp .sk { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
  .tag.ok { background: var(--bg-success); color: var(--text-brand); }
  .tag.miss { background: none; border: 1px dashed var(--border-strong); color: var(--text-secondary); }
  .aside { margin: 0; padding: 8px 10px; border-radius: var(--r-sm); background: var(--bg-warning, #fff7e6); font: 400 12px/17px var(--font); color: var(--text-primary); }
  .aside b { font-weight: 600; }
`;

/** One offer, as job sites show it: title, company and city, contract and remote, date, source, why it fits. */
@Component({
  selector: 'nr-job-card',
  imports: [RouterLink, Icon, OfferContact],
  styles: CARD_STYLES,
  template: `
    @let j = job();
    @let d = date(j);
    <article class="jc card">
      <div class="jc-top">
        <div style="min-width: 0">
          <h3>{{ j.title }}</h3>
          <p class="co">@if (j.company) { @if (slug(j.company); as s) { <a [routerLink]="['/app/entreprises', s]"><b>{{ j.company }}</b></a> } @else { <b>{{ j.company }}</b> } }@if (j.company && j.location) { · }{{ j.location }}</p>
        </div>
        @if (scored(j)) { <span class="badge score" [class.bd-s]="j.score >= 70" [class.bd-n]="j.score < 70"
              [attr.title]="j.score + ' % des compétences demandées sont dans votre CV'"
              [attr.aria-label]="j.score + ' % de correspondance avec votre CV'">{{ j.score }}&nbsp;%</span> }
      </div>
      <div class="tags">
        @for (c of j.contracts ?? []; track c) { <span class="tag">{{ contractLabel[c] }}</span> }
        @empty { <span class="tag soft">Contrat non précisé</span> }
        @if (j.facts?.mode; as m) { <span class="tag">@if (m !== 'onsite') { <svg nrIcon="home" class="ic-12"></svg> }{{ modeLabel[m] }}</span> }
        @else if (j.remote) { <span class="tag"><svg nrIcon="home" class="ic-12"></svg>Télétravail</span> }
        @if (j.facts?.country; as c) { @if (c !== 'TN') { <span class="tag soft">{{ countryLabel[c] ?? c }}</span> } }
        @if (j.facts?.minYears != null) { <span class="tag soft">{{ j.facts!.minYears }}&nbsp;an{{ j.facts!.minYears! > 1 ? 's' : '' }} d’exp.</span> }
        @if (j.facts?.salary; as sal) { <span class="tag soft">{{ sal }}</span> }
        @if (j.facts?.sponsorship) { <span class="tag soft">Visa sponsorisé</span> }
        @if (j.facts?.relocation) { <span class="tag soft">Aide au déménagement</span> }
        @if (j.applicationId) { <span class="tag done"><svg nrIcon="check" class="ic-12"></svg>Déjà postulé</span> }
      </div>
      @if (j.why) {
        <p class="why" [attr.title]="j.why"><b>Pourquoi elle vous va :</b> {{ j.why }}</p>
      } @else if (j.matched.length) {
        <p class="why" [attr.title]="reason(j)"><b>Pour vous :</b> {{ reason(j) }}</p>
      } @else if (j.needsProfile) {
        <p class="why">Remplissez <a routerLink="/app/profil">votre profil</a> pour savoir pourquoi elle vous va.</p>
      }
      @if (j.left && j.left !== 'title' && !j.applicationId) {
        <p class="aside"><b>Mise de côté par vos candidatures automatiques : {{ leftLabel[j.left] ?? j.left }}.</b>@if (j.leftWhy) { {{ j.leftWhy }} } Vous pouvez quand même postuler.</p>
      }
      @if (j.summary) { <p class="sum" [attr.title]="j.summary">{{ j.summary }}</p> }
      @if (j.explain?.length) {
        <details class="xp">
          <summary>@if (scored(j)) { Pourquoi {{ j.score }}&nbsp;% ? } @else { Ce qui compte pour vous }</summary>
          <ul>@for (l of j.explain; track l) { <li>{{ l }}</li> }</ul>
          @if (j.matched.length || j.missing.length) {
            <div class="sk" aria-label="Compétences de l’offre">
              @for (s of j.matched; track s) { <span class="tag ok"><svg nrIcon="check" class="ic-12"></svg>{{ s }}</span> }
              @for (s of j.missing; track s) { <span class="tag miss" [attr.title]="'Pas encore dans votre CV'">{{ s }}</span> }
            </div>
          }
        </details>
      }
      <div class="meta">
        <time [attr.datetime]="d.iso" [attr.title]="d.title">{{ d.label }}</time>
        <span>{{ sites(j) }}</span>
        @if (j.validThrough) { <span>Jusqu’au {{ fmtDay(j.validThrough) }}</span> }
      </div>
      <div class="acts">
        @if (j.applicationId) {
          <a class="btn btn-secondary btn-sm" [routerLink]="['/app/candidatures', j.applicationId]">Ouvrir ma candidature<svg nrIcon="arrow-right"></svg></a>
        } @else {
          <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="add.emit(j)">
            @if (busy()) { <span class="spin"></span> } {{ addLabel() }}</button>
        }
        <a class="btn btn-ghost btn-sm" [href]="j.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a>
        <button class="btn btn-ghost btn-sm" type="button" [attr.aria-label]="'Contact de recrutement : ' + j.title" (click)="contact.set(true)"><svg nrIcon="mail"></svg>Contact</button>
        @if (!j.summary || (!j.why && !j.needsProfile)) {
          <button class="btn btn-ghost btn-sm" type="button" [disabled]="explaining()" (click)="explain.emit(j)">
            @if (explaining()) { <span class="spin"></span> } @else { <svg nrIcon="sparkle"></svg> }{{ j.summary ? 'Pourquoi elle me va ?' : 'Résumé IA' }}</button>
        }
      </div>
    </article>
    @if (contact()) { <nr-offer-contact [jobId]="j.id" (closed)="contact.set(false)" /> }
  `,
})
export class JobCard {
  readonly job = input.required<Ranked>();
  readonly busy = input(false);
  readonly addLabel = input('Préparer ma candidature');
  readonly add = output<Ranked>();
  /** The AI's summary and « pourquoi elle vous va »: asked once, then kept on the server. */
  readonly explain = output<Ranked>();
  readonly explaining = input(false);
  protected readonly contact = signal(false);
  protected readonly fmtDay = fmtDay;
  protected readonly contractLabel = CONTRACT_LABEL;
  protected readonly modeLabel = MODE_LABEL;
  protected readonly countryLabel = COUNTRY_LABEL;
  protected readonly leftLabel = LEFT;
  protected readonly scored = scored;
  protected readonly slug = companySlug;
  protected readonly date = (j: Ranked) => offerDate(j);

  /** « Keejob », or « Keejob, aussi sur LinkedIn »: every site that publishes the offer. */
  protected sites(j: Ranked): string {
    const names = j.links?.length ? j.links.map((l) => l.source) : [j.source];
    return names.length > 1 ? `${names[0]}, aussi sur ${names.slice(1).join(' et ')}` : names[0];
  }

  /** Without the AI: what the CV already shows, then what it lacks. */
  protected reason(j: Ranked): string {
    const has = j.matched.length ? 'vous avez ' + j.matched.join(', ') : '';
    const lacks = j.missing.length ? 'il manque ' + j.missing.join(', ') : '';
    return [has, lacks].filter(Boolean).join(' ; ');
  }
}

abstract class SearchBase {
  protected readonly api = inject(Api);
  protected readonly router = inject(Router);
  protected readonly toast = inject(Toaster);
  protected readonly data = signal<SearchView | null>(null);
  protected readonly error = signal('');
  protected readonly loading = signal(false);
  private asked = 0;
  protected readonly adding = signal('');
  protected readonly explaining = signal('');
  protected readonly companies = signal<CompaniesView | null>(null);
  protected readonly fmtDay = fmtDay;

  protected async fetch(zone: Zone, limit: number, page = 0, contract = 'all', q = '', more: Params = {}): Promise<void> {
    const mine = ++this.asked;
    this.loading.set(true);
    try {
      const view = await this.api.get<SearchView>('/api/career/search', { zone, contract, limit, page, ...(q ? { q } : {}), ...more });
      if (mine !== this.asked) return; // a newer search was asked since
      this.data.set(view);
      this.error.set('');
    } catch (e) {
      if (mine === this.asked) this.error.set(messageOf(e));
    } finally {
      if (mine === this.asked) this.loading.set(false);
    }
  }

  /** Asks the AI once for this offer; the answer is kept on the server and shown on every visit. */
  protected async explain(j: Ranked): Promise<void> {
    this.explaining.set(j.id);
    try {
      const r = await this.api.post<Insight>(`/api/career/search/${j.id}/insight`, {});
      const patch = (x: Ranked): Ranked => (x.id === j.id ? { ...x, summary: r.summary, why: r.why, needsProfile: r.needsProfile } : x);
      this.data.update((v) => v && { ...v, items: v.items.map(patch) });
      this.companies.update((c) => c && { ...c, items: c.items.map((co) => ({ ...co, top: co.top.map(patch) })) });
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.explaining.set('');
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

/** The filters of the offers page, as they are in the address (back button, shareable link). */
interface Filters {
  q: string; ou: string; date: string; contrat: string; teletravail: string; ville: string; source: string;
  pays: string; mode: string; exp: string; langue: string; competence: string; plus: string; tri: string; page: number;
}
const NO_FILTERS: Filters = {
  q: '', ou: '', date: '', contrat: '', teletravail: '', ville: '', source: '', pays: '', mode: '', exp: '', langue: '', competence: '', plus: '',
  tri: '', page: 0,
};
/** « Indiqué dans l’offre »: one fact the offer states, sent as the server's flag. */
const PLUS_LABEL: Record<string, string> = { salaire: 'Salaire indiqué', visa: 'Visa sponsorisé', demenagement: 'Aide au déménagement' };
const PLUS_PARAM: Record<string, string> = { salaire: 'salary', visa: 'sponsorship', demenagement: 'relocation' };
const DATE_LABEL: Record<string, string> = { '1': 'Dernières 24 h', '3': '3 derniers jours', '7': '7 derniers jours', '30': '30 derniers jours' };
const MENUS = ['date', 'contrat', 'teletravail', 'ville', 'source', 'pays', 'mode', 'exp', 'langue', 'competence', 'plus'] as const;

/** S02: the offers of the deep search, with a search bar and filters as on usual job sites. */
@Component({
  selector: 'nr-job-search',
  imports: [FormsModule, RouterLink, Icon, JobCard, Pager, FilterMenu, CompanyLook, AutoItem],
  styleUrl: '../../../design/boards/S02-job-search.css',
  styles: `
    .bar { display: grid; grid-template-columns: minmax(0, 3fr) minmax(0, 2fr) auto; gap: 8px; padding: 12px; }
    .bar .input { min-height: 44px; background: var(--bg-surface, #fff); }
    .bar .btn { height: 44px; }
    .filters { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .clear { border: 0; background: none; padding: 6px 4px; font: 600 13px/16px var(--font); color: var(--text-brand); cursor: pointer; text-decoration: underline; }
    .head { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px 16px; }
    .head h2 { margin: 0; font: 600 16px/22px var(--font); }
    .head .sel select { height: 36px; }
    .sortl { display: inline-flex; align-items: center; gap: 8px; font: 400 13px/18px var(--font); color: var(--text-secondary); }
    .list { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
    .list.wait { opacity: .55; transition: opacity .15s .15s; }
    .part { grid-column: 1 / -1; padding: 8px 0 0; }
    .part h2 { margin: 0; font: 600 16px/22px var(--font); }
    .part p { margin: 2px 0 0; font: 400 13px/18px var(--font); color: var(--text-secondary); }
    .reco { display: flex; flex-direction: column; gap: 12px; border-color: var(--border-brand); }
    .state { display: flex; flex-direction: column; align-items: flex-start; gap: 10px; padding: 24px; }
    .state h3 { margin: 0; font: 600 15px/21px var(--font); }
    .skel { height: 168px; border-radius: var(--r-lg); background: linear-gradient(90deg, var(--bg-muted) 0%, var(--bg-subtle, #f6f7f5) 50%, var(--bg-muted) 100%);
      background-size: 200% 100%; animation: shimmer 1.2s infinite linear; }
    @keyframes shimmer { from { background-position: 200% 0; } to { background-position: -200% 0; } }
    .mobile-only { display: none; }
    .sheet-bg { position: fixed; inset: 0; z-index: 60; background: var(--bg-scrim, rgba(0, 0, 0, .4)); }
    .sheet { position: fixed; inset-inline-start: 0; inset-inline-end: 0; bottom: 0; z-index: 61; max-height: 86vh; overflow-y: auto; padding: 16px 16px 0;
      background: var(--bg-surface, #fff); border-radius: var(--r-xl) var(--r-xl) 0 0; box-shadow: var(--sh-overlay); }
    .sheet header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; }
    .sheet header h2 { margin: 0; font: 600 17px/24px var(--font); }
    .sheet fieldset { border: 0; border-top: 1px solid var(--border-default); margin: 0; padding: 14px 0; }
    .sheet legend { float: inline-start; width: 100%; padding: 0; margin-bottom: 8px; font: 600 14px/20px var(--font); }
    .opts { clear: both; display: flex; flex-wrap: wrap; gap: 8px; }
    .opt { display: inline-flex; align-items: center; gap: 6px; min-height: 36px; padding: 0 12px; border: 1px solid var(--border-strong);
      border-radius: var(--r-full); background: none; font: 500 13px/16px var(--font); color: var(--text-primary); cursor: pointer; }
    .opt[aria-pressed='true'] { background: var(--bg-brand-soft); border-color: var(--border-brand); color: var(--text-brand); font-weight: 600; }
    .opt .n { color: var(--text-secondary); font-weight: 400; }
    .sheet footer { position: sticky; bottom: 0; display: flex; gap: 8px; padding: 12px 0 16px; background: var(--bg-surface, #fff);
      border-top: 1px solid var(--border-default); }
    .sheet footer .btn { flex: 1; }
    @media (max-width: 760px) {
      .bar { grid-template-columns: 1fr; }
      .list { grid-template-columns: 1fr; }
      .desk-only { display: none; }
      .mobile-only { display: inline-flex; }
    }
  `,
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Offres</h1>
          <p class="b13 c-sec" style="max-width: 720px">Les offres des sites d’emploi, réunies et classées selon votre CV. C’est vous qui postulez, sur le site de l’offre ou par e-mail.</p></div>
        <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="kanban"></svg>Mes candidatures</a>
      </div>
      <div class="seg" role="tablist" aria-label="Offres ou entreprises">
        <button type="button" role="tab" [attr.aria-selected]="view() === 'offers'" [class.is-active]="view() === 'offers'" (click)="show('offers')">Offres</button>
        <button type="button" role="tab" [attr.aria-selected]="view() === 'recommended'" [class.is-active]="view() === 'recommended'" (click)="show('recommended')">Recommandées@if (recommended()?.length) { ({{ recommended()!.length }}) }</button>
        <button type="button" role="tab" [attr.aria-selected]="view() === 'companies'" [class.is-active]="view() === 'companies'" (click)="show('companies')">Entreprises</button>
        <button type="button" role="tab" [attr.aria-selected]="view() === 'google'" [class.is-active]="view() === 'google'" (click)="show('google')">Recherches Google</button>
      </div>
      @if (view() === 'recommended') {
        <section class="card" aria-labelledby="h-reco" style="display: flex; flex-direction: column; gap: 12px">
          <div><h2 class="h16" id="h-reco">Recommandées pour vous</h2>
            <p class="b13 c-sec">Des offres qui vont avec votre profil, mais sans adresse e-mail publique : elles ne peuvent pas partir en automatique. Le CV et la lettre sont prêts pour chacune. Ouvrez l’offre, cliquez « Postuler » sur son site, puis « J’ai postulé » ici.</p></div>
          @if (recommendedError()) {
            <p class="callout" role="alert">{{ recommendedError() }}</p>
          } @else if (recommended(); as list) {
            @for (i of list; track i.id) {
              <nr-auto-item [item]="i" (saved)="replaceRecommended($event)" (refresh)="loadRecommended()" />
            } @empty {
              <p class="b13 c-sec" style="margin: 0">Aucune pour l’instant. Les <a routerLink="/app/candidatures/auto">candidatures automatiques</a> préparent aussi ces offres quand elles n’ont pas d’adresse e-mail.</p>
            }
          } @else { <div class="loading"><span class="spin"></span>Chargement…</div> }
        </section>
      } @else if (view() === 'google') {
        <section class="card" aria-labelledby="h-hidden" style="display: flex; flex-direction: column; gap: 12px">
          <div><h2 class="h16" id="h-hidden">Offres cachées</h2>
            <p class="b13 c-sec">Les offres qui ne passent pas par les sites d’emploi. Chaque lien ouvre Google dans un nouvel onglet : c’est vous qui cherchez, nextrole n’y va pas.</p></div>
          @if (!keywords().length) {
            <p class="callout">Ajoutez le poste visé et vos compétences dans <a routerLink="/app/profil">votre profil</a> : les recherches s’en servent.</p>
          }
          @for (g of searches(); track g.label) {
            <div class="row between wrap" style="gap: 12px; padding: 10px 0; border-top: 1px solid var(--border-default)">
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
              <p class="b13 c-sec">Les offres LinkedIn en Tunisie, des 7 derniers jours. Le lien ouvre LinkedIn dans votre navigateur : nextrole n’y va pas.</p></div>
            <div class="row wrap" style="gap: 8px">
              @for (k of keywords(); track k) {
                <a class="chip" [href]="linkedinUrl(k)" target="_blank" rel="noopener noreferrer">{{ k }}<svg nrIcon="arrow-up-right"></svg></a>
              }
            </div>
          </section>
        }
      } @else if (view() === 'companies') {
        @if (companies(); as c) {
          <p class="b13"><b>{{ plural(c.total, 'entreprise', 'entreprises') }}</b><span class="c-sec">, apprises des offres trouvées. Meilleure correspondance d’abord.</span></p>
          <div style="display: flex; flex-direction: column; gap: 10px">
            @for (co of c.items; track co.name) {
              <details class="card">
                <summary class="row between" style="cursor: pointer; gap: 12px">
                  <span class="row" style="gap: 10px"><span class="av av-s" aria-hidden="true">{{ initials(co.name) }}</span>
                    <span class="b13"><b>{{ co.name }}</b><br><span class="c11 c-sec">{{ co.location || (co.zone === 'world' ? 'À distance' : 'Tunisie') }}</span></span></span>
                  <span class="row" style="gap: 8px"><span class="badge">{{ plural(co.offers, 'offre', 'offres') }}</span>@if (co.top[0] && scored(co.top[0])) { <span class="badge bd-s">{{ co.bestScore }}&nbsp;%</span> }</span>
                </summary>
                <div style="display: flex; flex-direction: column; gap: 10px; margin-top: 12px">
                  @if (co.slug) { <a class="btn btn-secondary btn-sm" style="align-self: flex-start" [routerLink]="['/app/entreprises', co.slug]">Voir la page de l’entreprise<svg nrIcon="arrow-right"></svg></a> }
                  @for (j of co.top; track j.id) {
                    <nr-job-card [job]="j" [busy]="adding() === j.id" [explaining]="explaining() === j.id" (add)="add($event, true)" (explain)="explain($event)" />
                  }
                </div>
              </details>
            } @empty {
              <div class="card"><p class="b13">Pas encore d’entreprise. Elles apparaissent avec les offres trouvées par la recherche.</p></div>
            }
          </div>
          <nr-pager [total]="c.total" [size]="pageSize" [page]="companyPage()" (pageChange)="companiesAt($event)" label="Pages des entreprises" />
          <nr-company-look heading="Ajouter une entreprise" />
          <p class="c11 c-sec">La page d’une entreprise montre ses offres et, si vous le demandez, ce que dit son site public. Aucune adresse n’est devinée.</p>
        } @else if (companiesError()) {
          <div class="card state" role="alert">
            <h3>Les entreprises n’ont pas pu être chargées</h3>
            <p class="b13 c-sec">{{ companiesError() }}</p>
            <button class="btn btn-secondary btn-sm" type="button" (click)="show('companies')"><svg nrIcon="refresh"></svg>Réessayer</button>
          </div>
        } @else {
          <div class="loading sk"><span class="spin"></span>Chargement…</div>
        }
      } @else {
        <form class="bar card" role="search" (submit)="$event.preventDefault(); submit()">
          <label class="input"><svg nrIcon="search" class="ic-16 c-sec"></svg>
            <input type="search" name="q" [(ngModel)]="text" maxlength="120" autocomplete="off" enterkeyhint="search"
                   placeholder="Poste, compétence ou entreprise" aria-label="Poste, compétence ou entreprise"></label>
          <label class="input"><svg nrIcon="pin" class="ic-16 c-sec"></svg>
            <input type="search" name="ou" [(ngModel)]="where" maxlength="60" autocomplete="off" list="nr-places" enterkeyhint="search"
                   placeholder="Ville ou télétravail" aria-label="Ville ou télétravail"></label>
          <datalist id="nr-places"><option value="Télétravail"></option>@for (c of cityOptions(); track c.value) { <option [value]="c.value"></option> }</datalist>
          <button class="btn btn-primary" type="submit"><svg nrIcon="search"></svg>Rechercher</button>
        </form>

        <div class="filters desk-only" role="group" aria-label="Filtres">
          <nr-filter-menu label="Date de publication" allLabel="Toutes les dates" [options]="dateOptions()" [value]="f().date" (picked)="setFilter('date', $event)" />
          <nr-filter-menu label="Contrat" allLabel="Tous les contrats" [options]="contractOptions()" [value]="f().contrat" (picked)="setFilter('contrat', $event)" />
          <nr-filter-menu label="Télétravail" allLabel="Avec ou sans télétravail" [options]="remoteOptions()" [value]="f().teletravail" (picked)="setFilter('teletravail', $event)" />
          <nr-filter-menu label="Ville" allLabel="Toutes les villes" [options]="cityOptions()" [value]="f().ville" (picked)="setFilter('ville', $event)" />
          <nr-filter-menu label="Source" allLabel="Tous les sites" [options]="sourceOptions()" [value]="f().source" (picked)="setFilter('source', $event)" />
          @for (m of factMenus(); track m.key) {
            <nr-filter-menu [label]="m.label" [allLabel]="m.allLong" [options]="m.options" [value]="f()[m.key]" (picked)="setFilter(m.key, $event)" />
          }
          @if (active() > 0 || f().q || f().ou) { <button type="button" class="clear" (click)="clearAll()">Effacer les filtres</button> }
        </div>
        <div class="filters mobile-only">
          <button type="button" class="btn btn-secondary" (click)="sheet.set(true)" aria-haspopup="dialog">
            <svg nrIcon="sliders"></svg>Filtres@if (active()) { ({{ active() }}) }</button>
          @if (active() > 0 || f().q || f().ou) { <button type="button" class="clear" (click)="clearAll()">Effacer</button> }
        </div>

        @if (error()) {
          <div class="card state" role="alert">
            <h3>Les offres n’ont pas pu être chargées</h3>
            <p class="b13 c-sec">{{ error() }}</p>
            <button class="btn btn-secondary btn-sm" type="button" (click)="reload()"><svg nrIcon="refresh"></svg>Réessayer</button>
          </div>
        } @else if (data(); as d) {
          <div class="head">
            <h2 aria-live="polite">{{ d.total }} offre{{ d.total > 1 ? 's' : '' }}@if (f().q) { pour « {{ f().q }} » }@if (f().ou) { · {{ f().ou }} }</h2>
            <label class="sortl">Trier par
              <span class="sel"><select [value]="f().tri || 'best'" (change)="setFilter('tri', $any($event.target).value === 'best' ? '' : $any($event.target).value)" aria-label="Trier les offres">
                <option value="best">Pertinence</option>
                <option value="recent">Plus récentes</option>
              </select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
          </div>
          @if (!d.keywords.length && d.total) {
            <p class="callout">Indiquez le poste visé dans <a routerLink="/app/profil">votre profil</a> : les offres seront classées pour vous.</p>
          }
          @if (atTop() && readyOnes().length) {
            <section class="card reco" aria-labelledby="h-reco-top">
              <div class="row between wrap" style="gap: 8px">
                <div><h2 class="h16" id="h-reco-top">1. Recommandées pour vous ({{ readyOnes().length }})</h2>
                  <p class="b13 c-sec" style="margin: 2px 0 0">Le CV et la lettre sont déjà prêts. Ouvrez l’offre, postulez sur son site, puis dites-le ici.</p></div>
                <button class="btn btn-secondary btn-sm" type="button" (click)="show('recommended')">Tout voir<svg nrIcon="arrow-right"></svg></button>
              </div>
              @for (i of readyOnes().slice(0, 2); track i.id) {
                <nr-auto-item [item]="i" (saved)="replaceRecommended($event)" (refresh)="loadRecommended()" />
              }
            </section>
          }
          <div class="list" [class.wait]="loading()" [attr.aria-busy]="loading()">
            @for (j of d.items; track j.id; let n = $index) {
              @if (ranked() && (n === 0 ? f().page === 0 || !j.forYou : j.forYou !== d.items[n - 1].forYou)) {
                <div class="part">
                  @if (j.forYou) {
                    <h2>{{ readyOnes().length ? '2. ' : '' }}Pour votre profil <span class="c-sec">({{ d.forYou }})</span></h2>
                    <p>Vos métiers, vos contrats et vos pays. Vous pouvez postuler à chacune, ou la préparer pour vos candidatures automatiques.</p>
                  } @else {
                    <h2>{{ readyOnes().length ? '3. ' : '' }}À explorer <span class="c-sec">({{ d.total - (d.forYou ?? 0) }})</span></h2>
                    <p>Les autres offres : un autre métier, un autre contrat, ou une offre que vos candidatures automatiques ont mise de côté.</p>
                  }
                </div>
              }
              <nr-job-card [job]="j" [busy]="adding() === j.id" [explaining]="explaining() === j.id" (add)="add($event, true)" (explain)="explain($event)" />
            } @empty {
              <div class="card state" style="grid-column: 1 / -1">
                @if (active() > 0 || f().q || f().ou) {
                  <h3>Aucune offre ne correspond à votre recherche</h3>
                  <p class="b13 c-sec">Essayez d’autres mots, ou enlevez un filtre.</p>
                  <button class="btn btn-primary btn-sm" type="button" (click)="clearAll()">Effacer les filtres</button>
                } @else {
                  <h3>Pas encore d’offre</h3>
                  <p class="b13 c-sec">La recherche passe régulièrement sur les sites d’emploi. En attendant, vous pouvez coller une offre trouvée ailleurs.</p>
                  <a class="btn btn-primary btn-sm" routerLink="/app/candidatures">Ajouter une offre</a>
                }
              </div>
            }
          </div>
          <nr-pager [total]="d.total" [size]="pageSize" [page]="f().page" (pageChange)="goPage($event)" label="Pages des offres" />
          <p class="c11 c-sec">@if (d.lastRun) { Offres mises à jour le {{ fmtDay(d.lastRun) }}. } Les offres expirées sont retirées.</p>
        } @else {
          <div class="list" aria-busy="true" aria-label="Chargement des offres">
            @for (i of [1, 2, 3, 4]; track i) { <div class="skel"></div> }
          </div>
        }

        @if (sheet()) {
          <div class="sheet-bg" (click)="sheet.set(false)"></div>
          <section class="sheet" role="dialog" aria-modal="true" aria-labelledby="h-filters" (keydown.escape)="sheet.set(false)">
            <header><h2 id="h-filters">Filtres</h2>
              <button class="btn btn-ghost btn-sm" type="button" (click)="sheet.set(false)" aria-label="Fermer"><svg nrIcon="x"></svg></button></header>
            @for (m of sheetMenus(); track m.key) {
              <fieldset>
                <legend>{{ m.label }}</legend>
                <div class="opts">
                  <button type="button" class="opt" [attr.aria-pressed]="!f()[m.key]" (click)="setFilter(m.key, '')">{{ m.all }}</button>
                  @for (o of m.options; track o.value) {
                    <button type="button" class="opt" [attr.aria-pressed]="f()[m.key] === o.value" (click)="setFilter(m.key, o.value)">
                      {{ o.label }} <span class="n">{{ o.count }}</span></button>
                  }
                </div>
              </fieldset>
            }
            <footer>
              <button class="btn btn-secondary" type="button" (click)="clearAll()">Effacer</button>
              <button class="btn btn-primary" type="button" (click)="sheet.set(false)">Voir {{ data()?.total ?? 0 }} offre{{ (data()?.total ?? 0) > 1 ? 's' : '' }}</button>
            </footer>
          </section>
        }
      }
    </main>
  `,
})
export class JobSearch extends SearchBase {
  protected readonly plural = plural;
  protected readonly scored = scored;
  private readonly route = inject(ActivatedRoute);
  /** The filters, read from the address: the address is the one place they live. */
  protected readonly f = signal<Filters>(NO_FILTERS);
  /** The boxes' text before « Rechercher ». */
  protected text = '';
  protected where = '';
  protected readonly sheet = signal(false);
  protected readonly view = signal<'offers' | 'recommended' | 'companies' | 'google'>('offers');
  /** The offers prepared without an address: the person applies on the offer's own site. */
  protected readonly recommended = signal<AutoItemView[] | null>(null);
  protected readonly recommendedError = signal('');
  protected readonly pageSize = 20;
  protected readonly companyPage = signal(0);
  protected readonly companiesError = signal('');
  protected readonly initials = initials;
  /** The search's keywords (target and skills), at most six for the Google queries. */
  protected readonly keywords = computed(() => (this.data()?.keywords ?? []).slice(0, 6));
  /** How many menu filters are on. */
  protected readonly active = computed(() => MENUS.filter((k) => !!this.f()[k]).length);
  /** The ready recommendations, shown first on the first page (the user, 2026-12-16). */
  protected readonly readyOnes = computed(() => this.recommended() ?? []);
  protected readonly atTop = computed(() => this.f().page === 0 && !this.f().q && !this.active());
  /** The best order with a profile: « Pour votre profil », then « À explorer ». */
  protected readonly ranked = computed(() => !this.f().tri && !this.f().q && !!this.data()?.keywords.length && (this.data()?.forYou ?? 0) > 0);

  private readonly facets = computed(() => this.data()?.facets);
  protected readonly dateOptions = computed(() => this.opts(this.facets()?.days, this.f().date, (v) => DATE_LABEL[v] ?? v));
  protected readonly contractOptions = computed(() =>
    this.opts(this.facets()?.contracts, this.f().contrat, (v) => (v === 'autre' ? 'Non précisé' : CONTRACT_LABEL[v as Contract] ?? v)));
  protected readonly remoteOptions = computed<FilterOption[]>(() => {
    const n = this.facets()?.remote ?? 0;
    return n || this.f().teletravail ? [{ value: '1', label: 'Télétravail possible', count: n }] : [];
  });
  protected readonly cityOptions = computed(() => this.opts(this.facets()?.cities, this.f().ville, (v) => v));
  protected readonly sourceOptions = computed(() => this.opts(this.facets()?.sources, this.f().source, (v) => v));
  protected readonly sheetMenus = computed(() => [
    { key: 'date' as const, label: 'Date de publication', all: 'Toutes', options: this.dateOptions() },
    { key: 'contrat' as const, label: 'Contrat', all: 'Tous', options: this.contractOptions() },
    { key: 'teletravail' as const, label: 'Télétravail', all: 'Avec ou sans', options: this.remoteOptions() },
    { key: 'ville' as const, label: 'Ville', all: 'Toutes', options: this.cityOptions() },
    { key: 'source' as const, label: 'Source', all: 'Tous les sites', options: this.sourceOptions() },
    ...this.factMenus(),
  ]);
  /** The menus read from what the offers state: shown only when some offer states it. */
  protected readonly factMenus = computed(() => {
    const fa = this.facets();
    const f = this.f();
    const mine = this.data()?.countries ?? [];
    const countries = this.opts(fa?.countries, f.pays === 'mine' ? '' : f.pays, (v) => COUNTRY_LABEL[v] ?? v);
    const mineCount = (fa?.countries ?? []).filter((c) => mine.includes(c.value)).reduce((n, c) => n + c.offers, 0);
    const plus: FilterOption[] = Object.keys(PLUS_LABEL)
      .map((k) => ({ value: k, label: PLUS_LABEL[k], count: (fa?.[PLUS_PARAM[k] as 'salary' | 'sponsorship' | 'relocation'] as number | undefined) ?? 0 }))
      .filter((o) => o.count > 0 || o.value === f.plus);
    const menus = [
      { key: 'pays' as const, label: 'Pays', all: 'Tous', allLong: 'Tous les pays',
        options: mine.length && (mineCount || f.pays === 'mine') ? [{ value: 'mine', label: 'Mes pays', count: mineCount }, ...countries] : countries },
      { key: 'mode' as const, label: 'Mode de travail', all: 'Tous', allLong: 'Tous les modes', options: this.opts(fa?.modes, f.mode, (v) => MODE_LABEL[v] ?? v) },
      { key: 'exp' as const, label: 'Expérience', all: 'Toutes', allLong: 'Toute expérience', options: this.opts(fa?.experience, f.exp, (v) => EXP_LABEL[v] ?? v) },
      { key: 'langue' as const, label: 'Langue', all: 'Toutes', allLong: 'Toutes les langues', options: this.opts(fa?.languages, f.langue, (v) => LANG_LABEL[v] ?? v) },
      { key: 'competence' as const, label: 'Compétence', all: 'Toutes', allLong: 'Toutes les compétences', options: this.opts(fa?.skills, f.competence, (v) => v) },
      { key: 'plus' as const, label: 'Indiqué dans l’offre', all: 'Peu importe', allLong: 'Peu importe', options: plus },
    ];
    return menus.filter((m) => m.options.length || f[m.key]);
  });

  /** S12: searches the user opens in Google themself (no automatic traffic). */
  protected readonly searches = computed(() => {
    const k = this.keywords();
    if (!k.length) return [];
    const any = '(' + k.map((w) => (/\s/.test(w) ? `"${w}"` : w)).join(' OR ') + ')';
    const list: { label: string; query: string; when: string }[] = [
      { label: 'Posts LinkedIn « on recrute » (7 jours)', query: `site:linkedin.com/posts (recrute OR recrutons OR "nous recrutons") ${any} Tunisie`, when: 'qdr:w' },
      { label: 'Groupes et pages Facebook (7 jours)', query: `site:facebook.com (recrute OR recrutons OR "offre d'emploi") ${any} Tunisie`, when: 'qdr:w' },
      { label: 'Pages carrières des entreprises', query: `(site:jobs.lever.co OR site:boards.greenhouse.io OR site:apply.workable.com OR site:jobs.ashbyhq.com) ${any} (Tunisia OR remote)`, when: '' },
      { label: 'Offres publiées en PDF (30 jours)', query: `("offre d'emploi" OR "avis de recrutement") ${any} Tunisie filetype:pdf`, when: 'qdr:m' },
      { label: 'Adresses de recrutement publiées (30 jours)', query: `("rh@" OR "recrutement@" OR "careers@") ${any} (Tunis OR Sfax OR Sousse)`, when: 'qdr:m' },
    ];
    return list.map((g) => ({ ...g, url: 'https://www.google.com/search?q=' + encodeURIComponent(g.query) + (g.when ? '&tbs=' + g.when : '') }));
  });

  constructor() {
    super();
    this.route.queryParamMap.pipe(takeUntilDestroyed(inject(DestroyRef))).subscribe((m) => {
      const f = read(m);
      this.f.set(f);
      this.text = f.q;
      this.where = f.ou;
      void this.load();
    });
    if (this.route.snapshot.queryParamMap.get('vue') === 'recommandees') {
      void this.show('recommended');
    } else {
      void this.loadRecommended();
    }
  }

  /** Waiting ones only: once applied or passed, they live in « Mes candidatures ». */
  protected async loadRecommended(): Promise<void> {
    this.recommendedError.set('');
    try {
      const all = await this.api.get<AutoItemView[]>(`${AUTO_API}/items`);
      this.recommended.set(all.filter((i) => i.channel === 'site' && ['review', 'failed'].includes(i.status)));
    } catch (e) {
      this.recommendedError.set(messageOf(e));
    }
  }

  protected replaceRecommended(i: AutoItemView): void {
    this.recommended.update((l) => (l ?? []).map((x) => (x.id === i.id ? i : x)).filter((x) => x.channel === 'site' && ['review', 'failed'].includes(x.status)));
  }

  /** LinkedIn's own job search, opened by the user: Tunisia, last 7 days. */
  protected linkedinUrl(k: string): string {
    return 'https://www.linkedin.com/jobs/search/?keywords=' + encodeURIComponent(k) + '&location=' + encodeURIComponent('Tunisie') + '&f_TPR=r604800';
  }

  protected jobsUrl(k: string): string {
    return 'https://www.google.com/search?ibp=htl;jobs&q=' + encodeURIComponent(k + ' Tunis');
  }

  private opts(list: Facet[] | undefined, picked: string, label: (v: string) => string): FilterOption[] {
    const out = (list ?? []).map((x) => ({ value: x.value, label: label(x.value), count: x.offers }));
    return !picked || out.some((o) => o.value === picked) ? out : [...out, { value: picked, label: label(picked), count: 0 }];
  }

  private async load(): Promise<void> {
    const f = this.f();
    await this.fetch('all', this.pageSize, f.page, f.contrat || 'all', f.q, {
      ...(f.ou ? { where: f.ou } : {}), ...(f.date ? { days: f.date } : {}), ...(f.teletravail ? { remote: true } : {}),
      ...(f.ville ? { city: f.ville } : {}), ...(f.source ? { source: f.source } : {}), ...(f.tri ? { sort: f.tri } : {}),
      ...(f.pays ? { country: f.pays } : {}), ...(f.mode ? { mode: f.mode } : {}), ...(f.exp ? { exp: f.exp } : {}),
      ...(f.langue ? { lang: f.langue } : {}), ...(f.competence ? { skill: f.competence } : {}), ...(f.plus ? { [PLUS_PARAM[f.plus]]: true } : {}),
    });
  }

  protected reload(): void {
    void this.load();
  }

  /** A new address: the back button returns to the filters before. */
  private go(next: Partial<Filters>): void {
    const f = { ...this.f(), page: 0, ...next };
    const params: Record<string, string | null> = {};
    for (const k of Object.keys(NO_FILTERS) as (keyof Filters)[]) {
      const v = k === 'page' ? (f.page > 0 ? String(f.page + 1) : '') : String(f[k] ?? '');
      params[k] = v ? v : null;
    }
    void this.router.navigate([], { relativeTo: this.route, queryParams: params });
  }

  protected submit(): void {
    this.go({ q: this.text.trim(), ou: this.where.trim() });
  }

  protected setFilter(key: (typeof MENUS)[number] | 'tri', value: string): void {
    this.go({ [key]: value });
  }

  protected clearAll(): void {
    this.text = '';
    this.where = '';
    this.go({ ...NO_FILTERS, tri: this.f().tri });
  }

  protected goPage(p: number): void {
    this.go({ page: p });
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }

  protected async show(v: 'offers' | 'recommended' | 'companies' | 'google'): Promise<void> {
    this.view.set(v);
    if (v === 'recommended' && !this.recommended()) {
      await this.loadRecommended();
    }
    if (v === 'companies' && !this.companies()) {
      await this.companiesAt(0);
    }
  }

  /** One page of the employers, asked to the server (20 a page). */
  protected async companiesAt(page: number): Promise<void> {
    this.companiesError.set('');
    try {
      this.companies.set(await this.api.get<CompaniesView>('/api/career/search/companies', { page, limit: this.pageSize }));
      this.companyPage.set(page);
    } catch (e) {
      this.companiesError.set(messageOf(e));
    }
  }
}

/** The filters in the address: ?q=java&ou=tunis&date=7&contrat=cdi&teletravail=1&ville=Tunis&source=Keejob&tri=recent&page=2 */
function read(m: ParamMap): Filters {
  const get = (k: string, max = 120) => (m.get(k) ?? '').slice(0, max);
  const date = get('date');
  const contrat = get('contrat');
  const page = Number.parseInt(get('page'), 10);
  const pays = get('pays', 4);
  const pick = (k: string, labels: Record<string, string>) => (labels[get(k)] ? get(k) : '');
  return {
    pays: pays === 'mine' || /^[A-Z]{2}$/.test(pays) ? pays : '', mode: pick('mode', MODE_LABEL), exp: pick('exp', EXP_LABEL),
    langue: pick('langue', LANG_LABEL), competence: get('competence', 60), plus: pick('plus', PLUS_LABEL),
    q: get('q'), ou: get('ou', 60), date: DATE_LABEL[date] ? date : '',
    contrat: contrat in CONTRACT_LABEL || contrat === 'autre' ? contrat : '', teletravail: get('teletravail') === '1' ? '1' : '',
    ville: get('ville', 60), source: get('source', 60), tri: get('tri') === 'recent' ? 'recent' : '',
    page: Number.isFinite(page) && page > 1 ? Math.min(page - 1, 1000) : 0,
  };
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
        <p class="b13 c-sec">Classées selon votre nouveau profil. Ajoutez celles qui vous intéressent : la plateforme prépare un CV et une lettre pour chacune.</p></div></div>
      @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
      <div class="cols" style="align-items: flex-start">
        <div class="mc" style="display: flex; flex-direction: column; gap: 12px; min-width: 0">
          @if (data(); as d) {
            @for (j of d.items; track j.id) {
              <nr-job-card [job]="j" [busy]="adding() === j.id" [explaining]="explaining() === j.id" addLabel="Ajouter à mes candidatures" (add)="add($event, false)" (explain)="explain($event)" />
            } @empty {
              <div class="card"><p class="b13">Pas encore d’offre pour votre profil. La recherche passe régulièrement : vous les trouverez dans Offres.</p></div>
            }
          } @else if (!error()) {
            <div class="loading sk"><span class="spin"></span>Chargement…</div>
          }
        </div>
        <aside class="sc" style="display: flex; flex-direction: column; gap: 16px; min-width: 0">
          <section class="card why" aria-labelledby="h-why">
            <h2 class="h16" id="h-why">Pourquoi ces offres ?</h2>
            <p class="b13 c-sec">Leur titre est proche du poste que vous visez. Le pourcentage dit quelle part des compétences demandées votre CV montre.</p>
          </section>
          <section class="card" aria-labelledby="h-ready">
            <h2 class="h16" id="h-ready">Votre espace est prêt</h2>
            <p class="b13 c-sec">Rien n’est envoyé sans votre accord. Vous postulez depuis votre messagerie, le site de l’offre, ou <a routerLink="/app/candidatures/auto">chaque jour avec votre Gmail</a>.</p>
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
