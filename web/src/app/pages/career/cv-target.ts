import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, messageOf, toApiError } from '../../core/api';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { templateInfo } from './cv-templates';
import { CvSummary } from './cvs';

/** « CV par objectif » (CV-5): what /api/career/cv-target answers. */
interface Sector { id: string; label: string; template: string }
interface OfferChoice { id: string; title: string; company: string }
interface Options { sectors: Sector[]; applications: OfferChoice[] }

interface Proposal {
  entries?: { kind: string; title: string; org?: string; dates?: string; text?: string }[];
  skills?: { name: string; evidence?: string }[];
  languages?: { name: string; level?: string }[];
  quote?: string;
}
interface Question { id: string; question: string; why: string; kind: string; status: string; answer: string | null; proposal: Proposal | null }
interface Compare {
  title: string; score: number; matched: string[]; missing: string[];
  requirements: { label: string; met: 'yes' | 'no' | 'partly' | 'unknown'; detail: string }[];
  unmet: string[]; summary: string; note: string;
}
interface TargetView {
  cvId: string; name: string; role: string; sector: string; sectorLabel: string; template: string; source: string;
  goal: string | null; offerTitle: string | null;
  view: {
    by: 'ai' | 'rules'; change: boolean; from: string; to: string; aiError?: string;
    changes: { label: string; value: string }[]; transferable: { label: string; proof: string }[];
    gaps: string[]; notes: string[];
  };
  compare: Compare | null; question: Question | null; questionsLeft: number; aiError: string | null; updatedAt: string;
}

type From = 'profile' | 'cv';
type For = 'goal' | 'application' | 'text' | 'job';

