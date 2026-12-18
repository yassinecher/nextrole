import { Component, computed, inject, input, model, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDateTime, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { CvChat } from './cv-chat';
import { CvDesignPanel } from './cv-design';
import { CvPreview } from './cv-sheet';
import { designOf } from './cv-templates';
import {
  CvBullet, CvItem, CvSection, CvTree, CvVersion, CvView, Lang, SectionType, Text, clone,
  missing, pick, plain, rid, side, withSide,
} from './model';
import { ProfileTabs } from './profile';
import { Rich } from './rich';

/** One text of the CV, in the language being edited (the host takes no box: its parts sit in the .bi grid). */
@Component({
  selector: 'nr-bi',
  imports: [FormsModule, Rich],
  host: { style: 'display: contents' },
  styles: `
    .k { grid-column: 1 / -1; font: 600 12px/16px var(--font); color: var(--text-primary) }
    .input.miss { border-color: #e3c27a; background: #fffbf2 }
    .input.area { padding-inline-end: 8px }
    .ops { display: flex; gap: 2px; justify-content: flex-end }
  `,
  template: `
    <span class="k">{{ label() }}</span>
    @if (area()) {
      <span class="input area" [class.miss]="miss()">
        <nr-rich [text]="side(text(), lang())" (textChange)="set($event)" [label]="label()" [hint]="hint()" [max]="max()" [lang]="lang()" /></span>
    } @else {
      <span class="input" [class.miss]="miss()">
        <input type="text" [ngModel]="side(text(), lang())" (ngModelChange)="set($event)" [attr.aria-label]="label()"
               [placeholder]="hint()" [maxlength]="max()"></span>
    }
    @if (ops()) { <span class="ops"><ng-content /></span> }
  `,
})
export class BiField {
  readonly label = input.required<string>();
  readonly lang = input.required<Lang>();
  readonly area = input(false);
  readonly max = input(400);
  /** False in the one-column grids (.bi.nb), which have no buttons column. */
  readonly ops = input(true);
  readonly text = model<Text | undefined>();
  protected readonly side = side;
  private readonly other = computed<Lang>(() => (this.lang() === 'fr' ? 'en' : 'fr'));
  protected readonly miss = computed(() => !side(this.text(), this.lang()).trim() && !!side(this.text(), this.other()).trim());
  protected readonly hint = computed(() => (this.miss() ? 'À traduire : ' + side(this.text(), this.other()) : ''));

  protected set(value: string): void {
    this.text.set(withSide(this.text(), this.lang(), value));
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
  /** The CV of /app/cv/:id (« Mes CV »); without an id, the primary CV. */
  protected readonly cvId = inject(ActivatedRoute).snapshot.paramMap.get('id');

  constructor() {
    void this.load();
  }

  /** The API of this CV: /api/career/cvs/{id} once known, else the primary CV. */
  protected url(rest = ''): string {
    const id = this.cv()?.id ?? this.cvId;
    return id ? `/api/career/cvs/${id}${rest}` : `/api/career/cv${rest}`;
  }

  protected async load(): Promise<void> {
    try {
      const cv = await this.api.get<CvView>(this.url());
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
      const saved = await this.api.put<CvView>(this.url(), { tree, version: cv.version });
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
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm, ProfileTabs, BiField, CvPreview, CvChat],
  styleUrl: '../../../design/boards/S05-my-cv.css',
  styles: `
    .keep.on { color: var(--text-brand); background: var(--bg-brand-soft) }
    .edit { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 24px; align-items: start }
    .edl, .edb, .edr { display: flex; flex-direction: column; gap: 14px; min-width: 0 }
    .edr { position: sticky; top: 16px; max-height: calc(100vh - 32px); overflow-y: auto; scrollbar-width: thin; padding: 2px }
    .edit .bi { grid-template-columns: minmax(0, 1fr) auto; gap: 6px 8px }
    .edit .bi.nb { grid-template-columns: minmax(0, 1fr) }
    .card-h h2::first-letter { text-transform: uppercase }
    .seg .small { display: none }
    @media (max-width: 1000px) {
      .edit { grid-template-columns: minmax(0, 1fr) }
      .seg .small { display: inline-flex }
      .edr { position: static; max-height: none; display: none }
      .edit.see .edr { display: flex }
      .edit.see .edb { display: none }
    }
  `,
  template: `
    <main class="main">
      <nr-profile-tabs />
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (none()) {
        <section class="card" style="align-items: flex-start; gap: 14px; max-width: 720px">
          <h1 class="d28">Mon CV</h1>
          <p class="b13 c-sec">Pas encore de CV. Faites-le à partir de votre profil : l’IA l’écrit en français et en anglais avec vos mots, sans rien inventer.</p>
          <div class="row wrap">
            <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="create(false)"><svg nrIcon="sparkle"></svg>Créer depuis mon profil</button>
            <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="create(true)">Partir d’un CV vide</button>
            <a class="btn btn-ghost" routerLink="/app/premiers-pas">Faire l’entretien de départ</a>
          </div>
          @if (busy()) { <p class="b13 c-sec row"><span class="spin"></span>L’IA écrit votre CV. Cela peut prendre une minute.</p> }
        </section>
      } @else if (!draft()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let t = draft()!;
        <div class="ph">
          <div class="hd"><h1 class="d28">{{ cv()!.name || 'Mon CV' }}</h1><p class="b13 c-sec">Vos coordonnées restent ici : elles ne sont jamais envoyées à l’IA.</p></div>
          <span class="row wrap" style="gap: 8px">
            <a class="btn btn-secondary btn-sm" [routerLink]="['/app/cv', cv()!.id, 'revue']"><svg nrIcon="check"></svg>Revue du CV</a>
            <button class="btn btn-ghost btn-sm" type="button" (click)="openVersions()"><svg nrIcon="clock"></svg>Version {{ cv()!.version }}</button></span>
        </div>
        <div class="edit" [class.see]="panel() === 'preview'">
          <div class="edl">
            <div class="row between wrap" style="gap: 8px">
              <div class="seg" role="group" aria-label="Que voulez-vous faire">
                <button type="button" [class.is-active]="panel() === 'content'" [attr.aria-pressed]="panel() === 'content'" (click)="panel.set('content')"><svg nrIcon="edit" class="ic-14"></svg>Modifier</button>
                <button type="button" [class.is-active]="panel() === 'chat'" [attr.aria-pressed]="panel() === 'chat'" (click)="panel.set('chat')"><svg nrIcon="message" class="ic-14"></svg>Chat RH</button>
                <button class="small" type="button" [class.is-active]="panel() === 'preview'" [attr.aria-pressed]="panel() === 'preview'" (click)="panel.set('preview')"><svg nrIcon="eye" class="ic-14"></svg>Aperçu</button>
              </div>
              <div class="seg" role="group" aria-label="Langue du CV">
                <button type="button" [class.is-active]="lang() === 'fr'" [attr.aria-pressed]="lang() === 'fr'" (click)="lang.set('fr')">Français</button>
                <button type="button" [class.is-active]="lang() === 'en'" [attr.aria-pressed]="lang() === 'en'" (click)="lang.set('en')">English</button>
              </div>
            </div>
            @if (toTranslate(); as n) {
              <div class="callout"><span class="grow">{{ plural(n, 'texte', 'textes') }} sans version {{ lang() === 'fr' ? 'française' : 'anglaise' }}.</span>
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="dirty() || busy()" (click)="translate(lang())"><svg nrIcon="sparkle"></svg>Traduire avec l’IA</button></div>
            }
            @if (panel() === 'chat') {
              <nr-cv-chat [cvId]="cv()!.id" [version]="cv()!.version" [lang]="lang()" [blocked]="dirty()" (applied)="cv.set($event); loaded($event)" />
            } @else {
            <div class="edb">
            <section class="card" aria-labelledby="h-head">
              <div class="card-h"><span class="row"><svg nrIcon="user"></svg><h2 class="h16" id="h-head">En-tête et coordonnées</h2></span></div>
              <div class="grid2" style="gap: 10px">
                <label class="field"><span class="lbl">Nom</span><span class="input"><input [ngModel]="pick(t.header.name, 'fr')" (ngModelChange)="t.header.name = $event; touch()" maxlength="80"></span></label>
                <label class="field"><span class="lbl">Ville</span><span class="input"><input [ngModel]="pick(t.header.location, 'fr')" (ngModelChange)="t.header.location = $event; touch()" maxlength="80"></span></label>
                <label class="field"><span class="lbl">E-mail</span><span class="input"><input type="email" [ngModel]="pick(t.header.email, 'fr')" (ngModelChange)="t.header.email = $event; touch()" maxlength="120"></span></label>
                <label class="field"><span class="lbl">Téléphone</span><span class="input"><input type="tel" [ngModel]="pick(t.header.phone, 'fr')" (ngModelChange)="t.header.phone = $event; touch()" maxlength="40"></span></label>
              </div>
              <div class="bi nb">
                <nr-bi [lang]="lang()" [ops]="false" label="Titre" [max]="120" [(text)]="t.header.title" (textChange)="touch()" /></div>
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
              <div class="bi nb">
                <nr-bi [lang]="lang()" [ops]="false" label="Votre métier, vos années d’expérience, vos points forts" [area]="true" [max]="1500" [(text)]="t.summary" (textChange)="touch()" /></div>
            </section>
            @for (s of t.sections; track s.id; let si = $index) {
              <section class="card" [attr.aria-label]="pick(s.title, 'fr')">
                <div class="card-h"><span class="row"><h2 class="h16">{{ pick(s.title, 'fr') || 'Section' }}</h2>
                  @if (t.hidden[s.id]) { <span class="badge bd-n">Masquée</span> }</span>
                  <span class="row" style="gap: 2px">
                    <button class="ib ib-ghost ib-sm" type="button" title="Renommer la section" aria-label="Renommer la section" (click)="open.set(open() === s.id ? null : s.id)"><svg nrIcon="edit"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" title="Monter la section" aria-label="Monter la section" [disabled]="si === 0" (click)="move(t.sections, si, -1)"><svg nrIcon="chevron-up"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" title="Descendre la section" aria-label="Descendre la section" [disabled]="si === t.sections.length - 1" (click)="move(t.sections, si, 1)"><svg nrIcon="chevron-down"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" [title]="t.hidden[s.id] ? 'Montrer la section dans le PDF' : 'Masquer la section du PDF'" [attr.aria-label]="t.hidden[s.id] ? 'Montrer la section dans le PDF' : 'Masquer la section du PDF'" (click)="toggleHidden(s.id)"><svg nrIcon="eye"></svg></button>
                    <button class="ib ib-ghost ib-sm" type="button" title="Supprimer la section" aria-label="Supprimer la section" (click)="removeSection(s)"><svg nrIcon="trash"></svg></button>
                  </span></div>
                @if (open() === s.id) {
                <div class="bi nb">
                  <nr-bi [lang]="lang()" [ops]="false" label="Titre de la section" [max]="60" [(text)]="s.title" (textChange)="touch()" /></div>
                }
                @for (i of s.items; track i.id; let ii = $index) {
                  @if (open() === i.id) {
                    <div class="box">
                      <div class="row between"><b class="t13 grow">{{ nameOf(i) || 'Nouveau' }}</b>
                        <span class="row" style="gap: 2px">
                          <button class="ib ib-ghost ib-sm" type="button" aria-label="Monter" [disabled]="ii === 0" (click)="move(s.items, ii, -1)"><svg nrIcon="chevron-up"></svg></button>
                          <button class="ib ib-ghost ib-sm" type="button" aria-label="Descendre" [disabled]="ii === s.items.length - 1" (click)="move(s.items, ii, 1)"><svg nrIcon="chevron-down"></svg></button>
                          <button class="ib ib-ghost ib-sm" type="button" [title]="t.hidden[i.id] ? 'Montrer dans le PDF' : 'Masquer du PDF'" [attr.aria-label]="t.hidden[i.id] ? 'Montrer dans le PDF' : 'Masquer du PDF'" (click)="toggleHidden(i.id)"><svg nrIcon="eye"></svg></button>
                          <button class="ib ib-ghost ib-sm" type="button" title="Supprimer" aria-label="Supprimer" (click)="removeItem(s, ii)"><svg nrIcon="trash"></svg></button>
                          <button class="btn btn-secondary btn-sm" type="button" (click)="open.set(null)">Fermer</button>
                        </span></div>
                      <div class="bi">
                        @switch (s.type) {
                          @case ('jobs') {
                            <nr-bi [lang]="lang()" label="Poste" [max]="200" [(text)]="i.title" (textChange)="touch()" />
                            <nr-bi [lang]="lang()" label="Dates" [max]="200" [(text)]="i.date" (textChange)="touch()" />
                          }
                          @case ('projects') {
                            <nr-bi [lang]="lang()" label="Projet" [max]="200" [(text)]="i.name" (textChange)="touch()" />
                            <nr-bi [lang]="lang()" label="Dates" [max]="200" [(text)]="i.date" (textChange)="touch()" />
                            <nr-bi [lang]="lang()" label="En une phrase" [max]="800" [(text)]="i.text" (textChange)="touch()" />
                          }
                          @case ('education') {
                            <nr-bi [lang]="lang()" label="Diplôme" [max]="200" [(text)]="i.degree" (textChange)="touch()" />
                            <nr-bi [lang]="lang()" label="Dates" [max]="200" [(text)]="i.date" (textChange)="touch()" />
                            <nr-bi [lang]="lang()" label="Détail" [max]="800" [(text)]="i.text" (textChange)="touch()" />
                          }
                          @case ('skills') {
                            <nr-bi [lang]="lang()" label="Groupe" [max]="200" [(text)]="i.label" (textChange)="touch()" />
                          }
                          @default {
                            <nr-bi [lang]="lang()" label="Texte" [area]="s.type === 'paragraph'" [max]="800" [(text)]="i.text" (textChange)="touch()" />
                          }
                        }
                        @if (s.type === 'jobs' || s.type === 'projects') {
                          @for (b of i.bullets ?? []; track b.id; let bi = $index) {
                            <nr-bi [lang]="lang()" [area]="true" [label]="'Point ' + (bi + 1) + (b.keep ? ' · gardé dans chaque CV' : '')" [(text)]="b.text" (textChange)="touch()">
                              <button class="ib ib-ghost ib-sm keep" type="button" [class.on]="b.keep" [attr.aria-pressed]="!!b.keep"
                                      [attr.aria-label]="b.keep ? 'Ne plus garder ce point dans chaque CV par offre' : 'Garder ce point dans chaque CV par offre'"
                                      [title]="b.keep ? 'Gardé dans chaque CV par offre' : 'Garder dans chaque CV par offre'" (click)="toggleKeep(b)"><svg nrIcon="pin"></svg></button>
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
                    <button class="sec" type="button" style="width: 100%; background: none; border-inline-start: 0; border-inline-end: 0; border-top: 0; cursor: pointer; text-align: start" (click)="open.set(i.id)">
                      <svg nrIcon="chevron-right" class="ic-14"></svg><span class="b13 grow" [class.c-sec]="t.hidden[i.id]">{{ summary(s, i) || 'Vide' }}</span>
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
            <section class="card">
              <h2 class="h16">Refaire depuis le profil</h2>
              <p class="p12 c-sec">L’IA réécrit le CV à partir de votre profil. Le CV actuel reste dans les versions.</p>
              <div class="row"><button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="askRemake()"><svg nrIcon="refresh"></svg>Refaire mon CV</button></div>
            </section>
            </div>
            }
            @if (dirty()) {
              <div class="savebar" role="region" aria-label="Enregistrer" style="position: sticky; bottom: 16px; z-index: 3">
                <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="save()">Enregistrer</button>
                <button class="btn btn-ghost" type="button" (click)="undo()">Annuler</button>
                <span class="c11 c-sec">Modifications non enregistrées</span></div>
            }
          </div>
          <aside class="edr" aria-label="Aperçu du CV">
            <div class="row between wrap" style="gap: 8px">
              <a class="btn btn-secondary btn-sm" [routerLink]="cv()!.primary ? '/app/profil/cv/modeles' : ['/app/cv', cv()!.id, 'modeles']"><svg nrIcon="sliders"></svg>Modèle et couleurs</a>
              <button class="btn btn-primary btn-sm" type="button" [disabled]="dirty()" (click)="pdf(lang())"><svg nrIcon="download"></svg>Télécharger le PDF</button>
            </div>
            <span class="c11 c-sec">{{ dirty() ? 'Enregistrez pour télécharger le PDF.' : plural(pv.pages(), 'page', 'pages') + ' A4. Dans la fenêtre qui s’ouvre, choisissez « Enregistrer au format PDF ».' }}</span>
            @for (w of warnings(); track w) { <div class="callout warn">{{ w }}</div> }
            <nr-cv-preview #pv [tree]="preview()" [lang]="lang()" [photo]="photo()" />
          </aside>
        </div>
      }
    </main>

    @if (versions(); as list) {
      <nr-modal title="Historique des versions" [width]="720" (closed)="versions.set(null); seen.set(null)">
        <div class="grid2" style="gap: 16px; align-items: start">
          <ul style="list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; max-height: 60vh; overflow-y: auto">
            @for (v of list; track v.id) {
              <li><button class="lrow tight" type="button" style="width: 100%; background: none; border: 1px solid #e2e8e3; border-radius: 10px; padding: 8px 10px; cursor: pointer; text-align: start"
                          [style.border-color]="seen()?.id === v.id ? '#2f7053' : null" (click)="see(v)">
                <span class="badge bd-n">v{{ v.n }}</span><span class="grow"><b class="t13">{{ v.note || 'Modifié à la main' }}</b><br><span class="c11 c-sec">{{ when(v.createdAt) }}</span></span></button></li>
            }
          </ul>
          <div style="display: flex; flex-direction: column; gap: 10px">
            @if (seen(); as s) {
              <nr-cv-preview [tree]="s.tree" [lang]="lang()" />
              <span class="row wrap" style="gap: 8px">
                <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="restore(s.id)">Reprendre la version {{ s.n }}</button>
                <a class="btn btn-secondary btn-sm" [routerLink]="['/app/cv', cv()!.id, 'comparer']" [queryParams]="{ de: s.id }">Comparer avec la version actuelle</a>
              </span>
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
  /** Left side: the CV's texts or the HR chat. On a phone the preview takes its place. */
  protected readonly panel = signal<'content' | 'chat' | 'preview'>('content');
  protected readonly photo = signal<string | null>(null);
  protected readonly versions = signal<CvVersion[] | null>(null);
  protected readonly seen = signal<{ id: string; n: number; tree: CvTree } | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly newSections = NEW_SECTIONS;
  protected newSection = NEW_SECTIONS[0];
  protected readonly pick = pick;

  protected readonly preview = computed(() => {
    this.rev();
    return clone(this.draft()!);
  });
  /** Texts still to write in the language shown. */
  protected readonly toTranslate = computed(() => (this.rev(), this.draft() ? missing(this.draft()!, this.lang()) : 0));
  protected readonly plural = plural;
  protected readonly warnings = computed(() => {
    this.rev();
    const t = this.draft();
    if (!t) return [];
    const out: string[] = [];
    const empty = t.sections.filter((s) => !t.hidden[s.id] && !s.items.some((i) => !t.hidden[i.id]));
    if (empty.length) out.push(`Sections vides (absentes du PDF) : ${empty.map((s) => pick(s.title, 'fr')).join(', ')}`);
    if (!pick(t.header.email, 'fr').trim() && !pick(t.header.phone, 'fr').trim()) out.push('Ni e-mail ni téléphone dans l’en-tête.');
    return out;
  });

  protected override loaded(cv: CvView): void {
    this.draft.set(clone(cv.tree));
    this.saved.set(JSON.stringify(cv.tree));
    this.rev.update((n) => n + 1);
    if (cv.aiError) this.toaster.error(cv.aiError);
    if (!this.photo() && designOf(cv.tree.design).photo) {
      void this.api.get<{ photo: string | null }>('/api/career/photo').then((r) => this.photo.set(r.photo), () => undefined);
    }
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
      title: 'Refaire le CV depuis le profil ?',
      text: 'L’IA réécrit tout le CV à partir de votre profil. Vos modifications à la main seront remplacées ; le CV actuel reste dans l’historique des versions.',
      confirm: 'Refaire mon CV',
      run: async () => {
        const cv = await this.api.post<CvView>(this.url('/remake'), { email: pick(this.cv()?.tree.header.email, 'fr') });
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
      const done = await this.api.post<CvView>(this.url('/translate'), { to, version: cv.version });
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
    const id = this.cv()?.id;
    window.open(`/cv/imprimer?langue=${l}${id && !this.cv()?.primary ? `&cv=${id}` : ''}`, '_blank', 'noopener');
  }

  protected async openVersions(): Promise<void> {
    try {
      this.versions.set(await this.api.get<CvVersion[]>(this.url('/versions')));
    } catch (e) {
      this.toaster.error(messageOf(e));
    }
  }

  protected async see(v: CvVersion): Promise<void> {
    try {
      const r = await this.api.get<{ tree: CvTree }>(this.url(`/versions/${v.id}`));
      this.seen.set({ id: v.id, n: v.n, tree: r.tree });
    } catch (e) {
      this.toaster.error(messageOf(e));
    }
  }

  protected async restore(id: string): Promise<void> {
    this.busy.set(true);
    try {
      const cv = await this.api.post<CvView>(this.url(`/versions/${id}/restore`));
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

  protected nameOf(i: CvItem): string {
    const l = this.lang();
    return pick(i.title, l) || pick(i.name, l) || pick(i.degree, l) || pick(i.label, l) || plain(pick(i.text, l));
  }

  protected summary(s: CvSection, i: CvItem): string {
    const l = this.lang();
    const first = this.nameOf(i);
    const more = s.type === 'skills' ? this.termsOf(i) : [pick(i.where, l) || pick(i.school, l), pick(i.date, l)].filter(Boolean).join(' · ');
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

  /** A kept line goes into every CV made for an offer, even when the offer does not ask for it. */
  protected toggleKeep(b: CvBullet): void {
    if (b.keep) {
      delete b.keep;
    } else {
      b.keep = true;
    }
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
      title: 'Supprimer la section ?', text: `« ${pick(s.title, 'fr')} » et ses éléments seront retirés du CV (après enregistrement).`,
      confirm: 'Supprimer', danger: true,
      run: async () => {
        const t = this.draft()!;
        t.sections = t.sections.filter((x) => x.id !== s.id);
        this.touch();
      },
    });
  }
}

/** S28: the design studio (lot CV-2), the candidate's own CV in each look; saved as a new version. */
@Component({
  selector: 'nr-cv-templates',
  imports: [RouterLink, Icon, ProfileTabs, CvDesignPanel],
  styleUrl: '../../../design/boards/S28-cv-templates.css',
  template: `
    <main class="main">
      <nr-profile-tabs />
      <div class="ph"><div class="hd"><h1 class="d28">Modèles de CV</h1><p class="b13 c-sec">Le même contenu, 12 modèles. Changez quand vous voulez : rien n’est perdu.</p></div>
        <div class="row" style="gap: 8px">
          @if (look()) {
            <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="look.set(null)">Annuler</button>
            <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="save()">Enregistrer le design</button>
          }
          <a class="btn btn-ghost btn-sm" [routerLink]="cvId ? ['/app/cv', cvId] : '/app/profil/cv'"><svg nrIcon="arrow-left"></svg>Retour au CV</a></div></div>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (none()) {
        <p class="callout">Pas encore de CV. <a routerLink="/app/profil/cv">Créez-le d’abord</a>.</p>
      } @else if (cv(); as c) {
        <nr-cv-design [tree]="look() ?? c.tree" (treeChange)="look.set($event)" lang="fr" />
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class CvTemplates extends CvBase {
  /** The design being tried, not saved yet. */
  protected readonly look = signal<CvTree | null>(null);

  protected async save(): Promise<void> {
    const t = this.look();
    if (t && (await this.put(t, 'Design enregistré'))) this.look.set(null);
  }
}

