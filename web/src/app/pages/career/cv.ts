import { Component, computed, inject, input, model, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDateTime } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { CvPreview } from './cv-sheet';
import {
  CvItem, CvSection, CvTree, CvVersion, CvView, Lang, SECTION_LABELS, SectionType, TEMPLATES, Template, Text, clone,
  missing, pick, rid, side, withSide,
} from './model';
import { ProfileTabs } from './profile';

/** One text in French and English, as two inputs in the .bi grid of S05 (the host takes no box). */
@Component({
  selector: 'nr-bi',
  imports: [FormsModule],
  host: { style: 'display: contents' },
  styles: `
    .k { font: 600 12px/16px Inter, system-ui, sans-serif; color: #182c25 }
    .tg { font: 600 10px/1 Inter, system-ui, sans-serif; color: #5f6b65; background: #eaeeeb; border-radius: 4px; padding: 3px 5px; flex: none }
    .input.miss { border-color: #e3c27a; background: #fffbf2 }
    .input.area textarea { min-height: 64px }
    .ops { display: flex; gap: 2px; justify-content: flex-end }
  `,
  template: `
    <span class="k">{{ label() }}</span>
    @for (l of langs; track l) {
      @if (area()) {
        <span class="input area" [class.miss]="miss(l)"><span class="tg">{{ l.toUpperCase() }}</span>
          <textarea rows="3" [ngModel]="side(text(), l)" (ngModelChange)="set(l, $event)" [attr.aria-label]="label() + ' (' + l + ')'"
                    [placeholder]="miss(l) ? 'À traduire' : ''" [maxlength]="max()"></textarea></span>
      } @else {
        <span class="input" [class.miss]="miss(l)"><span class="tg">{{ l.toUpperCase() }}</span>
          <input type="text" [ngModel]="side(text(), l)" (ngModelChange)="set(l, $event)" [attr.aria-label]="label() + ' (' + l + ')'"
                 [placeholder]="miss(l) ? 'À traduire' : ''" [maxlength]="max()"></span>
      }
    }
    @if (ops()) { <span class="ops"><ng-content /></span> }
  `,
})
export class BiField {
  readonly label = input.required<string>();
  readonly area = input(false);
  readonly max = input(400);
  /** False in the three-column grids (.bi.nb), which have no buttons column. */
  readonly ops = input(true);
  readonly text = model<Text | undefined>();
  protected readonly langs: Lang[] = ['fr', 'en'];
  protected readonly side = side;

  protected miss(l: Lang): boolean {
    const t = this.text();
    const other: Lang = l === 'fr' ? 'en' : 'fr';
    return !side(t, l).trim() && !!side(t, other).trim();
  }

  protected set(l: Lang, value: string): void {
    this.text.set(withSide(this.text(), l, value));
  }
}

const NEW_SECTIONS: { type: SectionType; fr: string; en: string }[] = [
  { type: 'bullets', fr: 'Certifications', en: 'Certifications' },
  { type: 'lines', fr: 'Centres d’intérêt', en: 'Interests' },
  { type: 'jobs', fr: 'Expériences', en: 'Experience' },
  { type: 'projects', fr: 'Projets', en: 'Projects' },
  { type: 'education', fr: 'Formation', en: 'Education' },
  { type: 'skills', fr: 'Compétences', en: 'Skills' },
  { type: 'lines', fr: 'Langues', en: 'Languages' },
  { type: 'paragraph', fr: 'Autre', en: 'Other' },
];

