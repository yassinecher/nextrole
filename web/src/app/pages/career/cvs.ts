import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDateTime, fmtDay, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { templateInfo } from './cv-templates';
import { CvVersion, CvView } from './model';
import { ProfileTabs } from './profile';

/** One CV of « Mes CV », as GET /api/career/cvs lists it. */
export interface CvSummary {
  id: string; name: string; targetRole: string | null; sector: string | null; applicationId: string | null; jobId: string | null;
  primary: boolean; template: string; version: number; createdAt: string; updatedAt: string;
}

type From = 'profile' | 'empty' | 'copy';
interface Form { from: From; sourceId: string; name: string; targetRole: string; sector: string }

/** « Mes CV » (CV-1): one CV per target, one of them primary; open, copy, rename, delete. */
@Component({
  selector: 'nr-cv-library',
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm, ProfileTabs],
  host: { '(document:click)': 'menu.set(null)', '(document:keydown.escape)': 'menu.set(null)' },
  styles: `
    .cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 16px }
    .cvc { gap: 10px }
    .cvc.is-primary { border-color: var(--border-focus, #2f7053) }
    .meta { display: flex; flex-direction: column; gap: 2px }
    .acts { display: flex; flex-wrap: wrap; gap: 6px; margin-top: auto }
    .more { position: relative; display: inline-flex }
    .drop { position: absolute; top: calc(100% + 4px); inset-inline-end: 0; z-index: 30; min-width: 220px; padding: 6px; display: flex; flex-direction: column;
      background: #fff; border: 1px solid var(--border-default); border-radius: var(--r-md); box-shadow: var(--sh-overlay) }
    .drop > * { display: flex; align-items: center; gap: 10px; padding: 9px 10px; border: 0; border-radius: var(--r-sm); background: none;
      font: 400 13px/18px var(--font); color: var(--text-primary); text-align: start; text-decoration: none; cursor: pointer }
    .drop > *:hover { background: var(--bg-muted) }
    .drop .del { color: var(--text-danger) }
    .pick { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px }
    .pick a { color: inherit; text-decoration: none }
    .pick button, .pick a { text-align: start; border: 1px solid var(--border-strong); background: #fff; border-radius: 10px; padding: 10px; cursor: pointer;
      display: flex; flex-direction: column; gap: 4px }
    .pick button.is-on { border-color: #2f7053; background: var(--bg-brand-soft) }
    @media (max-width: 560px) { .pick { grid-template-columns: 1fr } }
  `,
  template: `
    <main class="main">
      <nr-profile-tabs />
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Mes CV</h1>
          <p class="b13 c-sec" style="max-width: 680px">Un CV par poste visé. Le CV principal sert pour vos candidatures et pour votre coach.</p>
        </div>
        @if (list()?.length) {
          <button class="btn btn-primary" type="button" (click)="openNew('profile')"><svg nrIcon="plus"></svg>Nouveau CV</button>
        }
      </div>

      @if (error()) {
        <div class="callout danger" role="alert"><span class="grow">{{ error() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (list() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!list()!.length) {
        <div class="empty">
          <b>Pas encore de CV</b>
          <span>Créez-le depuis votre profil : l’IA l’écrit avec vos mots, sans rien inventer.</span>
          <span class="row wrap" style="justify-content: center">
            <button class="btn btn-primary" type="button" (click)="openNew('profile')"><svg nrIcon="sparkle"></svg>Créer depuis mon profil</button>
            <a class="btn btn-secondary" routerLink="/app/cv/creer">Créer un CV pour un poste</a>
            <button class="btn btn-ghost" type="button" (click)="openNew('empty')">Partir d’un CV vide</button>
          </span>
        </div>
      } @else {
        <div class="cards" role="list">
          @for (c of list(); track c.id) {
            <article class="card cvc" [class.is-primary]="c.primary" role="listitem">
              <div class="row between start">
                <a class="h16" [routerLink]="['/app/cv', c.id]">{{ c.name }}</a>
                @if (c.primary) { <span class="badge bd-s">Principal</span> }
              </div>
              <div class="meta">
                <span class="b13">{{ target(c) || 'Aucun poste visé' }}</span>
                <span class="c11 c-sec">Modèle {{ template(c.template) }} · Modifié le {{ fmtDay(c.updatedAt) }}</span>
              </div>
              <div class="acts">
                <a class="btn btn-primary btn-sm" [routerLink]="['/app/cv', c.id]"><svg nrIcon="edit"></svg>Ouvrir</a>
                <a class="btn btn-secondary btn-sm" [routerLink]="['/app/cv', c.id, 'revue']"><svg nrIcon="check"></svg>Revue</a>
                <span class="more">
                  <button class="btn btn-ghost btn-sm" type="button" aria-haspopup="menu" [attr.aria-expanded]="menu() === c.id"
                          [attr.aria-label]="'Plus d’actions pour ' + c.name" (click)="menu.set(menu() === c.id ? null : c.id); $event.stopPropagation()">Plus<svg nrIcon="chevron-down"></svg></button>
                  @if (menu() === c.id) {
                    <span class="drop" role="menu">
                      @if (c.targetRole) { <a role="menuitem" [routerLink]="['/app/cv', c.id, 'objectif']"><svg nrIcon="sparkle" class="ic-14"></svg>Adapter au poste visé</a> }
                      @if (!c.primary) { <button role="menuitem" type="button" [disabled]="busy()" (click)="makePrimary(c)"><svg nrIcon="star" class="ic-14"></svg>Choisir comme principal</button> }
                      <button role="menuitem" type="button" (click)="openRename(c)"><svg nrIcon="edit" class="ic-14"></svg>Renommer</button>
                      <button role="menuitem" type="button" [disabled]="busy()" (click)="duplicate(c)"><svg nrIcon="copy" class="ic-14"></svg>Dupliquer</button>
                      @if (list()!.length > 1) { <button role="menuitem" type="button" class="del" (click)="askDelete(c)"><svg nrIcon="trash" class="ic-14"></svg>Supprimer</button> }
                    </span>
                  }
                </span>
              </div>
            </article>
          }
        </div>
      }
    </main>

    @if (form(); as f) {
      <nr-modal title="Nouveau CV" [width]="620" (closed)="form.set(null)">
        <div class="pick" role="radiogroup" aria-label="Point de départ">
          <a routerLink="/app/cv/creer"><b class="t13">Pour un poste ou une offre</b><span class="c11 c-sec">L’IA l’adapte à ce que vous visez.</span></a>
          <button type="button" role="radio" [attr.aria-checked]="f.from === 'profile'" [class.is-on]="f.from === 'profile'" (click)="f.from = 'profile'">
            <b class="t13">Depuis mon profil</b><span class="c11 c-sec">L’IA l’écrit avec vos mots.</span></button>
          <button type="button" role="radio" [attr.aria-checked]="f.from === 'empty'" [class.is-on]="f.from === 'empty'" (click)="f.from = 'empty'">
            <b class="t13">CV vide</b><span class="c11 c-sec">Vous l’écrivez vous-même.</span></button>
          <button type="button" role="radio" [attr.aria-checked]="f.from === 'copy'" [class.is-on]="f.from === 'copy'" [disabled]="!list()?.length"
                  (click)="f.from = 'copy'; f.sourceId = f.sourceId || list()![0].id">
            <b class="t13">Copie d’un CV</b><span class="c11 c-sec">Repartez d’un CV existant.</span></button>
        </div>
        @if (f.from === 'copy') {
          <label class="field"><span class="lbl">CV à copier</span>
            <span class="input"><select [(ngModel)]="f.sourceId">
              @for (c of list(); track c.id) { <option [value]="c.id">{{ c.name }}</option> }
            </select></span></label>
        }
        <label class="field"><span class="lbl">Nom du CV</span>
          <span class="input"><input [(ngModel)]="f.name" maxlength="80" placeholder="Ex. : CV Java"></span></label>
        <div class="grid2">
          <label class="field"><span class="lbl">Poste visé</span>
            <span class="input"><input [(ngModel)]="f.targetRole" maxlength="120" placeholder="Ex. : Développeur Java"></span></label>
          <label class="field"><span class="lbl">Secteur</span>
            <span class="input"><input [(ngModel)]="f.sector" maxlength="80" placeholder="Ex. : Banque"></span></label>
        </div>
        @if (busy() && f.from === 'profile') { <p class="b13 c-sec row"><span class="spin"></span>L’IA écrit votre CV. Cela peut prendre une minute.</p> }
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-ghost" type="button" (click)="form.set(null)">Annuler</button>
          <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="create(f)">Créer le CV</button>
        </div>
      </nr-modal>
    }

    @if (editing(); as e) {
      <nr-modal title="Renommer le CV" [width]="520" (closed)="editing.set(null)">
        <label class="field"><span class="lbl">Nom du CV</span>
          <span class="input"><input [(ngModel)]="e.name" maxlength="80" required></span></label>
        <div class="grid2">
          <label class="field"><span class="lbl">Poste visé</span>
            <span class="input"><input [(ngModel)]="e.targetRole" maxlength="120"></span></label>
          <label class="field"><span class="lbl">Secteur</span>
            <span class="input"><input [(ngModel)]="e.sector" maxlength="80"></span></label>
        </div>
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-ghost" type="button" (click)="editing.set(null)">Annuler</button>
          <button class="btn btn-primary" type="button" [disabled]="busy() || !e.name.trim()" (click)="rename(e)">Enregistrer</button>
        </div>
      </nr-modal>
    }
    <nr-confirm [(ask)]="ask" />
  `,
})
export class CvLibrary {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly toaster = inject(Toaster);
  protected readonly list = signal<CvSummary[] | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly form = signal<Form | null>(null);
  protected readonly editing = signal<(CvSummary & { targetRole: string; sector: string }) | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  /** The card whose « Plus » menu is open. */
  protected readonly menu = signal<string | null>(null);
  protected readonly fmtDay = fmtDay;

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.error.set('');
    try {
      this.list.set(await this.api.get<CvSummary[]>('/api/career/cvs'));
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected target(c: CvSummary): string {
    return [c.targetRole, c.sector].filter((x) => x?.trim()).join(' · ');
  }

  protected template(v: string): string {
    return templateInfo(v).label;
  }

  protected openNew(from: From): void {
    this.form.set({ from, sourceId: '', name: '', targetRole: '', sector: '' });
  }

  protected async create(f: Form): Promise<void> {
    this.busy.set(true);
    try {
      const cv = await this.api.post<CvView>('/api/career/cvs', {
        from: f.from, sourceId: f.from === 'copy' ? f.sourceId : null, name: f.name.trim() || null,
        targetRole: f.targetRole.trim() || null, sector: f.sector.trim() || null, email: this.auth.user()?.email ?? '',
      });
      this.form.set(null);
      this.toaster.ok(cv.aiError ?? 'CV créé');
      await this.router.navigate(['/app/cv', cv.id]);
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async duplicate(c: CvSummary): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.post<CvView>('/api/career/cvs', { from: 'copy', sourceId: c.id });
      this.toaster.ok('CV dupliqué');
      await this.load();
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected openRename(c: CvSummary): void {
    this.editing.set({ ...c, targetRole: c.targetRole ?? '', sector: c.sector ?? '' });
  }

  protected async rename(e: CvSummary & { targetRole: string; sector: string }): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.put<CvView>(`/api/career/cvs/${e.id}/details`, {
        name: e.name.trim(), targetRole: e.targetRole.trim() || null, sector: e.sector.trim() || null,
        applicationId: e.applicationId, jobId: e.jobId,
      });
      this.editing.set(null);
      this.toaster.ok('Enregistré');
      await this.load();
    } catch (err) {
      this.toaster.error(messageOf(err));
    } finally {
      this.busy.set(false);
    }
  }

  protected async makePrimary(c: CvSummary): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.post<CvView>(`/api/career/cvs/${c.id}/primary`);
      this.toaster.ok(`« ${c.name} » est votre CV principal`);
      await this.load();
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected askDelete(c: CvSummary): void {
    this.ask.set({
      title: `Supprimer « ${c.name} » ?`,
      text: c.primary
        ? 'Ce CV et toutes ses versions seront supprimés. Votre CV modifié le plus récemment deviendra le CV principal.'
        : 'Ce CV et toutes ses versions seront supprimés. Cette action est définitive.',
      confirm: 'Supprimer',
      danger: true,
      run: async () => {
        await this.api.delete(`/api/career/cvs/${c.id}`);
        this.toaster.ok('CV supprimé');
        await this.load();
      },
    });
  }
}

interface Part { key: string; label: string; status: 'added' | 'removed' | 'changed' | 'moved' | 'same'; before: string[]; after: string[]; items?: Part[] }
interface Diff {
  from: { id: string; n: number; note: string | null; createdAt: string };
  to: { id: string | null; n: number | null; note: string | null; createdAt: string };
  changed: number; parts: Part[];
}

const STATUS: Record<Part['status'], { label: string; cls: string }> = {
  added: { label: 'Ajouté', cls: 'bd-s' }, removed: { label: 'Supprimé', cls: 'bd-d' }, changed: { label: 'Modifié', cls: 'bd-w' },
  moved: { label: 'Déplacé', cls: 'bd-n' }, same: { label: 'Identique', cls: 'bd-o' },
};

/** Two versions of one CV, section by section (/app/cv/:id/comparer?de=…&a=…). */
@Component({
  selector: 'nr-cv-compare',
  imports: [FormsModule, RouterLink, Icon],
  styles: `
    .two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px }
    .side { border-radius: 10px; padding: 10px 12px; background: var(--bg-subtle); display: flex; flex-direction: column; gap: 4px; min-width: 0 }
    .side.before { background: #fbf1f0 }
    .side.after { background: #eef7f1 }
    .side p { margin: 0; font: 400 13px/19px var(--font); overflow-wrap: anywhere }
    .item { border-top: 1px solid var(--border-default); padding-top: 10px; display: flex; flex-direction: column; gap: 8px }
    @media (max-width: 700px) { .two { grid-template-columns: 1fr } }
  `,
  template: `
    <main class="main" style="max-width: 1100px">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Comparer deux versions</h1>
          <p class="b13 c-sec">{{ cvName() }}</p>
        </div>
        <a class="btn btn-ghost btn-sm" [routerLink]="['/app/cv', id]"><svg nrIcon="arrow-left"></svg>Retour au CV</a>
      </div>

      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (versions() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else if (!versions()!.length) {
        <div class="empty"><b>Pas encore de version</b><span>Enregistrez votre CV : chaque enregistrement garde une version.</span></div>
      } @else {
        <section class="card">
          <div class="grid2">
            <label class="field"><span class="lbl">Avant</span>
              <span class="input"><select [ngModel]="from()" (ngModelChange)="from.set($event); run()">
                @for (v of versions(); track v.id) { <option [value]="v.id">Version {{ v.n }} · {{ v.note || 'Modifiée à la main' }}</option> }
              </select></span></label>
            <label class="field"><span class="lbl">Après</span>
              <span class="input"><select [ngModel]="to()" (ngModelChange)="to.set($event); run()">
                <option value="">Version actuelle</option>
                @for (v of versions(); track v.id) { <option [value]="v.id">Version {{ v.n }} · {{ v.note || 'Modifiée à la main' }}</option> }
              </select></span></label>
          </div>
          <label class="row c11" style="gap: 8px"><input type="checkbox" [ngModel]="all()" (ngModelChange)="all.set($event)">Montrer aussi ce qui n’a pas changé</label>
        </section>

        @if (busy()) {
          <div class="loading"><span class="spin"></span>Comparaison…</div>
        } @else if (diff(); as d) {
          <p class="b13">
            @if (d.changed) { {{ plural(d.changed, 'partie modifiée', 'parties modifiées') }} entre la version {{ d.from.n }} ({{ fmtDateTime(d.from.createdAt) }}) et {{ d.to.n ? 'la version ' + d.to.n : 'la version actuelle' }}. }
            @else { Aucune différence entre ces deux versions. }
          </p>
          @for (p of shown(); track p.key) {
            <section class="card" [attr.aria-label]="p.label">
              <div class="row between"><h2 class="h16">{{ p.label }}</h2><span class="badge" [class]="'badge ' + status[p.status].cls">{{ status[p.status].label }}</span></div>
              @if (p.items?.length) {
                @for (i of p.items; track i.key) {
                  <div class="item">
                    <div class="row between"><b class="t13">{{ i.label }}</b><span [class]="'badge ' + status[i.status].cls">{{ status[i.status].label }}</span></div>
                    <div class="two">
                      <div class="side before"><span class="c11 c-sec">Avant</span>@for (l of i.before; track $index) { <p>{{ l }}</p> } @empty { <p class="c-sec">—</p> }</div>
                      <div class="side after"><span class="c11 c-sec">Après</span>@for (l of i.after; track $index) { <p>{{ l }}</p> } @empty { <p class="c-sec">—</p> }</div>
                    </div>
                  </div>
                }
              } @else if (p.status !== 'same' || p.before.length) {
                <div class="two">
                  <div class="side before"><span class="c11 c-sec">Avant</span>@for (l of p.before; track $index) { <p>{{ l }}</p> } @empty { <p class="c-sec">—</p> }</div>
                  <div class="side after"><span class="c11 c-sec">Après</span>@for (l of p.after; track $index) { <p>{{ l }}</p> } @empty { <p class="c-sec">—</p> }</div>
                </div>
              }
            </section>
          }
        }
      }
    </main>
  `,
})
export class CvCompareView {
  protected readonly plural = plural;
  private readonly api = inject(Api);
  private readonly route = inject(ActivatedRoute).snapshot;
  protected readonly id = this.route.paramMap.get('id') ?? '';
  protected readonly versions = signal<CvVersion[] | null>(null);
  protected readonly cvName = signal('');
  protected readonly from = signal(this.route.queryParamMap.get('de') ?? '');
  protected readonly to = signal(this.route.queryParamMap.get('a') ?? '');
  protected readonly all = signal(false);
  protected readonly diff = signal<Diff | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly status = STATUS;
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly shown = computed(() => (this.diff()?.parts ?? []).filter((p) => this.all() || p.status !== 'same'));

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      const base = `/api/career/cvs/${encodeURIComponent(this.id)}`;
      const [cv, list] = await Promise.all([this.api.get<CvView>(base), this.api.get<CvVersion[]>(`${base}/versions`)]);
      this.cvName.set(cv.name);
      this.versions.set(list);
      if (!list.length) return;
      if (!list.some((v) => v.id === this.from())) this.from.set(list.length > 1 ? list[1].id : list[0].id);
      if (this.to() && !list.some((v) => v.id === this.to())) this.to.set('');
      await this.run();
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async run(): Promise<void> {
    if (!this.from()) return;
    this.busy.set(true);
    try {
      const q = `from=${encodeURIComponent(this.from())}${this.to() ? `&to=${encodeURIComponent(this.to())}` : ''}`;
      this.diff.set(await this.api.get<Diff>(`/api/career/cvs/${encodeURIComponent(this.id)}/compare?${q}`));
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