/** « Créer un CV » (/app/cv/creer): from the profile or a CV, for a goal, an offer or a pasted description. */
@Component({
  selector: 'nr-cv-target-new',
  imports: [FormsModule, RouterLink, Icon],
  styles: `
    .pick { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 8px }
    .pick button { text-align: start; border: 1px solid var(--border-strong); background: #fff; border-radius: 10px; padding: 10px; cursor: pointer;
      display: flex; flex-direction: column; gap: 4px; font: inherit; color: inherit }
    .pick button.is-on { border-color: #2f7053; background: var(--bg-brand-soft) }
    .pick button:disabled { opacity: .55; cursor: not-allowed }
    .part { display: flex; flex-direction: column; gap: 12px }
    .num { display: inline-flex; width: 22px; height: 22px; border-radius: 50%; align-items: center; justify-content: center;
      background: var(--bg-brand-soft); color: var(--text-brand); font: 600 12px/1 var(--font); margin-inline-end: 6px }
  `,
  template: `
    <main class="main" style="max-width: 860px">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Créer un CV</h1>
          <p class="b13 c-sec">Un CV pour un poste précis. L’IA choisit et range vos informations. Elle n’invente rien.</p>
        </div>
        <a class="btn btn-ghost btn-sm" routerLink="/app/mes-cv"><svg nrIcon="arrow-left"></svg>Mes CV</a>
      </div>

      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (options() === null || cvs() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <section class="card part">
          <h2 class="h16"><span class="num">1</span>À partir de</h2>
          <div class="pick" role="radiogroup" aria-label="À partir de">
            <button type="button" role="radio" [attr.aria-checked]="from() === 'profile'" [class.is-on]="from() === 'profile'" (click)="from.set('profile')">
              <b class="t13">Mon profil</b><span class="c11 c-sec">Tout ce que vous avez dit à nextrole.</span></button>
            <button type="button" role="radio" [attr.aria-checked]="from() === 'cv'" [class.is-on]="from() === 'cv'" [disabled]="!cvs()!.length"
                    (click)="from.set('cv'); sourceId.set(sourceId() || cvs()![0].id)">
              <b class="t13">Un de mes CV</b><span class="c11 c-sec">Un CV créé ou importé.</span></button>
          </div>
          @if (from() === 'cv') {
            <label class="field"><span class="lbl">CV de départ</span>
              <span class="input"><select [ngModel]="sourceId()" (ngModelChange)="sourceId.set($event)">
                @for (c of cvs(); track c.id) { <option [value]="c.id">{{ c.name }}</option> }
              </select></span></label>
          }
        </section>

        <section class="card part">
          <h2 class="h16"><span class="num">2</span>Pour quel poste ?</h2>
          <div class="pick" role="radiogroup" aria-label="Pour quel poste">
            @if (jobId) {
              <button type="button" role="radio" [attr.aria-checked]="aim() === 'job'" [class.is-on]="aim() === 'job'" (click)="aim.set('job')">
                <b class="t13">L’offre choisie</b><span class="c11 c-sec">L’offre ouverte dans la recherche.</span></button>
            }
            <button type="button" role="radio" [attr.aria-checked]="aim() === 'goal'" [class.is-on]="aim() === 'goal'" (click)="aim.set('goal')">
              <b class="t13">Un objectif</b><span class="c11 c-sec">Dites-le avec vos mots.</span></button>
            <button type="button" role="radio" [attr.aria-checked]="aim() === 'application'" [class.is-on]="aim() === 'application'"
                    [disabled]="!options()!.applications.length" (click)="aim.set('application'); applicationId.set(applicationId() || options()!.applications[0].id)">
              <b class="t13">Une de mes offres</b><span class="c11 c-sec">Une offre de vos candidatures.</span></button>
            <button type="button" role="radio" [attr.aria-checked]="aim() === 'text'" [class.is-on]="aim() === 'text'" (click)="aim.set('text')">
              <b class="t13">Une offre collée</b><span class="c11 c-sec">Collez le texte de l’offre.</span></button>
          </div>
          @if (aim() === 'goal') {
            <label class="field"><span class="lbl">Votre objectif</span>
              <span class="input"><input [ngModel]="goal()" (ngModelChange)="goal.set($event)" maxlength="300" placeholder="Ex. : serveur dans un restaurant"></span></label>
          } @else if (aim() === 'application') {
            <label class="field"><span class="lbl">Offre</span>
              <span class="input"><select [ngModel]="applicationId()" (ngModelChange)="applicationId.set($event)">
                @for (a of options()!.applications; track a.id) { <option [value]="a.id">{{ a.title }}{{ a.company ? ' · ' + a.company : '' }}</option> }
              </select></span></label>
          } @else if (aim() === 'text') {
            <label class="field"><span class="lbl">Texte de l’offre</span>
              <span class="input area"><textarea rows="8" [ngModel]="text()" (ngModelChange)="text.set($event)" maxlength="20000"
                placeholder="Collez ici toute l’offre."></textarea></span></label>
          }
          <div class="grid2">
            <label class="field"><span class="lbl">Poste visé {{ aim() === 'goal' ? '(si différent)' : '' }}</span>
              <span class="input"><input [ngModel]="role()" (ngModelChange)="role.set($event)" maxlength="120" placeholder="Ex. : Serveur"></span></label>
            <label class="field"><span class="lbl">Secteur</span>
              <span class="input"><select [ngModel]="sector()" (ngModelChange)="sector.set($event)">
                <option value="">Je ne sais pas</option>
                @for (s of options()!.sectors; track s.id) { <option [value]="s.id">{{ s.label }}</option> }
              </select></span></label>
          </div>
        </section>

        <section class="card part">
          <h2 class="h16"><span class="num">3</span>Le CV</h2>
          <div class="grid2">
            <label class="field"><span class="lbl">Nom du CV (facultatif)</span>
              <span class="input"><input [ngModel]="name()" (ngModelChange)="name.set($event)" maxlength="80" placeholder="Ex. : CV restaurant"></span></label>
            <label class="field"><span class="lbl">Langue</span>
              <span class="input"><select [ngModel]="language()" (ngModelChange)="language.set($event)">
                <option value="fr">Français</option><option value="en">Anglais</option>
              </select></span></label>
          </div>
          @if (busy()) { <p class="b13 c-sec row"><span class="spin"></span>L’IA prépare votre CV. Cela peut prendre une minute.</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-primary" type="button" [disabled]="busy() || !ready()" (click)="create()"><svg nrIcon="sparkle"></svg>Créer le CV</button>
          </div>
        </section>
      }
    </main>
  `,
})
export class CvTargetNew {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toaster = inject(Toaster);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;
  protected readonly jobId = this.query.get('offre');
  protected readonly options = signal<Options | null>(null);
  protected readonly cvs = signal<CvSummary[] | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly from = signal<From>(this.query.get('de') ? 'cv' : 'profile');
  protected readonly sourceId = signal(this.query.get('de') ?? '');
  protected readonly aim = signal<For>(this.jobId ? 'job' : this.query.get('candidature') ? 'application' : 'goal');
  protected readonly applicationId = signal(this.query.get('candidature') ?? '');
  /** ?poste=…: from a job of « Mes métiers ». */
  protected readonly goal = signal((this.query.get('poste') ?? '').slice(0, 300));
  protected readonly text = signal('');
  protected readonly role = signal('');
  protected readonly sector = signal('');
  protected readonly name = signal('');
  protected readonly language = signal<'fr' | 'en'>('fr');
  protected readonly ready = computed(() => {
    if (this.from() === 'cv' && !this.sourceId()) return false;
    switch (this.aim()) {
      case 'goal': return !!(this.goal().trim() || this.role().trim());
      case 'application': return !!this.applicationId();
      case 'text': return this.text().trim().length >= 60;
      default: return true;
    }
  });

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.error.set('');
    try {
      const [options, cvs] = await Promise.all([
        this.api.get<Options>('/api/career/cv-target/options'), this.api.get<CvSummary[]>('/api/career/cvs')]);
      this.options.set(options);
      this.cvs.set(cvs);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async create(): Promise<void> {
    this.busy.set(true);
    const aim = this.aim();
    try {
      const made = await this.api.post<TargetView>('/api/career/cv-target', {
        source: this.from(), sourceCvId: this.from() === 'cv' ? this.sourceId() : null,
        goal: aim === 'goal' ? this.goal().trim() || null : null,
        role: this.role().trim() || null, sector: this.sector() || null,
        jobId: aim === 'job' ? this.jobId : null,
        applicationId: aim === 'application' ? this.applicationId() : null,
        text: aim === 'text' ? this.text().trim() : null,
        name: this.name().trim() || null, language: this.language(),
      });
      this.toaster.ok(made.aiError ?? 'CV créé');
      await this.router.navigate(['/app/cv', made.cvId, 'objectif']);
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}

/** A CV made for a goal (/app/cv/:id/objectif): what changed, the questions one at a time, the comparison with an offer. */
@Component({
  selector: 'nr-cv-target',
  imports: [FormsModule, RouterLink, Icon],
  styles: `
    .cols { display: grid; grid-template-columns: minmax(0, 3fr) minmax(0, 2fr); gap: 16px; align-items: start }
    .col { display: flex; flex-direction: column; gap: 16px; min-width: 0 }
    dl { display: grid; grid-template-columns: minmax(120px, auto) 1fr; gap: 6px 12px; margin: 0 }
    dt { font: 600 12px/18px var(--font); color: var(--text-secondary) }
    dd { margin: 0; font: 400 13px/19px var(--font); overflow-wrap: anywhere }
    ul { margin: 0; padding-inline-start: 18px; display: flex; flex-direction: column; gap: 4px; font: 400 13px/19px var(--font) }
    .chips { display: flex; flex-wrap: wrap; gap: 6px }
    .q { font: 600 15px/22px var(--font); margin: 0 }
    @media (max-width: 860px) { .cols { grid-template-columns: 1fr } }
  `,
  template: `
    <main class="main" style="max-width: 1100px">
      @if (missing()) {
        <div class="empty">
          <b>Ce CV n’a pas été créé pour un objectif</b>
          <span>Créez un CV pour un poste précis : l’IA range vos informations pour ce poste.</span>
          <span class="row wrap" style="justify-content: center">
            <a class="btn btn-primary" routerLink="/app/cv/creer"><svg nrIcon="sparkle"></svg>Créer un CV</a>
            <a class="btn btn-secondary" [routerLink]="['/app/cv', id]">Ouvrir le CV</a>
          </span>
        </div>
      } @else if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (t() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let v = t()!;
        <div class="ph">
          <div class="hd">
            <h1 class="d28">{{ v.name }}</h1>
            <p class="b13 c-sec">Pour : {{ v.role }} · {{ v.sectorLabel }}{{ v.view.change ? ' · changement de secteur' : '' }}</p>
          </div>
          <div class="row wrap">
            <a class="btn btn-primary btn-sm" [routerLink]="['/app/cv', v.cvId]"><svg nrIcon="edit"></svg>Ouvrir le CV</a>
            <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="remake()"><svg nrIcon="refresh"></svg>Refaire avec l’IA</button>
            <a class="btn btn-ghost btn-sm" routerLink="/app/mes-cv"><svg nrIcon="arrow-left"></svg>Mes CV</a>
          </div>
        </div>
        @if (v.view.aiError || v.aiError) {
          <div class="callout warn" role="status">{{ v.aiError || v.view.aiError }}</div>
        }
        @if (busy()) { <div class="loading"><span class="spin"></span>L’IA refait votre CV…</div> }

        <div class="cols">
          <div class="col">
            <section class="card">
              <h2 class="h16">Ce qui a changé</h2>
              <dl>
                @for (c of v.view.changes; track $index) { <dt>{{ c.label }}</dt><dd>{{ c.value }}</dd> }
              </dl>
              <p class="c11 c-sec">Modèle : {{ templateLabel(v.template) }}. Ce qui est masqué reste dans le CV : vous pouvez le remettre dans l’éditeur.</p>
            </section>

            @if (v.view.transferable.length) {
              <section class="card">
                <h2 class="h16">Vos atouts pour ce poste</h2>
                <ul>
                  @for (a of v.view.transferable; track a.label) { <li><b>{{ a.label }}</b> : prouvé par « {{ a.proof }} »</li> }
                </ul>
              </section>
            }

            <section class="card">
              <h2 class="h16">Ce qui manque</h2>
              @if (v.view.gaps.length) {
                <ul>@for (g of v.view.gaps; track g) { <li>{{ g }}</li> }</ul>
                <p class="c11 c-sec">Rien de cela n’est ajouté à votre CV. Si vous l’avez fait, dites-le en répondant aux questions.</p>
              } @else {
                <p class="b13 c-sec">Rien de précis pour le moment.</p>
              }
              @if (v.view.notes.length) {
                <details><summary class="c11">Ce que nextrole a refusé ({{ v.view.notes.length }})</summary>
                  <ul>@for (n of v.view.notes; track $index) { <li class="c11">{{ n }}</li> }</ul></details>
              }
            </section>
          </div>

          <div class="col">
            <section class="card" aria-live="polite">
              <div class="row between"><h2 class="h16">Une question</h2>
                @if (v.questionsLeft) { <span class="badge bd-n">encore {{ v.questionsLeft }}</span> }</div>
              @if (v.question; as q) {
                <p class="q">{{ q.question }}</p>
                @if (q.why) { <p class="c11 c-sec">Pourquoi : {{ q.why }}</p> }
                @if (q.status === 'open') {
                  <label class="field"><span class="lbl">Votre réponse</span>
                    <span class="input area"><textarea rows="4" maxlength="2000" [ngModel]="answer()" (ngModelChange)="answer.set($event)"></textarea></span></label>
                  <div class="row" style="justify-content: flex-end">
                    <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="skip(q)">Passer</button>
                    <button class="btn btn-primary btn-sm" type="button" [disabled]="busy() || !answer().trim()" (click)="send(q)">Répondre</button>
                  </div>
                } @else if (q.proposal; as p) {
                  <p class="b13">Nous ajouterions à votre profil :</p>
                  <ul>
                    @for (e of p.entries ?? []; track $index) { <li>{{ e.title }}{{ e.org ? ' · ' + e.org : '' }}{{ e.dates ? ' · ' + e.dates : '' }}</li> }
                    @for (s of p.skills ?? []; track s.name) { <li>Compétence : {{ s.name }}</li> }
                    @for (l of p.languages ?? []; track l.name) { <li>Langue : {{ l.name }}</li> }
                    @if (p.quote) { <li>Vos mots : « {{ p.quote }} »</li> }
                  </ul>
                  <p class="c11 c-sec">Votre profil ne change pas tant que vous n’avez pas dit oui.</p>
                  <div class="row" style="justify-content: flex-end">
                    <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="decide(q, false)">Ne pas ajouter</button>
                    <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="decide(q, true)">Ajouter et refaire le CV</button>
                  </div>
                }
              } @else {
                <p class="b13 c-sec">Pas d’autre question pour le moment.</p>
              }
            </section>

            <section class="card">
              <h2 class="h16">Comparer avec une offre</h2>
              @if (shownCompare(); as c) {
                <p class="b13">{{ c.summary }}</p>
                @if (c.matched.length) {
                  <div class="chips" aria-label="Ce qui correspond">@for (m of c.matched; track m) { <span class="badge bd-s"><svg nrIcon="check"></svg>{{ m }}</span> }</div>
                }
                @if (c.unmet.length) {
                  <p class="b13" style="margin-top: 8px"><b>Ce que vous ne remplissez pas</b></p>
                  <ul>@for (u of c.unmet; track $index) { <li>{{ u }}</li> }</ul>
                }
                @for (r of c.requirements; track r.label) {
                  @if (r.met === 'partly') { <p class="callout" style="margin: 0"><svg nrIcon="info"></svg><span><b>{{ r.label }} :</b> {{ r.detail }}</span></p> }
                  @else if (r.met !== 'no') { <p class="c11 c-sec">{{ r.label }} : {{ r.detail }}</p> }
                }
                <p class="c11 c-sec">{{ c.note }}</p>
              }
              <label class="field"><span class="lbl">{{ shownCompare() ? 'Une autre offre' : 'Collez le texte d’une offre' }}</span>
                <span class="input area"><textarea rows="5" maxlength="20000" [ngModel]="offer()" (ngModelChange)="offer.set($event)"></textarea></span></label>
              @if (compareError()) { <div class="callout danger" role="alert">{{ compareError() }}</div> }
              <div class="row" style="justify-content: flex-end">
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="comparing() || offer().trim().length < 60" (click)="compare()">
                  @if (comparing()) { <span class="spin"></span> } Comparer</button>
              </div>
            </section>
          </div>
        </div>
      }
    </main>
  `,
})
export class CvTargetPage {
  private readonly api = inject(Api);
  private readonly toaster = inject(Toaster);
  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id') ?? '';
  protected readonly t = signal<TargetView | null>(null);
  protected readonly error = signal('');
  protected readonly missing = signal(false);
  protected readonly busy = signal(false);
  protected readonly answer = signal('');
  protected readonly offer = signal('');
  protected readonly comparing = signal(false);
  protected readonly compareError = signal('');
  protected readonly compared = signal<Compare | null>(null);
  protected readonly shownCompare = computed(() => this.compared() ?? this.t()?.compare ?? null);

  protected templateLabel(id: string): string {
    return templateInfo(id).label;
  }

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.error.set('');
    try {
      this.t.set(await this.api.get<TargetView>(`/api/career/cv-target/${this.id}`));
    } catch (e) {
      if (toApiError(e).status === 404) {
        this.missing.set(true);
      } else {
        this.error.set(messageOf(e));
      }
    }
  }

  protected remake(): Promise<void> {
    return this.run(() => this.api.post<TargetView>(`/api/career/cv-target/${this.id}/remake`), 'CV refait');
  }

  protected skip(q: Question): Promise<void> {
    return this.run(() => this.api.post<TargetView>(`/api/career/cv-target/questions/${q.id}/skip`, { cvId: this.id }));
  }

  protected send(q: Question): Promise<void> {
    return this.run(() => this.api.post<TargetView>(`/api/career/cv-target/questions/${q.id}/answer`,
      { cvId: this.id, text: this.answer().trim() }));
  }

  protected decide(q: Question, accept: boolean): Promise<void> {
    return this.run(() => this.api.post<TargetView>(`/api/career/cv-target/questions/${q.id}/accept`, { cvId: this.id, accept }),
      accept ? 'Ajouté à votre profil. Le CV est refait.' : 'Rien n’a été ajouté.');
  }

  protected async compare(): Promise<void> {
    this.comparing.set(true);
    this.compareError.set('');
    try {
      this.compared.set(await this.api.post<Compare>('/api/career/cv-target/compare', { cvId: this.id, text: this.offer().trim() }));
    } catch (e) {
      this.compareError.set(messageOf(e));
    } finally {
      this.comparing.set(false);
    }
  }

  private async run(call: () => Promise<TargetView>, done?: string): Promise<void> {
    this.busy.set(true);
    try {
      const next = await call();
      this.t.set(next);
      this.answer.set('');
      if (next.aiError) {
        this.toaster.error(next.aiError);
      } else if (done) {
        this.toaster.ok(done);
      }
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