/** Loads the CV and keeps the edited copy; S05 and S28 share it. */
abstract class CvBase {
  protected readonly api = inject(Api);
  protected readonly auth = inject(Auth);
  protected readonly toaster = inject(Toaster);
  protected readonly cv = signal<CvView | null>(null);
  protected readonly none = signal(false);
  protected readonly error = signal('');
  protected readonly busy = signal(false);

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    try {
      const cv = await this.api.get<CvView>('/api/career/cv');
      this.cv.set(cv);
      this.none.set(false);
      this.loaded(cv);
    } catch (e) {
      if (e instanceof ApiError && e.code === 'no_cv') this.none.set(true);
      else this.error.set(messageOf(e));
    }
  }

  protected loaded(_cv: CvView): void {}

  protected async put(tree: CvTree, ok = 'Enregistré'): Promise<boolean> {
    const cv = this.cv();
    if (!cv) return false;
    this.busy.set(true);
    try {
      const saved = await this.api.put<CvView>('/api/career/cv', { tree, version: cv.version });
      this.cv.set(saved);
      this.loaded(saved);
      if (ok) this.toaster.ok(ok);
      return true;
    } catch (e) {
      this.toaster.error(messageOf(e));
      return false;
    } finally {
      this.busy.set(false);
    }
  }
}

