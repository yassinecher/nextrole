import { Component, computed, inject, input, model, signal, viewChild } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { CvPreview, sentenceCase } from './cv-sheet';
import {
  CvDesign, FONTS, MARGINS, PALETTE, SIZES, SPACINGS, TEMPLATES, TemplateId, atsNotes, designOf, readable, templateInfo, withTemplate,
} from './cv-templates';
import { CvTree, Lang, pick } from './model';

const MAX_PHOTO = 300 * 1024;

/**
 * « Studio de design » (lot CV-2): the template and its options, the order and display of the
 * sections, the photo, with the CV in the chosen look beside it and, on demand, two templates side by
 * side. Every change gives a new tree at once ({@code [(tree)]}); saving is the editor's job. The
 * photo is saved here, apart from the CV, and is never sent to the AI.
 */
@Component({
  selector: 'nr-cv-design',
  imports: [Icon, CvPreview],
  template: `
    @let d = design();
    <div class="dz">
      <div class="ctl">
        <section aria-labelledby="dz-tpl">
          <h3 id="dz-tpl">Modèle</h3>
          <div class="tpls" role="radiogroup" aria-labelledby="dz-tpl">
            @for (m of templates; track m.v) {
              <button type="button" class="tpl" role="radio" [attr.aria-checked]="d.template === m.v" [class.is-on]="d.template === m.v"
                      [title]="m.text" (click)="chooseTemplate(m.v)">
                <span class="mini" [class]="'mini mini-' + m.v" [style.--c]="m.color" aria-hidden="true"><i></i><i></i><i></i><i></i></span>
                <span class="tn">{{ m.label }}</span>
                @if (m.ats) { <span class="badge bd-s">ATS</span> } @else { <span class="badge bd-n">Peu lisible ATS</span> }
              </button>
            }
          </div>
          <p class="hint">{{ info().text }}</p>
        </section>

        <section aria-labelledby="dz-col">
          <h3 id="dz-col">Couleur</h3>
          <div class="sws" role="radiogroup" aria-labelledby="dz-col">
            @for (c of palette; track c.v) {
              <button type="button" class="sw" role="radio" [attr.aria-checked]="d.color === c.v" [class.is-on]="d.color === c.v"
                      [style.background]="c.v" [attr.aria-label]="c.label" [title]="c.label" (click)="set({ color: c.v })"></button>
            }
            <label class="own" title="Autre couleur">
              <input type="color" [value]="d.color" (input)="customColor($any($event.target).value)" aria-label="Autre couleur" />
              <span class="b12 c-sec">{{ d.color }}</span>
            </label>
          </div>
          @if (darkened()) { <p class="hint">Couleur assombrie pour rester lisible sur fond blanc.</p> }
        </section>

        <section aria-labelledby="dz-txt">
          <h3 id="dz-txt">Texte</h3>
          <label class="field"><span class="lbl">Police</span>
            <span class="sel"><select [value]="d.font" (change)="set({ font: $any($event.target).value })">
              @for (f of fonts; track f.v) { <option [value]="f.v" [selected]="d.font === f.v">{{ f.label }}</option> }
            </select><svg nrIcon="chevron-down" class="ic"></svg></span>
            <span class="hint">Polices déjà présentes sur l’ordinateur : rien à télécharger.</span>
          </label>
          <div class="field"><span class="lbl" id="dz-size">Taille</span>
            <div class="seg" role="radiogroup" aria-labelledby="dz-size">
              @for (o of sizes; track o.v) { <button type="button" role="radio" [attr.aria-checked]="d.size === o.v" [class.is-active]="d.size === o.v" (click)="set({ size: o.v })">{{ o.label }}</button> }
            </div>
          </div>
          <div class="field"><span class="lbl" id="dz-mg">Marges</span>
            <div class="seg" role="radiogroup" aria-labelledby="dz-mg">
              @for (o of margins; track o.v) { <button type="button" role="radio" [attr.aria-checked]="d.margins === o.v" [class.is-active]="d.margins === o.v" (click)="set({ margins: o.v })">{{ o.label }}</button> }
            </div>
          </div>
          <div class="field"><span class="lbl" id="dz-sp">Espacement</span>
            <div class="seg" role="radiogroup" aria-labelledby="dz-sp">
              @for (o of spacings; track o.v) { <button type="button" role="radio" [attr.aria-checked]="d.spacing === o.v" [class.is-active]="d.spacing === o.v" (click)="set({ spacing: o.v })">{{ o.label }}</button> }
            </div>
          </div>
        </section>

        <section aria-labelledby="dz-lay">
          <h3 id="dz-lay">Mise en page</h3>
          <div class="field"><span class="lbl" id="dz-cols">Colonnes</span>
            <div class="seg" role="radiogroup" aria-labelledby="dz-cols">
              <button type="button" role="radio" [attr.aria-checked]="d.columns === 1" [class.is-active]="d.columns === 1" (click)="set({ columns: 1 })">Une</button>
              <button type="button" role="radio" [attr.aria-checked]="d.columns === 2" [class.is-active]="d.columns === 2" [disabled]="plain()" (click)="set({ columns: 2 })">Deux</button>
            </div>
            @if (d.columns === 2) { <span class="hint">Compétences et langues à côté.</span> }
          </div>
          <div class="field"><span class="lbl" id="dz-pages">Pages</span>
            <div class="seg" role="radiogroup" aria-labelledby="dz-pages">
              <button type="button" role="radio" [attr.aria-checked]="d.pages === 1" [class.is-active]="d.pages === 1" (click)="set({ pages: 1 })">1 page</button>
              <button type="button" role="radio" [attr.aria-checked]="d.pages === 2" [class.is-active]="d.pages === 2" (click)="set({ pages: 2 })">2 pages</button>
            </div>
          </div>
          <label class="tg"><input class="switch" type="checkbox" [checked]="d.icons" [disabled]="plain()" (change)="set({ icons: $any($event.target).checked })" /> Icônes</label>
          <label class="tg"><input class="switch" type="checkbox" [checked]="d.photo" [disabled]="plain()" (change)="set({ photo: $any($event.target).checked })" /> Photo</label>
          @if (plain()) { <p class="hint">Le modèle ATS reste sur une colonne, sans icône ni photo.</p> }
          @if (d.photo) {
            <div class="pho">
              @if (photo(); as src) { <img [src]="src" alt="Votre photo" /> } @else { <span class="noph" aria-hidden="true"><svg nrIcon="user"></svg></span> }
              <div class="pa">
                <label class="btn btn-secondary btn-sm"><svg nrIcon="upload"></svg>{{ photo() ? 'Changer' : 'Ajouter une photo' }}
                  <input class="sr-only" type="file" accept="image/jpeg,image/png" [disabled]="photoBusy()" (change)="upload($event)" /></label>
                @if (photo()) { <button class="btn btn-ghost btn-sm" type="button" [disabled]="photoBusy()" (click)="removePhoto()">Retirer</button> }
              </div>
            </div>
            <p class="hint" [class.err]="photoError()">{{ photoError() || 'JPEG ou PNG, 300 Ko au plus. Jamais envoyée à l’IA.' }}</p>
          }
        </section>

        <section aria-labelledby="dz-sec">
          <h3 id="dz-sec">Sections</h3>
          <ul class="secs">
            @for (s of tree().sections; track s.id; let i = $index; let last = $last) {
              <li [class.off]="tree().hidden[s.id]">
                <span class="grow b13">{{ title(s.title) }}</span>
                @if (tree().hidden[s.id]) { <span class="badge bd-n">Masquée</span> }
                <button class="ib ib-ghost ib-sm" type="button" aria-label="Monter la section" [disabled]="i === 0" (click)="move(i, -1)"><svg nrIcon="chevron-up"></svg></button>
                <button class="ib ib-ghost ib-sm" type="button" aria-label="Descendre la section" [disabled]="last" (click)="move(i, 1)"><svg nrIcon="chevron-down"></svg></button>
                <button class="ib ib-ghost ib-sm" type="button" [attr.aria-pressed]="!tree().hidden[s.id]"
                        [attr.aria-label]="tree().hidden[s.id] ? 'Montrer la section' : 'Masquer la section'" (click)="toggle(s.id)"><svg nrIcon="eye"></svg></button>
              </li>
            }
          </ul>
        </section>
      </div>

      <div class="pv">
        <div class="pvh">
          @if (ats().length === 0) {
            <span class="badge bd-s"><svg nrIcon="check"></svg>Lisible par les logiciels de recrutement (ATS)</span>
          } @else {
            <span class="badge bd-w">Moins lisible par les logiciels de recrutement (ATS)</span>
          }
          <label class="cmp"><span class="b12 c-sec">Comparer avec</span>
            <span class="sel"><select [value]="other()" (change)="other.set($any($event.target).value)">
              <option value="" [selected]="!other()">—</option>
              @for (m of templates; track m.v) { @if (m.v !== d.template) { <option [value]="m.v" [selected]="other() === m.v">{{ m.label }}</option> } }
            </select><svg nrIcon="chevron-down" class="ic"></svg></span>
          </label>
        </div>
        @if (ats().length) { <p class="hint">Pourquoi : {{ ats().join(', ') }}.</p> }
        @if (overflow()) {
          <div class="over" role="status">
            <p class="b13"><b>Le CV fait {{ used() }} pages pour {{ d.pages === 1 ? '1 page choisie' : '2 pages choisies' }}.</b>
              Pour gagner de la place : resserrez le texte, masquez une section ci-contre{{ d.pages === 1 ? ', ou passez à 2 pages' : '' }}.</p>
            <div class="row" style="gap: 6px; flex-wrap: wrap">
              @if (d.size !== 's' || d.spacing !== 'tight' || d.margins !== 'narrow') {
                <button class="btn btn-secondary btn-sm" type="button" (click)="set({ size: 's', spacing: 'tight', margins: 'narrow' })">Resserrer</button>
              }
              @if (d.pages === 1) { <button class="btn btn-secondary btn-sm" type="button" (click)="set({ pages: 2 })">Passer à 2 pages</button> }
            </div>
          </div>
        } @else {
          <p class="hint" role="status">Tient sur {{ used() === 1 ? '1 page' : used() + ' pages' }} A4, comme à l’impression.</p>
        }
        @if (other(); as o) {
          <div class="two">
            <figure><figcaption class="b12">Votre choix : {{ info().label }}</figcaption>
              <nr-cv-preview #main [tree]="tree()" [lang]="lang()" [photo]="photo()" /></figure>
            <figure><figcaption class="b12">{{ label(o) }}
              <button class="btn btn-secondary btn-sm" type="button" (click)="chooseTemplate(o); other.set('')">Prendre ce modèle</button></figcaption>
              <nr-cv-preview [tree]="otherTree()!" [lang]="lang()" [photo]="photo()" /></figure>
          </div>
        } @else {
          <nr-cv-preview #main [tree]="tree()" [lang]="lang()" [photo]="photo()" />
        }
      </div>
    </div>
  `,
  styles: `
    :host { display: block; }
    .dz { display: grid; grid-template-columns: minmax(280px, 360px) minmax(0, 1fr); gap: 24px; align-items: start; }
    @media (max-width: 900px) { .dz { grid-template-columns: minmax(0, 1fr); } }
    .ctl { display: flex; flex-direction: column; gap: 22px; }
    .ctl section { display: flex; flex-direction: column; gap: 10px; }
    h3 { margin: 0; font: 600 14px/20px var(--font); color: var(--text-primary); }
    .tpls { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
    .tpl { display: flex; flex-direction: column; align-items: flex-start; gap: 5px; padding: 8px; border: 1px solid var(--border-default);
      border-radius: var(--r-md); background: #fff; cursor: pointer; text-align: start; font: inherit; color: var(--text-primary); }
    .tpl:hover { border-color: var(--border-strong); }
    .tpl.is-on { border-color: var(--border-focus); box-shadow: 0 0 0 2px var(--border-brand); }
    .tpl .tn { font: 600 12px/15px var(--font); }
    .tpl .badge { height: 18px; padding: 0 6px; font-size: 10px; }
    .mini { position: relative; display: block; width: 100%; height: 46px; border-radius: 4px; background: #fff; box-shadow: inset 0 0 0 1px var(--border-default); overflow: hidden; }
    .mini i { position: absolute; inset-inline-start: 10%; height: 4px; border-radius: 2px; background: #c9d1cc; }
    .mini i:nth-child(1) { top: 7px; width: 46%; height: 6px; background: #3a4440; }
    .mini i:nth-child(2) { top: 17px; width: 30%; background: var(--c); }
    .mini i:nth-child(3) { top: 27px; width: 78%; }
    .mini i:nth-child(4) { top: 35px; width: 64%; }
    .mini-executive i:nth-child(1), .mini-academic i:nth-child(1) { inset-inline-start: 27%; }
    .mini-executive i:nth-child(2), .mini-academic i:nth-child(2) { inset-inline-start: 35%; }
    .mini-creative { box-shadow: inset 0 15px 0 var(--c), inset 0 0 0 1px var(--border-default); }
    .mini-creative i:nth-child(1) { background: #fff; top: 5px; }
    .mini-creative i:nth-child(2) { top: 20px; }
    .mini-technical, .mini-hospitality { background: linear-gradient(90deg, color-mix(in srgb, var(--c) 12%, #fff) 30%, #fff 30%); }
    .mini-technical i, .mini-hospitality i { inset-inline-start: 36%; }
    .mini-technical i:nth-child(3), .mini-hospitality i:nth-child(3) { width: 56%; }
    .mini-technical i:nth-child(4), .mini-hospitality i:nth-child(4) { width: 44%; }
    .mini-corporate i:nth-child(2) { inset-inline-start: 0; width: 100%; height: 3px; top: 16px; }
    .mini-european i:nth-child(2) { inset-inline-start: 6%; width: 18%; top: 27px; }
    .mini-european i:nth-child(3), .mini-european i:nth-child(4) { inset-inline-start: 30%; width: 60%; }
    .mini-ats i:nth-child(2) { background: #3a4440; }
    .mini-sales i:nth-child(2) { width: 4px; height: 14px; top: 23px; inset-inline-start: 5%; }
    .mini-international i:nth-child(2) { inset-inline-start: 66%; width: 24%; top: 8px; }
    .mini-hospitality i:nth-child(2) { width: 26%; height: 7px; border-radius: 4px; }
    .sws { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
    .sw { width: 26px; height: 26px; border-radius: 50%; border: 2px solid #fff; box-shadow: 0 0 0 1px var(--border-strong); cursor: pointer; padding: 0; }
    .sw.is-on { box-shadow: 0 0 0 2px var(--text-primary); }
    .own { display: inline-flex; align-items: center; gap: 6px; cursor: pointer; }
    .own input { width: 30px; height: 28px; padding: 0; border: 1px solid var(--border-strong); border-radius: 6px; background: #fff; cursor: pointer; }
    .seg { align-self: flex-start; }
    .seg > :disabled { opacity: .5; cursor: not-allowed; }
    .tg { display: flex; align-items: center; gap: 10px; font: 500 13px/18px var(--font); color: var(--text-primary); }
    .pho { display: flex; align-items: center; gap: 12px; }
    .pho img, .noph { width: 56px; height: 56px; border-radius: 50%; object-fit: cover; flex: none; }
    .noph { display: grid; place-items: center; background: var(--bg-muted); color: var(--text-secondary); }
    .pa { display: flex; flex-wrap: wrap; gap: 6px; }
    .pa label { cursor: pointer; }
    .secs { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 4px; }
    .secs li { display: flex; align-items: center; gap: 4px; padding: 4px 4px 4px 10px; border: 1px solid var(--border-default); border-radius: var(--r-md); }
    .secs li.off .b13 { color: var(--text-secondary); }
    .grow { flex: 1; min-width: 0; }
    .pv { display: flex; flex-direction: column; gap: 8px; min-width: 0; position: sticky; top: 16px; }
    .pvh { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; }
    .pvh .badge svg { width: 12px; height: 12px; }
    .cmp { display: inline-flex; align-items: center; gap: 8px; }
    .cmp .sel select { height: 32px; }
    .hint.warn { color: var(--text-warning); }
    .over { display: flex; flex-direction: column; gap: 8px; padding: 10px 12px; border-radius: var(--r-md); background: var(--bg-warning); color: var(--text-primary); }
    .hint.err { color: var(--text-danger); }
    .two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
    figure { margin: 0; display: flex; flex-direction: column; gap: 6px; min-width: 0; }
    figcaption { display: flex; align-items: center; justify-content: space-between; gap: 8px; min-height: 32px; font-weight: 600; color: var(--text-primary); }
  `,
})
export class CvDesignPanel {
  /** The CV being edited: the panel gives a new tree on every change (design, order and display of the sections). */
  readonly tree = model.required<CvTree>();
  /** The language of the preview. */
  readonly lang = input<Lang>('fr');

