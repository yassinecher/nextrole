import { Component, Injectable, computed, effect, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { CatalogEntry, Gaps, Item, Needs, Plan, PRIORITY_LABEL, STATUS_LABEL, Status, Target } from './model';

/** The role the pages look at (the profile's or a CV's), shared by the tabs. */
@Injectable({ providedIn: 'root' })
export class GrowthState {
  private readonly api = inject(Api);
  readonly targets = signal<Target[] | null>(null);
  readonly cvId = signal<string | null>(null);
  readonly role = computed(() => this.targets()?.find((t) => t.cvId === this.cvId())?.role ?? '');

  async loadTargets(): Promise<void> {
    // Always asked again: a CV or a target added elsewhere shows at once (the old list stays on screen meanwhile).
    this.targets.set(await this.api.get<Target[]>('/api/career/growth/targets'));
  }

  params(): Record<string, string> {
    const cv = this.cvId();
    return cv ? { cv } : {};
  }
}

/** The tabs of « Progresser » and the role picked. */
@Component({
  selector: 'nr-growth-head',
  imports: [FormsModule, RouterLink, RouterLinkActive],
  styles: `
    :host { display: contents }
    .pick { display: flex; align-items: center; gap: 8px; flex-wrap: wrap }
    .pick select { max-width: 360px }
  `,
  template: `
    <div class="ph">
      <div class="hd">
        <h1 class="d28">Progresser</h1>
        <p class="b13 c-sec" style="max-width: 680px">Ce que demandent les offres de votre poste, ce qui manque à votre CV, et comment le combler.</p>
      </div>
    </div>
    <nav class="tabs" aria-label="Progresser">
      <a class="tab" routerLink="/app/progresser" routerLinkActive="is-active" [routerLinkActiveOptions]="{ exact: true }" ariaCurrentWhenActive="page">Besoins du marché</a>
      <a class="tab" routerLink="/app/progresser/manques" routerLinkActive="is-active" ariaCurrentWhenActive="page">Mes manques</a>
      <a class="tab" routerLink="/app/progresser/certifications" routerLinkActive="is-active" ariaCurrentWhenActive="page">Certifications</a>
      <a class="tab" routerLink="/app/progresser/projets" routerLinkActive="is-active" ariaCurrentWhenActive="page">Projets</a>
      <a class="tab" routerLink="/app/progresser/github" routerLinkActive="is-active" ariaCurrentWhenActive="page">GitHub</a>
      <a class="tab" routerLink="/app/progresser/feuille-de-route" routerLinkActive="is-active" ariaCurrentWhenActive="page">Ma feuille de route</a>
    </nav>
    @if ((state.targets()?.length ?? 0) > 1) {
      <label class="pick b13">Poste :
        <select class="input" [ngModel]="state.cvId()" (ngModelChange)="state.cvId.set($event)" aria-label="Poste regardé">
          @for (t of state.targets(); track t.cvId) {
            <option [ngValue]="t.cvId">{{ t.role || 'Aucun poste' }} ({{ t.label }})</option>
          }
        </select>
      </label>
    }
  `,
})
export class GrowthHead {
  protected readonly state = inject(GrowthState);
}

/** A list of skills with « N offres sur M » and a bar. */
@Component({
  selector: 'nr-skill-bars',
  imports: [Icon],
  styles: `
    ul { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 10px }
    li { display: grid; grid-template-columns: minmax(120px, 200px) 1fr auto; gap: 12px; align-items: center }
    .bar { height: 8px; border-radius: 4px; background: var(--bg-muted); overflow: hidden }
    .bar i { display: block; height: 100%; background: var(--bg-brand-emphasis) }
    .gap .bar i { background: var(--text-warning) }
    details { grid-column: 1 / -1; margin-top: -4px }
    details a { display: inline-flex; gap: 4px; align-items: center }
    @media (max-width: 560px) { li { grid-template-columns: 1fr auto } .bar { grid-column: 1 / -1; order: 3 } }
  `,
  template: `
    <ul [class.gap]="gap">
      @for (s of skills; track s.skill) {
        <li>
          <b class="b13">{{ s.skill }}</b>
          <span class="bar" aria-hidden="true"><i [style.width.%]="s.percent"></i></span>
          <span class="b13 c-sec">{{ s.offers }} offre{{ s.offers > 1 ? 's' : '' }} sur {{ total }}</span>
          @if (s.examples.length) {
            <details class="c11">
              <summary class="c-sec">Voir des offres</summary>
              @for (o of s.examples; track o.id) {
                <div><a [href]="o.url" target="_blank" rel="noopener">{{ o.title }}{{ o.company ? ' · ' + o.company : '' }}
                  <svg nrIcon="external" class="ic-12"></svg></a>&ngsp;<span class="c-sec">({{ o.source }})</span></div>
              }
            </details>
          }
        </li>
      }
    </ul>
  `,
  inputs: ['skills', 'total', 'gap'],
})
export class SkillBars {
  skills: { skill: string; offers: number; percent: number; examples: { id: string; title: string; company: string; source: string; url: string }[] }[] = [];
  total = 0;
  gap = false;
}

/** One catalogue entry: kind, price, the official page and the day it was checked. */
@Component({
  selector: 'nr-cert-card',
  imports: [Icon],
  styles: `
    .cc { gap: 8px }
    .top { display: flex; gap: 6px; flex-wrap: wrap; align-items: center }
    dl { display: grid; grid-template-columns: auto 1fr; gap: 2px 10px; margin: 0 }
    dt { color: var(--text-secondary) }
    dd { margin: 0 }
  `,
  template: `
    <article class="card cc">
      <div class="top">
        <span class="badge" [class.bd-s]="e.kind === 'certification'" [class.bd-n]="e.kind !== 'certification'">{{ e.kindLabel }}</span>
        @if (e.free) { <span class="badge bd-s">Gratuit</span> }
        <span class="c11 c-sec">{{ e.issuer }}</span>
      </div>
      <b class="h16">{{ e.name }}</b>
      <dl class="b13">
        <dt>Niveau</dt><dd>{{ e.level }}</dd>
        <dt>Durée</dt><dd>{{ e.prep }}</dd>
        <dt>Prix</dt><dd>{{ e.price }}</dd>
        <dt>Compétences</dt><dd>{{ e.skills.join(', ') }}</dd>
      </dl>
      @if (e.note) { <p class="c11 c-sec">{{ e.note }}</p> }
      <div class="row between wrap">
        <a class="btn btn-secondary btn-sm" [href]="e.url" target="_blank" rel="noopener"><svg nrIcon="external"></svg>Page officielle</a>
        <span class="c11 c-sec">Vérifié le {{ fmtDay(e.checkedOn) }}</span>
      </div>
    </article>
  `,
  inputs: ['e'],
})
export class CertCard {
  e!: CatalogEntry;
  protected readonly fmtDay = fmtDay;
}

/** « Besoins du marché »: the skills the indexed offers of the role ask for. */
@Component({
  selector: 'nr-growth-market',
  imports: [RouterLink, GrowthHead, SkillBars],
  template: `
    <main class="main">
      <nr-growth-head />
      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (needs() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!needs()!.roles.length) {
        <div class="empty"><b>Quel poste visez-vous ?</b><span>Indiquez-le dans votre profil ou dans un CV.</span>
          <a class="btn btn-primary" routerLink="/app/profil">Compléter mon profil</a></div>
      } @else if (!needs()!.offers) {
        <div class="empty"><b>Pas encore d’offres pour « {{ needs()!.roles[0] }} »</b><span>{{ needs()!.note }}</span></div>
      } @else {
        <p class="callout" [class.warn]="!needs()!.enough" [class.brand]="needs()!.enough" role="status">{{ needs()!.note }}</p>
        <section class="card">
          <h2 class="h16">Compétences demandées pour « {{ needs()!.roles[0] }} »</h2>
          <nr-skill-bars [skills]="needs()!.skills" [total]="needs()!.offers" />
        </section>
        <a class="btn btn-primary" routerLink="/app/progresser/manques" style="align-self: flex-start">Voir ce qui me manque</a>
      }
    </main>
  `,
})
export class GrowthMarket {
  private readonly api = inject(Api);
  private readonly state = inject(GrowthState);
  protected readonly needs = signal<Needs | null>(null);
  protected readonly error = signal('');

  constructor() {
    effect(() => {
      this.state.cvId();
      void this.load();
    });
  }

  protected async load(): Promise<void> {
    this.error.set('');
    this.needs.set(null);
    try {
      await this.state.loadTargets();
      this.needs.set(await this.api.get<Needs>('/api/career/growth/market', this.state.params()));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }
}

/** « Mes manques »: the market's skills my CV and profile do not show yet. */
@Component({
  selector: 'nr-growth-gaps',
  imports: [RouterLink, GrowthHead, SkillBars],
  template: `
    <main class="main">
      <nr-growth-head />
      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (gaps() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!gaps()!.needs.offers) {
        <div class="empty"><b>Rien à comparer</b><span>{{ gaps()!.note }}</span></div>
      } @else {
        <p class="callout" [class.warn]="gaps()!.noBackground || !gaps()!.needs.enough" [class.brand]="!gaps()!.noBackground && gaps()!.needs.enough"
           role="status">{{ gaps()!.note }}</p>
        <section class="card">
          <h2 class="h16">À acquérir</h2>
          <p class="b13 c-sec">Demandé par les offres, mais absent de votre CV et de votre profil. Le plus demandé d’abord.</p>
          @if (gaps()!.gaps.length) {
            <nr-skill-bars [skills]="gaps()!.gaps" [total]="gaps()!.needs.offers" [gap]="true" />
          } @else {
            <p class="b13 c-sec">Aucun manque : votre CV montre tout ce que ces offres demandent.</p>
          }
        </section>
        @if (gaps()!.proven.length) {
          <section class="card">
            <h2 class="h16">Déjà dans votre CV ou votre profil</h2>
            <nr-skill-bars [skills]="gaps()!.proven" [total]="gaps()!.needs.offers" />
          </section>
        }
        <div class="row wrap">
          <a class="btn btn-primary" routerLink="/app/progresser/feuille-de-route">Créer ma feuille de route</a>
          <a class="btn btn-secondary" routerLink="/app/progresser/certifications" [queryParams]="{ pour: 'moi' }">Certifications pour ces manques</a>
        </div>
      }
    </main>
  `,
})
export class GrowthGaps {
  private readonly api = inject(Api);
  private readonly state = inject(GrowthState);
  protected readonly gaps = signal<Gaps | null>(null);
  protected readonly error = signal('');

  constructor() {
    effect(() => {
      this.state.cvId();
      void this.load();
    });
  }

  protected async load(): Promise<void> {
    this.error.set('');
    this.gaps.set(null);
    try {
      await this.state.loadTargets();
      this.gaps.set(await this.api.get<Gaps>('/api/career/growth/gaps', this.state.params()));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }
}

/** « Certifications »: the checked catalogue, the free and cheaper first; filter on my gaps. */
@Component({
  selector: 'nr-growth-certs',
  imports: [FormsModule, GrowthHead, CertCard],
  styles: `
    .cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 16px }
    .filters { display: flex; gap: 10px; flex-wrap: wrap; align-items: center }
  `,
  template: `
    <main class="main">
      <nr-growth-head />
      <p class="callout brand" role="status">Chaque entrée a été lue sur sa page officielle, à la date indiquée. Prix et contenu peuvent changer :
        vérifiez sur la page officielle avant de payer. Une « attestation de suivi » n’est pas une certification.</p>
      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (all() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <div class="filters">
          <div class="seg" role="group" aria-label="Afficher">
            <button type="button" [class.is-active]="!mine()" (click)="mine.set(false)">Tout le catalogue</button>
            <button type="button" [class.is-active]="mine()" (click)="mine.set(true)">Pour mes manques</button>
          </div>
          <select class="input" style="max-width: 200px" [ngModel]="issuer()" (ngModelChange)="issuer.set($event)" aria-label="Organisme">
            <option value="">Tous les organismes</option>
            @for (i of issuers(); track i) { <option [value]="i">{{ i }}</option> }
          </select>
          <select class="input" style="max-width: 220px" [ngModel]="kind()" (ngModelChange)="kind.set($event)" aria-label="Type">
            <option value="">Tous les types</option>
            <option value="certification">Certification</option>
            <option value="training">Formation</option>
            <option value="path">Parcours</option>
            <option value="completion">Attestation de suivi</option>
          </select>
        </div>
        @if (shown().length) {
          <div class="cards">
            @for (e of shown(); track e.id) { <nr-cert-card [e]="e" /> }
          </div>
        } @else {
          <div class="empty"><b>Aucune entrée</b>
            <span>{{ mine() ? 'Le catalogue n’a rien pour vos manques actuels. Regardez les projets pratiques.' : 'Changez les filtres.' }}</span></div>
        }
      }
    </main>
  `,
})
export class GrowthCertifications {
  private readonly api = inject(Api);
  private readonly state = inject(GrowthState);
  protected readonly all = signal<CatalogEntry[] | null>(null);
  protected readonly forMe = signal<string[]>([]);
  protected readonly error = signal('');
  protected readonly mine = signal(new URLSearchParams(location.search).get('pour') === 'moi');
  protected readonly issuer = signal('');
  protected readonly kind = signal('');
  protected readonly issuers = computed(() => [...new Set((this.all() ?? []).map((e) => e.issuer))].sort());
  protected readonly shown = computed(() => (this.all() ?? []).filter((e) =>
    (!this.mine() || this.forMe().includes(e.id)) && (!this.issuer() || e.issuer === this.issuer()) && (!this.kind() || e.kind === this.kind())));

  constructor() {
    effect(() => {
      this.state.cvId();
      void this.load();
    });
  }

  protected async load(): Promise<void> {
    this.error.set('');
    try {
      await this.state.loadTargets();
      if (this.all() === null) {
        this.all.set((await this.api.get<{ entries: CatalogEntry[] }>('/api/career/growth/catalogue')).entries);
      }
      const gaps = await this.api.get<Gaps>('/api/career/growth/gaps', this.state.params());
      this.forMe.set([...new Set(gaps.gaps.flatMap((g) => g.catalogue))]);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }
}

/** Loads the plan; shared by « Projets » and « Ma feuille de route ». */
abstract class PlanBase {
  protected readonly api = inject(Api);
  protected readonly state = inject(GrowthState);
  protected readonly toaster = inject(Toaster);
  protected readonly plan = signal<Plan | null | undefined>(undefined);
  protected readonly error = signal('');
  protected readonly building = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly STATUS = STATUS_LABEL;
  protected readonly PRIORITY = PRIORITY_LABEL;
  protected readonly fmtDay = fmtDay;

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.error.set('');
    this.plan.set(undefined);
    try {
      await this.state.loadTargets();
      this.plan.set((await this.api.get<Plan | null>('/api/career/growth/plan')) ?? null);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected askBuild(): void {
    if (!this.plan()) {
      void this.build();
      return;
    }
    this.ask.set({
      title: 'Refaire ma feuille de route ?',
      text: 'Les éléments « à faire » sont remplacés. Ce qui est en cours ou fait reste.',
      confirm: 'Refaire',
      run: () => this.build(),
    });
  }

  protected async build(): Promise<void> {
    this.building.set(true);
    try {
      const cvId = this.state.cvId();
      this.plan.set(await this.api.post<Plan>('/api/career/growth/plan', cvId ? { cvId } : {}));
      this.toaster.ok('Feuille de route prête.');
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.building.set(false);
    }
  }

  protected items(kind?: Item['kind']): Item[] {
    return (this.plan()?.phases ?? []).flatMap((p) => p.items).filter((i) => !kind || i.kind === kind);
  }
}

/** « Projets »: the practical projects of my roadmap. */
@Component({
  selector: 'nr-growth-projects',
  imports: [RouterLink, Icon, GrowthHead, Confirm],
  styles: `
    .cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 16px }
    .pc { gap: 8px }
    .lbl { font-weight: 600 }
  `,
  template: `
    <main class="main">
      <nr-growth-head />
      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (plan() === undefined) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!items('project').length) {
        <div class="empty"><b>Pas encore de projets</b>
          <span>L’IA propose des projets pratiques qui répondent à vos manques, à partir des offres réelles.</span>
          <button class="btn btn-primary" type="button" [disabled]="building()" (click)="askBuild()">
            @if (building()) { <span class="spin"></span> } @else { <svg nrIcon="sparkle"></svg> }Proposer des projets</button></div>
      } @else {
        <p class="b13 c-sec">Des projets à faire vous-même. Rien n’est encore fait : ajoutez-les à votre CV une fois finis.</p>
        <div class="cards">
          @for (p of items('project'); track p.id) {
            <article class="card pc">
              <div class="row between"><b class="h16">{{ p.title }}</b><span class="badge bd-n">{{ STATUS[p.status] }}</span></div>
              <span class="c11 c-sec">{{ PRIORITY[p.priority] }} · environ {{ p.weeks }} semaine{{ p.weeks > 1 ? 's' : '' }}</span>
              @if (p.detail.why) { <p class="b13"><span class="lbl">Pourquoi :</span> {{ p.detail.why }}</p> }
              <p class="b13"><span class="lbl">Répond à :</span> {{ p.detail.answers.join(', ') }}</p>
              <p class="b13"><span class="lbl">À construire :</span> {{ p.detail.practice }}</p>
              @if (p.detail.cvAfter) { <p class="b13"><span class="lbl">Dans le CV, une fois fini :</span> {{ p.detail.cvAfter }}</p> }
              @if (p.resources.length) {
                <p class="c11 c-sec">Pour apprendre : @for (r of p.resources; track r.id) { <a [href]="r.url" target="_blank" rel="noopener">{{ r.name }}</a> }</p>
              }
            </article>
          }
        </div>
        <a class="btn btn-secondary" routerLink="/app/progresser/feuille-de-route" style="align-self: flex-start">Suivre dans ma feuille de route</a>
      }
      <nr-confirm [(ask)]="ask" />
    </main>
  `,
})
export class GrowthProjects extends PlanBase {}

/** « Ma feuille de route »: phases, statuses, and the profile offer once an item is done. */
@Component({
  selector: 'nr-growth-roadmap',
  imports: [FormsModule, Icon, GrowthHead, Confirm],
  styles: `
    .phase { gap: 12px }
    .it { border: 1px solid var(--border-default); border-radius: var(--r-md); padding: 14px; display: flex; flex-direction: column; gap: 6px }
    .it.done { background: var(--bg-muted) }
    .lbl { font-weight: 600 }
    .offer { display: flex; flex-direction: column; gap: 8px }
    .offer label { display: flex; flex-direction: column; gap: 4px }
    .skills { display: flex; gap: 10px; flex-wrap: wrap }
    .skills label { flex-direction: row; align-items: center }
  `,
  template: `
    <main class="main">
      <nr-growth-head />
      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (plan() === undefined) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (plan() === null) {
        <div class="empty"><b>Pas encore de feuille de route</b>
          <span>L’IA compare votre CV aux offres de votre poste, puis propose des certifications du catalogue vérifié et des projets.</span>
          <button class="btn btn-primary" type="button" [disabled]="building()" (click)="askBuild()">
            @if (building()) { <span class="spin"></span>Préparation… } @else { <svg nrIcon="sparkle"></svg>Créer ma feuille de route }</button></div>
      } @else {
        <div class="row between wrap">
          <p class="b13 c-sec">Pour « {{ plan()!.role }} », créée le {{ fmtDay(plan()!.createdAt) }} à partir de {{ plan()!.market.offers }} offres.
            {{ plan()!.counts.done }} fait · {{ plan()!.counts.doing }} en cours · {{ plan()!.counts.todo }} à faire.</p>
          <button class="btn btn-secondary btn-sm" type="button" [disabled]="building()" (click)="askBuild()">
            @if (building()) { <span class="spin"></span> } @else { <svg nrIcon="refresh"></svg> }Refaire</button>
        </div>
        @if (!plan()!.market.enough) { <p class="callout warn" role="status">{{ plan()!.market.note }}</p> }
        @for (ph of plan()!.phases; track ph.n) {
          <section class="card phase">
            <h2 class="h16">{{ ph.n }}. {{ ph.title }}</h2>
            @for (it of ph.items; track it.id) {
              <div class="it" [class.done]="it.status === 'done'">
                <div class="row between wrap">
                  <b class="b14">{{ it.title }}</b>
                  <div class="seg" role="group" [attr.aria-label]="'Statut de ' + it.title">
                    @for (s of statuses; track s) {
                      <button type="button" [class.is-active]="it.status === s" [disabled]="busy() === it.id" (click)="setStatus(it, s)">{{ STATUS[s] }}</button>
                    }
                  </div>
                </div>
                <span class="c11 c-sec">{{ it.kind === 'project' ? 'Projet' : (it.resources[0]?.kindLabel ?? 'Certification') }} · {{ PRIORITY[it.priority] }} ·
                  environ {{ it.weeks }} semaine{{ it.weeks > 1 ? 's' : '' }}</span>
                @if (it.detail.why) { <p class="b13">{{ it.detail.why }}</p> }
                <p class="b13"><span class="lbl">{{ it.kind === 'project' ? 'À construire' : 'À pratiquer' }} :</span> {{ it.detail.practice }}</p>
                @if (it.detail.cvAfter) { <p class="b13"><span class="lbl">Résultat attendu :</span> {{ it.detail.cvAfter }}</p> }
                @if (it.resources.length) {
                  <p class="c11 c-sec">Ressources : @for (r of it.resources; track r.id) {
                    <a [href]="r.url" target="_blank" rel="noopener">{{ r.name }}</a> ({{ r.price }}, vérifié le {{ fmtDay(r.checkedOn) }}) }</p>
                }
                @if (it.detail.offers.length) {
                  <p class="c11 c-sec">Offres liées : @for (o of it.detail.offers; track o.id) {
                    <a [href]="o.url" target="_blank" rel="noopener">{{ o.title }}</a>{{ $last ? '' : ' · ' }} }</p>
                }
                @if (it.proposal) {
                  <div class="callout brand offer" role="status">
                    <b class="b13">Bravo ! Ajouter à votre profil ?</b>
                    <span class="c11">Rien n’est ajouté sans votre accord. Corrigez si besoin.</span>
                    <label class="c11">Titre <input class="input" [(ngModel)]="edit(it).title" /></label>
                    @if (it.proposal.kind === 'education') { <label class="c11">Organisme <input class="input" [(ngModel)]="edit(it).org" /></label> }
                    <label class="c11">Texte <textarea class="input" rows="2" [(ngModel)]="edit(it).text"></textarea></label>
                    @if (it.proposal.skills.length) {
                      <div class="skills c11">Compétences :
                        @for (k of it.proposal.skills; track k) {
                          <label><input type="checkbox" [checked]="edit(it).skills.includes(k)" (change)="toggle(it, k)" /> {{ k }}</label>
                        }
                      </div>
                    }
                    <div class="row">
                      <button class="btn btn-primary btn-sm" type="button" [disabled]="busy() === it.id" (click)="answer(it, true)">Ajouter à mon profil</button>
                      <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy() === it.id" (click)="answer(it, false)">Non merci</button>
                    </div>
                  </div>
                } @else if (it.profileStatus === 'added') {
                  <span class="c11 c-sec"><svg nrIcon="check" class="ic-12"></svg> Ajouté à votre profil</span>
                }
              </div>
            }
          </section>
        }
      }
      <nr-confirm [(ask)]="ask" />
    </main>
  `,
})
export class GrowthRoadmap extends PlanBase {
  protected readonly statuses: Status[] = ['todo', 'doing', 'done'];
  protected readonly busy = signal<string | null>(null);
  private readonly edits = new Map<string, { title: string; org: string; text: string; skills: string[] }>();

  protected edit(it: Item): { title: string; org: string; text: string; skills: string[] } {
    let e = this.edits.get(it.id);
    if (!e && it.proposal) {
      e = { title: it.proposal.title, org: it.proposal.org, text: it.proposal.text, skills: [...it.proposal.skills] };
      this.edits.set(it.id, e);
    }
    return e!;
  }

  protected toggle(it: Item, skill: string): void {
    const e = this.edit(it);
    e.skills = e.skills.includes(skill) ? e.skills.filter((s) => s !== skill) : [...e.skills, skill];
  }

  protected async setStatus(it: Item, status: Status): Promise<void> {
    if (it.status === status) {
      return;
    }
    this.busy.set(it.id);
    try {
      this.replace(await this.api.patch<Item>(`/api/career/growth/plan/items/${it.id}`, { status }));
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }

  protected async answer(it: Item, accept: boolean): Promise<void> {
    this.busy.set(it.id);
    try {
      const body = accept ? { accept, ...this.edit(it) } : { accept };
      this.replace(await this.api.post<Item>(`/api/career/growth/plan/items/${it.id}/profile`, body));
      this.edits.delete(it.id);
      if (accept) {
        this.toaster.ok('Ajouté à votre profil.');
      }
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(null);
    }
  }

  private replace(item: Item): void {
    const plan = this.plan();
    if (!plan) {
      return;
    }
    const phases = plan.phases.map((p) => ({ ...p, items: p.items.map((i) => (i.id === item.id ? item : i)) }));
    const all = phases.flatMap((p) => p.items);
    const count = (s: Status) => all.filter((i) => i.status === s).length;
    this.plan.set({ ...plan, phases, counts: { todo: count('todo'), doing: count('doing'), done: count('done') } });
  }
}