/** S05: the CV in French and English side by side, the preview, the PDF, the versions. */
@Component({
  selector: 'nr-cv-page',
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm, ProfileTabs, BiField, CvPreview],
  styleUrl: '../../../design/boards/S05-my-cv.css',
  template: `
    <main class="main">
      <nr-profile-tabs />
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (none()) {
        <section class="card" style="align-items: flex-start; gap: 14px; max-width: 720px">
          <h1 class="d28">Mon CV</h1>
          <p class="b13 c-sec">Pas encore de CV. Faites-le à partir de votre profil : l’IA l’écrit en français et en anglais avec vos mots, sans rien inventer.</p>
          <div class="row wrap">
            <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="create(false)"><svg nrIcon="sparkle"></svg>Créer depuis mon profil</button>
            <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="create(true)">Partir d’un CV vide</button>
            <a class="btn btn-ghost" routerLink="/app/premiers-pas">Faire l’entretien de départ</a>
          </div>
          @if (busy()) { <p class="b13 c-sec row"><span class="spin"></span>L’IA écrit votre CV. Cela peut prendre une minute.</p> }
        </section>
      } @else if (!draft()) {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      } @else {
        @let t = draft()!;
        <div class="ph">
          <div class="hd"><h1 class="d28">Mon CV</h1><p class="b13 c-sec">Vos coordonnées restent ici : elles ne sont jamais envoyées à l’IA.</p></div>
          <span class="row"><span class="badge bd-n">Version {{ cv()!.version }}</span>
            <button class="c11s" type="button" style="background: none; border: 0; cursor: pointer; color: #2f7053" (click)="openVersions()">Historique des versions</button></span>
        </div>
        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-head">
              <div class="card-h"><span class="row"><svg nrIcon="user"></svg><h2 class="h16" id="h-head">En-tête et coordonnées</h2></span></div>
              <div class="grid2" style="gap: 10px">
                <label class="field"><span class="lbl">Nom</span><span class="input"><input [ngModel]="pick(t.header.name, 'fr')" (ngModelChange)="t.header.name = $event; touch()" maxlength="80"></span></label>
                <label class="field"><span class="lbl">Ville</span><span class="input"><input [ngModel]="pick(t.header.location, 'fr')" (ngModelChange)="t.header.location = $event; touch()" maxlength="80"></span></label>
                <label class="field"><span class="lbl">E-mail</span><span class="input"><input type="email" [ngModel]="pick(t.header.email, 'fr')" (ngModelChange)="t.header.email = $event; touch()" maxlength="120"></span></label>
                <label class="field"><span class="lbl">Téléphone</span><span class="input"><input type="tel" [ngModel]="pick(t.header.phone, 'fr')" (ngModelChange)="t.header.phone = $event; touch()" maxlength="40"></span></label>
              </div>
              <div class="bi nb"><span></span><span class="lh">Français</span><span class="lh">English</span>
                <nr-bi [ops]="false" label="Titre" [max]="120" [(text)]="t.header.title" (textChange)="touch()" /></div>
              <div style="display: flex; flex-direction: column; gap: 8px">
                <span class="lbl">Liens</span>
                @for (l of t.header.links; track l.id) {
                  <div class="row" style="gap: 8px">
                    <span class="input" style="flex: 0 1 160px"><input [ngModel]="pick(l.label, 'fr')" (ngModelChange)="l.label = $event; touch()" placeholder="GitHub" maxlength="40" aria-label="Nom du lien"></span>
                    <span class="input grow"><input [(ngModel)]="l.url" (ngModelChange)="touch()" placeholder="https://…" maxlength="200" aria-label="Adresse du lien"></span>
                    <button class="ib ib-ghost ib-sm" type="button" aria-label="Retirer le lien" (click)="removeLink(l.id)"><svg nrIcon="trash"></svg></button>
                  </div>
                }
                @if (t.header.links.length < 6) {
                  <div class="row"><button class="btn btn-secondary btn-sm" type="button" (click)="addLink()"><svg nrIcon="plus"></svg>Ajouter un lien</button></div>
                }
              </div>
            </section>
            <section class="card" aria-labelledby="h-sum">
              <div class="card-h"><h2 class="h16" id="h-sum">Résumé</h2></div>
              <div class="bi nb"><span></span><span class="lh">Français</span><span class="lh">English</span>
                <nr-bi [ops]="false" label="Deux ou trois phrases" [area]="true" [max]="1500" [(text)]="t.summary" (textChange)="touch()" /></div>
            </section>
            @for (s of t.sections; track s.id; let si = $index) {
              <section class="card" [attr.aria-label]="pick(s.title, 'fr')">
                <div class="card-h"><span class="row"><h2 class="h16">{{ pick(s.title, 'fr') || 'Section' }}</h2><span class="c11 c-sec">{{ typeLabel(s.type) }}</span>
                  @if (t.hidden[s.id]) { <span class="badge bd-n">Masquée</span> }</span>
                  <span class="row" style="gap: 2px">
                    <button class="ib ib-ghost ib-sm" type="button" aria-label="Monter la section" [disabled]="si === 0" (click)="move(t.sections, si, -1)"><svg nrIcon="chevron-up"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" aria-label="Descendre la section" [disabled]="si === t.sections.length - 1" (click)="move(t.sections, si, 1)"><svg nrIcon="chevron-down"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="t.hidden[s.id] ? 'Montrer la section dans le PDF' : 'Masquer la section du PDF'" (click)="toggleHidden(s.id)"><svg nrIcon="eye"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" aria-label="Supprimer la section" (click)="removeSection(s)"><svg nrIcon="trash"></svg></button>
                  </span></div>
                <div class="bi nb"><span></span><span class="lh">Français</span><span class="lh">English</span>
                  <nr-bi [ops]="false" label="Titre de la section" [max]="60" [(text)]="s.title" (textChange)="touch()" /></div>
                @for (i of s.items; track i.id; let ii = $index) {
                  @if (open() === i.id) {
                    <div class="box">
                      <div class="row between"><b class="c11s c-sec">Élément {{ ii + 1 }}</b>
                        <span class="row" style="gap: 2px">
                          <button class="ib ib-ghost ib-sm" type="button" aria-label="Monter" [disabled]="ii === 0" (click)="move(s.items, ii, -1)"><svg nrIcon="chevron-up"></svg></button>
                          <button class="ib ib-ghost ib-sm" type="button" aria-label="Descendre" [disabled]="ii === s.items.length - 1" (click)="move(s.items, ii, 1)"><svg nrIcon="chevron-down"></svg></button>
                          <button class="btn btn-ghost btn-sm" type="button" (click)="toggleHidden(i.id)">{{ t.hidden[i.id] ? 'Montrer dans le PDF' : 'Masquer du PDF' }}</button>
                          <button class="btn btn-ghost btn-sm" type="button" (click)="removeItem(s, ii)">Supprimer</button>
                          <button class="btn btn-secondary btn-sm" type="button" (click)="open.set(null)">Fermer</button>
                        </span></div>
                      <div class="bi"><span></span><span class="lh">Français</span><span class="lh">English</span><span></span>
                        @switch (s.type) {
                          @case ('jobs') {
                            <nr-bi label="Poste" [max]="200" [(text)]="i.title" (textChange)="touch()" />
                            <nr-bi label="Dates" [max]="200" [(text)]="i.date" (textChange)="touch()" />
                          }
                          @case ('projects') {
                            <nr-bi label="Projet" [max]="200" [(text)]="i.name" (textChange)="touch()" />
                            <nr-bi label="Dates" [max]="200" [(text)]="i.date" (textChange)="touch()" />
                            <nr-bi label="En une phrase" [max]="800" [(text)]="i.text" (textChange)="touch()" />
                          }
                          @case ('education') {
                            <nr-bi label="Diplôme" [max]="200" [(text)]="i.degree" (textChange)="touch()" />
                            <nr-bi label="Dates" [max]="200" [(text)]="i.date" (textChange)="touch()" />
                            <nr-bi label="Détail" [max]="800" [(text)]="i.text" (textChange)="touch()" />
                          }
                          @case ('skills') {
                            <nr-bi label="Groupe" [max]="200" [(text)]="i.label" (textChange)="touch()" />
                          }
                          @default {
                            <nr-bi label="Texte" [area]="s.type === 'paragraph'" [max]="800" [(text)]="i.text" (textChange)="touch()" />
                          }
                        }
                        @if (s.type === 'jobs' || s.type === 'projects') {
                          @for (b of i.bullets ?? []; track b.id; let bi = $index) {
                            <nr-bi [label]="'Point ' + (bi + 1)" [(text)]="b.text" (textChange)="touch()">
                              <button class="ib ib-ghost ib-sm" type="button" aria-label="Monter le point" [disabled]="bi === 0" (click)="move(i.bullets!, bi, -1)"><svg nrIcon="chevron-up"></svg></button>
                              <button class="ib ib-ghost ib-sm" type="button" aria-label="Retirer le point" (click)="removeBullet(i, bi)"><svg nrIcon="trash"></svg></button>
                            </nr-bi>
                          }
                        }
                      </div>
                      @if (s.type === 'jobs' || s.type === 'projects') {
                        <div class="grid2" style="gap: 10px">
                          <label class="field"><span class="lbl">{{ s.type === 'jobs' ? 'Entreprise, ville' : 'Cadre' }}</span><span class="input"><input [ngModel]="pick(i.where, 'fr')" (ngModelChange)="i.where = $event; touch()" maxlength="200"></span></label>
                          <label class="field"><span class="lbl">Outils (séparés par des virgules)</span><span class="input"><input [ngModel]="termsOf(i)" (ngModelChange)="setTerms(i, $event)"></span></label>
                        </div>
                        <div class="row"><button class="btn btn-secondary btn-sm" type="button" (click)="addBullet(i)"><svg nrIcon="plus"></svg>Ajouter un point</button></div>
                      }
                      @if (s.type === 'education') {
                        <div class="grid2" style="gap: 10px">
                          <label class="field"><span class="lbl">École</span><span class="input"><input [ngModel]="pick(i.school, 'fr')" (ngModelChange)="i.school = $event; touch()" maxlength="200"></span></label>
                          <label class="field"><span class="lbl">Ville</span><span class="input"><input [ngModel]="pick(i.place, 'fr')" (ngModelChange)="i.place = $event; touch()" maxlength="200"></span></label>
                        </div>
                      }
                      @if (s.type === 'skills') {
                        <label class="field"><span class="lbl">Compétences (séparées par des virgules)</span><span class="input"><input [ngModel]="termsOf(i)" (ngModelChange)="setTerms(i, $event)"></span></label>
                      }
                    </div>
                  } @else {
                    <button class="sec" type="button" style="width: 100%; background: none; border-left: 0; border-right: 0; border-top: 0; cursor: pointer; text-align: left" (click)="open.set(i.id)">
                      <svg nrIcon="chevron-right" class="ic-14"></svg><span class="c11s c-sec">Élément {{ ii + 1 }}</span>
                      <span class="b13 grow" [class.c-sec]="t.hidden[i.id]">{{ summary(s, i) || 'Vide' }}</span>
                      @if (t.hidden[i.id]) { <span class="badge bd-n">Masqué</span> }
                    </button>
                  }
                }
                <div class="row"><button class="btn btn-secondary btn-sm" type="button" (click)="addItem(s)"><svg nrIcon="plus"></svg>Ajouter</button></div>
              </section>
            }
            <section class="card">
              <div class="row wrap" style="gap: 8px"><span class="b13">Ajouter une section</span>
                <span class="sel" style="min-width: 200px"><select [(ngModel)]="newSection" aria-label="Type de section">
                  @for (n of newSections; track $index) { <option [ngValue]="n">{{ n.fr }}</option> }</select><svg nrIcon="chevron-down"></svg></span>
                <button class="btn btn-secondary btn-sm" type="button" (click)="addSection()"><svg nrIcon="plus"></svg>Ajouter</button></div>
            </section>
            @if (dirty()) {
              <div class="savebar" role="region" aria-label="Enregistrer" style="position: sticky; bottom: 16px; z-index: 3">
                <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="save()">Enregistrer</button>
                <button class="btn btn-ghost" type="button" (click)="undo()">Annuler les modifications</button>
                <span class="c11 c-sec">Modifications non enregistrées</span></div>
            }
          </div>
          <aside class="sc">
            @if (warnings().length) {
              <div class="callout warn"><div><b class="t13">Avant le PDF</b>
                <ul style="margin: 4px 0 0; padding-left: 18px">@for (w of warnings(); track w) { <li class="p12">{{ w }}</li> }</ul></div></div>
            }
            <section class="card" aria-labelledby="h-pdf">
              <h2 class="h16" id="h-pdf">PDF</h2>
              <div class="row wrap">
                <button class="btn btn-primary" type="button" [disabled]="dirty()" (click)="pdf('fr')"><svg nrIcon="download"></svg>PDF en français</button>
                <button class="btn btn-secondary" type="button" [disabled]="dirty()" (click)="pdf('en')">PDF en anglais</button>
              </div>
              <span class="c11 c-sec">{{ dirty() ? 'Enregistrez d’abord vos modifications.' : 'La page s’ouvre : choisissez « Enregistrer au format PDF ».' }}</span>
              @if (missingEn() || missingFr()) {
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="dirty() || busy()" (click)="translate(missingEn() ? 'en' : 'fr')">
                  <svg nrIcon="sparkle"></svg>Traduire avec l’IA ({{ missingEn() || missingFr() }} {{ (missingEn() || missingFr()) > 1 ? 'textes' : 'texte' }})</button>
              }
              <hr class="divider">
              <div class="row between wrap"><span class="c11 c-sec">Aperçu · {{ lang() === 'fr' ? 'français' : 'anglais' }}</span>
                <div class="seg" role="group" aria-label="Langue de l’aperçu">
                  <button type="button" [class.is-active]="lang() === 'fr'" [attr.aria-pressed]="lang() === 'fr'" (click)="lang.set('fr')">FR</button>
                  <button type="button" [class.is-active]="lang() === 'en'" [attr.aria-pressed]="lang() === 'en'" (click)="lang.set('en')">EN</button>
                </div></div>
              <nr-cv-preview [tree]="preview()" [lang]="lang()" />
              <span class="c11 c-sec">Le trait pointillé marque la fin de la première page.</span>
            </section>
            <section class="card" aria-labelledby="h-layout">
              <div class="card-h"><h2 class="h16" id="h-layout">Mise en page</h2><a class="c11s" routerLink="/app/profil/cv/modeles">Voir les modèles</a></div>
              <label class="field"><span class="lbl">Modèle</span><span class="sel"><select [ngModel]="t.design.template" (ngModelChange)="t.design.template = $event; touch()">
                @for (m of templates; track m.v) { <option [value]="m.v">{{ m.label }}</option> }</select><svg nrIcon="chevron-down"></svg></span></label>
            </section>
            <section class="card">
              <h2 class="h16">Refaire depuis le profil</h2>
              <p class="p12 c-sec">L’IA réécrit le CV à partir de votre profil. Le CV actuel reste dans l’historique.</p>
              <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="askRemake()"><svg nrIcon="refresh"></svg>Refaire mon CV</button>
            </section>
          </aside>
        </div>
      }
    </main>

    @if (versions(); as list) {
      <nr-modal title="Historique des versions" [width]="720" (closed)="versions.set(null); seen.set(null)">
        <div class="grid2" style="gap: 16px; align-items: start">
          <ul style="list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; max-height: 60vh; overflow-y: auto">
            @for (v of list; track v.id) {
              <li><button class="lrow tight" type="button" style="width: 100%; background: none; border: 1px solid #e2e8e3; border-radius: 10px; padding: 8px 10px; cursor: pointer; text-align: left"
                          [style.border-color]="seen()?.id === v.id ? '#2f7053' : null" (click)="see(v)">
                <span class="badge bd-n">v{{ v.n }}</span><span class="grow"><b class="t13">{{ v.note || 'Modifié à la main' }}</b><br><span class="c11 c-sec">{{ when(v.createdAt) }}</span></span></button></li>
            }
          </ul>
          <div style="display: flex; flex-direction: column; gap: 10px">
            @if (seen(); as s) {
              <nr-cv-preview [tree]="s.tree" [lang]="lang()" />
              <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="restore(s.id)">Reprendre la version {{ s.n }}</button>
            } @else {
              <p class="b13 c-sec">Choisissez une version pour la voir.</p>
            }
          </div>
        </div>
      </nr-modal>
    }
    <nr-confirm [(ask)]="ask" />
  `,
})
export class CvPage extends CvBase {
  protected readonly draft = signal<CvTree | null>(null);
  private readonly rev = signal(0);
  private readonly saved = signal('');
  /** Read at render time, after every listener of the event has run. */
  protected readonly dirty = computed(() => (this.rev(), JSON.stringify(this.draft()) !== this.saved()));
  protected readonly open = signal<string | null>(null);
  protected readonly lang = signal<Lang>('fr');
  protected readonly versions = signal<CvVersion[] | null>(null);
  protected readonly seen = signal<{ id: string; n: number; tree: CvTree } | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly templates = TEMPLATES;
  protected readonly newSections = NEW_SECTIONS;
  protected newSection = NEW_SECTIONS[0];
  protected readonly pick = pick;