  private readonly api = inject(Api);

  protected readonly templates = TEMPLATES;
  protected readonly palette = PALETTE;
  protected readonly fonts = FONTS;
  protected readonly sizes = SIZES;
  protected readonly margins = MARGINS;
  protected readonly spacings = SPACINGS;

  protected readonly design = computed(() => designOf(this.tree().design));
  protected readonly info = computed(() => templateInfo(this.design().template));
  protected readonly plain = computed(() => this.design().template === 'ats');
  protected readonly ats = computed(() => atsNotes(this.design()));

  /** The template shown beside the chosen one, '' for none. */
  protected readonly other = signal<TemplateId | ''>('');
  protected readonly otherTree = computed(() => {
    const o = this.other();
    return o ? { ...this.tree(), design: withTemplate(this.design(), o) } : null;
  });

  private readonly main = viewChild<CvPreview>('main');
  protected readonly used = computed(() => this.main()?.pages() ?? 1);
  protected readonly overflow = computed(() => this.used() > this.design().pages);

  /** The last colour picked by hand, to say when it had to be darkened. */
  private readonly asked = signal('');
  protected readonly darkened = computed(() => !!this.asked() && this.asked() !== this.design().color);

  protected readonly photo = signal<string | null>(null);
  protected readonly photoBusy = signal(false);
  protected readonly photoError = signal('');

  constructor() {
    void this.api.get<{ photo: string | null }>('/api/career/photo').then((r) => this.photo.set(r.photo), () => undefined);
  }

  protected label(v: TemplateId): string {
    return templateInfo(v).label;
  }

  protected title(t: CvTree['sections'][number]['title']): string {
    return sentenceCase(pick(t, this.lang()).trim()) || 'Section sans titre';
  }

  protected set(patch: Partial<CvDesign>): void {
    if (!('color' in patch)) this.asked.set('');
    this.tree.update((t) => ({ ...t, design: designOf({ ...this.design(), ...patch }) }));
  }

  protected customColor(value: string): void {
    this.set({ color: value });
    this.asked.set(value.toLowerCase());
    if (readable(value.toLowerCase()) === value.toLowerCase()) this.asked.set('');
  }

  protected chooseTemplate(v: TemplateId): void {
    this.asked.set('');
    this.tree.update((t) => ({ ...t, design: withTemplate(this.design(), v) }));
  }

  protected move(i: number, by: number): void {
    this.tree.update((t) => {
      const sections = [...t.sections];
      const j = i + by;
      if (j < 0 || j >= sections.length) return t;
      [sections[i], sections[j]] = [sections[j], sections[i]];
      return { ...t, sections };
    });
  }