  protected readonly preview = computed(() => {
    this.rev();
    return clone(this.draft()!);
  });
  protected readonly missingEn = computed(() => (this.rev(), this.draft() ? missing(this.draft()!, 'en') : 0));
  protected readonly missingFr = computed(() => (this.rev(), this.draft() ? missing(this.draft()!, 'fr') : 0));
  protected readonly warnings = computed(() => {
    this.rev();
    const t = this.draft();
    if (!t) return [];
    const out: string[] = [];
    const empty = t.sections.filter((s) => !t.hidden[s.id] && !s.items.some((i) => !t.hidden[i.id]));
    if (empty.length) out.push(`Sections vides (absentes du PDF) : ${empty.map((s) => pick(s.title, 'fr')).join(', ')}`);
    if (this.missingEn()) out.push(`${this.missingEn()} texte(s) sans version anglaise.`);
    if (this.missingFr()) out.push(`${this.missingFr()} texte(s) sans version française.`);
    if (!pick(t.header.email, 'fr').trim() && !pick(t.header.phone, 'fr').trim()) out.push('Ni e-mail ni téléphone dans l’en-tête.');
    return out;
  });

  protected override loaded(cv: CvView): void {
    this.draft.set(clone(cv.tree));
    this.saved.set(JSON.stringify(cv.tree));
    this.rev.update((n) => n + 1);
    if (cv.aiError) this.toaster.error(cv.aiError);
  }