  protected toggle(id: string): void {
    this.tree.update((t) => {
      const hidden = { ...t.hidden };
      if (hidden[id]) delete hidden[id];
      else hidden[id] = true;
      return { ...t, hidden };
    });
  }

  protected async upload(event: Event): Promise<void> {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file) return;
    this.photoError.set('');
    if (file.type !== 'image/jpeg' && file.type !== 'image/png') {
      this.photoError.set('La photo doit être une image JPEG ou PNG.');
      return;
    }
    if (file.size > MAX_PHOTO) {
      this.photoError.set('La photo dépasse 300 Ko : réduisez-la puis réessayez.');
      return;
    }
    const form = new FormData();
    form.append('file', file);
    this.photoBusy.set(true);
    try {
      this.photo.set((await this.api.post<{ photo: string }>('/api/career/photo', form)).photo);
    } catch (e) {
      this.photoError.set(messageOf(e));
    } finally {
      this.photoBusy.set(false);
    }
  }

  protected async removePhoto(): Promise<void> {
    this.photoBusy.set(true);
    this.photoError.set('');
    try {
      await this.api.delete('/api/career/photo');
      this.photo.set(null);
    } catch (e) {
      this.photoError.set(messageOf(e));
    } finally {
      this.photoBusy.set(false);
    }
  }
}