  protected touch(): void {
    this.rev.update((n) => n + 1);
  }

  protected async save(): Promise<void> {
    const t = this.draft();
    if (t) await this.put(t);
  }

  protected undo(): void {
    const cv = this.cv();
    if (cv) this.loaded({ ...cv, aiError: null });
  }

  protected async create(empty: boolean): Promise<void> {
    this.busy.set(true);
    try {
      const cv = await this.api.post<CvView>('/api/career/cv/create', { empty, email: this.auth.user()?.email ?? '' });
      this.cv.set(cv);
      this.none.set(false);
      this.loaded(cv);
      if (!cv.aiError) this.toaster.ok(empty ? 'CV vide créé' : 'Votre CV est prêt');
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected askRemake(): void {
    this.ask.set({
      title: 'Refaire le CV depuis le profil ?',
      text: 'L’IA réécrit tout le CV à partir de votre profil. Vos modifications à la main seront remplacées ; le CV actuel reste dans l’historique des versions.',
      confirm: 'Refaire mon CV',
      run: async () => {
        const cv = await this.api.post<CvView>('/api/career/cv/create', { email: pick(this.cv()?.tree.header.email, 'fr') });
        this.cv.set(cv);
        this.loaded(cv);
      },
    });
  }

  protected async translate(to: Lang): Promise<void> {
    const cv = this.cv();
    if (!cv) return;
    this.busy.set(true);
    try {
      const done = await this.api.post<CvView>('/api/career/cv/translate', { to, version: cv.version });
      this.cv.set(done);
      this.loaded(done);
      if (!done.aiError) this.toaster.ok('Traduit');
      this.lang.set(to);
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected pdf(l: Lang): void {
    window.open(`/cv/imprimer?langue=${l}`, '_blank', 'noopener');
  }

  protected async openVersions(): Promise<void> {
    try {
      this.versions.set(await this.api.get<CvVersion[]>('/api/career/cv/versions'));
    } catch (e) {
      this.toaster.error(messageOf(e));
    }
  }

  protected async see(v: CvVersion): Promise<void> {
    try {
      const r = await this.api.get<{ tree: CvTree }>(`/api/career/cv/versions/${v.id}`);
      this.seen.set({ id: v.id, n: v.n, tree: r.tree });
    } catch (e) {
      this.toaster.error(messageOf(e));
    }
  }

  protected async restore(id: string): Promise<void> {
    this.busy.set(true);
    try {
      const cv = await this.api.post<CvView>(`/api/career/cv/versions/${id}/restore`);
      this.cv.set(cv);
      this.loaded(cv);
      this.versions.set(null);
      this.seen.set(null);
      this.toaster.ok('Version reprise');
    } catch (e) {
      this.toaster.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected when(at: string): string {
    return fmtDateTime(at);
  }

  protected typeLabel(type: SectionType): string {
    return SECTION_LABELS[type];
  }

  protected summary(s: CvSection, i: CvItem): string {
    const first = pick(i.title, 'fr') || pick(i.name, 'fr') || pick(i.degree, 'fr') || pick(i.label, 'fr') || pick(i.text, 'fr');
    const more = s.type === 'skills' ? this.termsOf(i) : [pick(i.where, 'fr') || pick(i.school, 'fr'), pick(i.date, 'fr')].filter(Boolean).join(' · ');
    return [first, more].filter(Boolean).join(' · ');
  }

  protected termsOf(i: CvItem): string {
    return (i.terms ?? []).map((t) => pick(t, 'fr')).join(', ');
  }

  protected setTerms(i: CvItem, value: string): void {
    i.terms = value.split(',').map((x) => x.trim()).filter(Boolean);
    this.touch();
  }

  protected move<T>(list: T[], i: number, by: number): void {
    const j = i + by;
    if (j < 0 || j >= list.length) return;
    [list[i], list[j]] = [list[j], list[i]];
    this.touch();
  }

  protected toggleHidden(id: string): void {
    const t = this.draft()!;
    if (t.hidden[id]) delete t.hidden[id];
    else t.hidden[id] = true;
    this.touch();
  }

  protected addLink(): void {
    this.draft()!.header.links.push({ id: rid(), label: '', url: '' });
    this.touch();
  }

  protected removeLink(id: string): void {
    const h = this.draft()!.header;
    h.links = h.links.filter((l) => l.id !== id);
    this.touch();
  }

  protected addItem(s: CvSection): void {
    const empty = { fr: '', en: '' };
    const item: CvItem = s.type === 'jobs' ? { id: rid(), title: { ...empty }, where: '', date: '', bullets: [{ id: rid(), text: { ...empty } }], terms: [] }
      : s.type === 'projects' ? { id: rid(), name: { ...empty }, where: '', date: '', text: { ...empty }, bullets: [], terms: [] }
        : s.type === 'education' ? { id: rid(), degree: { ...empty }, school: '', place: '', date: '' }
          : s.type === 'skills' ? { id: rid(), label: { ...empty }, terms: [] }
            : { id: rid(), text: { ...empty } };
    s.items.push(item);
    this.open.set(item.id);
    this.touch();
  }

  protected removeItem(s: CvSection, i: number): void {
    s.items.splice(i, 1);
    this.open.set(null);
    this.touch();
  }

  protected addBullet(i: CvItem): void {
    (i.bullets ??= []).push({ id: rid(), text: { fr: '', en: '' } });
    this.touch();
  }

  protected removeBullet(i: CvItem, b: number): void {
    i.bullets?.splice(b, 1);
    this.touch();
  }

  protected addSection(): void {
    const n = this.newSection;
    this.draft()!.sections.push({ id: rid(), type: n.type, title: { fr: n.fr, en: n.en }, items: [] });
    this.touch();
  }

  protected removeSection(s: CvSection): void {
    this.ask.set({
      title: 'Supprimer la section ?', text: `« ${pick(s.title, 'fr')} » et ses éléments seront retirés du CV (après enregistrement).`,
      confirm: 'Supprimer', danger: true,
      run: async () => {
        const t = this.draft()!;
        t.sections = t.sections.filter((x) => x.id !== s.id);
        this.touch();
      },
    });
  }
}

/** S28: the three templates with the candidate's own CV in each. */
@Component({
  selector: 'nr-cv-templates',
  imports: [RouterLink, Icon, ProfileTabs, CvPreview],
  styleUrl: '../../../design/boards/S28-cv-templates.css',
  template: `
    <main class="main">
      <nr-profile-tabs />
      <div class="ph"><div class="hd"><h1 class="d28">Modèles de CV</h1><p class="b13 c-sec">Le même contenu, trois mises en page. Vous pouvez changer quand vous voulez.</p></div>
        <a class="btn btn-ghost btn-sm" routerLink="/app/profil/cv"><svg nrIcon="arrow-left"></svg>Retour au CV</a></div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (none()) {
        <div class="callout">Pas encore de CV. <a routerLink="/app/profil/cv">Créez-le d’abord</a>.</div>
      } @else if (cv(); as c) {
        <div class="grid3" style="gap: 16px; align-items: start">
          @for (m of templates; track m.v) {
            <div class="tp" [class.is-on]="c.tree.design.template === m.v">
              <nr-cv-preview [tree]="withTemplate(c.tree, m.v)" lang="fr" />
              <div class="row between wrap"><b class="t14">{{ m.label }}</b>
                @if (c.tree.design.template === m.v) { <span class="badge bd-s">Choisi</span> }</div>
              <p class="p12 c-sec">{{ m.text }}</p>
              @if (c.tree.design.template !== m.v) {
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="choose(c.tree, m.v)">Choisir ce modèle</button>
              }
            </div>
          }
        </div>
      } @else {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class CvTemplates extends CvBase {
  protected readonly templates = TEMPLATES;
  private readonly cache = new Map<string, CvTree>();

  protected withTemplate(tree: CvTree, template: Template): CvTree {
    const key = `${this.cv()?.version}:${template}`;
    if (!this.cache.has(key)) this.cache.set(key, { ...tree, design: { ...tree.design, template } });
    return this.cache.get(key)!;
  }

  protected async choose(tree: CvTree, template: Template): Promise<void> {
    await this.put({ ...tree, design: { ...tree.design, template } }, 'Modèle choisi');
  }
}

