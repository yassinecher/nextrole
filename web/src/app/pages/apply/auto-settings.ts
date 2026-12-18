import { Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Icon } from '../../core/icons';
import { AutoView, CONTRACTS, DAYS, MODES, NO_SETTINGS, Settings, ZONES } from './auto-model';

type Words = 'keywords' | 'cities' | 'excluded';
const MOST: Record<Words, number> = { keywords: 8, cities: 10, excluded: 10 };

/** What to look for, what to leave out, how the CV is made, and when the mails leave. */
@Component({
  selector: 'nr-auto-settings',
  imports: [FormsModule, RouterLink, Icon],
  styles: `
    :host { display: block; min-width: 0; }
    form { display: flex; flex-direction: column; gap: 16px; }
    .chips { display: flex; flex-wrap: wrap; gap: 6px; }
    fieldset.field { gap: 8px; }
    legend.lbl { margin-bottom: 6px; }
    .opt { display: flex; gap: 10px; align-items: flex-start; padding: 12px; border: 1px solid var(--border-default); border-radius: var(--r-md); cursor: pointer; }
    .opt.on { border-color: var(--border-focus); background: var(--bg-brand-soft); }
    .opt input { margin: 2px 0 0; width: 16px; height: 16px; flex: none; accent-color: var(--bg-brand-emphasis); }
    .opt b { display: block; font: 600 13px/18px var(--font); }
    .days { display: flex; flex-wrap: wrap; gap: 6px; }
    .days button { min-width: 48px; height: 36px; padding: 0 8px; border: 1px solid var(--border-strong); border-radius: var(--r-md); background: #fff; color: var(--text-secondary); font: 600 12px/1 var(--font); cursor: pointer; }
    .days button[aria-pressed='true'] { background: var(--bg-brand); border-color: var(--bg-brand); color: #fff; }
    .two { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
    @media (max-width: 640px) { .two { grid-template-columns: 1fr; } }
  `,
  template: `
    @let v = view();
    <form (ngSubmit)="submit()">
      <section class="card" aria-labelledby="a-what" style="gap: 16px">
        <h2 class="h16" id="a-what">{{ setup() ? '3. ' : '' }}Ce que vous cherchez</h2>
        <div class="field"><span class="lbl">Vos métiers visés</span>
          @if (v.jobs.length) {
            <span class="chips">@for (j of v.jobs; track j.id) { <a class="chip static" style="text-decoration: none" [routerLink]="['/app/metiers', j.id]">{{ j.title }}</a> }</span>
            <span class="hint">Ils viennent de <a routerLink="/app/metiers">Mes métiers</a>, avec leurs autres noms.</span>
          } @else {
            <span class="hint">Aucun pour l’instant. <a routerLink="/app/metiers">Mes métiers</a> trouve ceux qui vont avec votre CV, ou écrivez-les ici.</span>
          }</div>
        <label class="field"><span class="lbl">{{ v.jobs.length ? 'Autres mots à chercher' : 'Métiers' }}</span>
          <span class="input"><input type="text" name="kw" [(ngModel)]="typed.keywords" maxlength="60" placeholder="Développeur Java" (keydown.enter)="$event.preventDefault(); add('keywords')" (blur)="add('keywords')" /></span>
          <span class="hint">Entrée après chaque métier. 8 au plus.</span></label>
        @if (form().keywords.length) { <div class="chips">@for (k of form().keywords; track k) { <span class="chip">{{ k }}<button type="button" [attr.aria-label]="'Retirer ' + k" (click)="drop('keywords', k)"><svg nrIcon="x" class="ic-12"></svg></button></span> }</div> }

        <label class="field"><span class="lbl">Villes</span>
          <span class="input"><input type="text" name="city" [(ngModel)]="typed.cities" maxlength="60" placeholder="Tunis" (keydown.enter)="$event.preventDefault(); add('cities')" (blur)="add('cities')" /></span>
          <span class="hint">Vide : toutes les villes.</span></label>
        @if (form().cities.length) { <div class="chips">@for (c of form().cities; track c) { <span class="chip">{{ c }}<button type="button" [attr.aria-label]="'Retirer ' + c" (click)="drop('cities', c)"><svg nrIcon="x" class="ic-12"></svg></button></span> }</div> }

        <fieldset class="field"><legend class="lbl">Contrats</legend>
          <span class="row wrap" style="gap: 8px 16px">@for (c of contracts; track c.v) { <label class="check"><input type="checkbox" [checked]="form().contracts.includes(c.v)" (change)="flip('contracts', c.v)" />{{ c.label }}</label> }</span>
          <span class="hint">Rien de coché : tous les emplois. Les stages et PFE viennent seulement si vous les cochez.</span></fieldset>

        <details [open]="!setup()"><summary class="t13" style="cursor: pointer">Plus de choix</summary>
          <div style="display: flex; flex-direction: column; gap: 16px; padding-top: 14px">
            <label class="field"><span class="lbl">Mots à éviter dans le titre</span>
              <span class="input"><input type="text" name="ex" [(ngModel)]="typed.excluded" maxlength="60" placeholder="Commercial" (keydown.enter)="$event.preventDefault(); add('excluded')" (blur)="add('excluded')" /></span></label>
            @if (form().excluded.length) { <div class="chips">@for (k of form().excluded; track k) { <span class="chip">{{ k }}<button type="button" [attr.aria-label]="'Retirer ' + k" (click)="drop('excluded', k)"><svg nrIcon="x" class="ic-12"></svg></button></span> }</div> }
            <fieldset class="field"><legend class="lbl">Lieu de travail</legend>
              <span class="row wrap" style="gap: 8px 16px">@for (m of modes; track m.v) { <label class="check"><input type="checkbox" [checked]="form().modes.includes(m.v)" (change)="flip('modes', m.v)" />{{ m.label }}</label> }</span>
              <span class="hint">Rien de coché : tous.</span></fieldset>
            <div class="two">
              <label class="field"><span class="lbl">Temps de travail</span><span class="sel"><select name="hours" [ngModel]="form().hours" (ngModelChange)="set({ hours: $event })"><option value="any">Plein ou partiel</option><option value="full">Temps plein</option><option value="part">Temps partiel</option></select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
              <label class="field"><span class="lbl">Pays</span><span class="sel"><select name="zone" [ngModel]="form().zone" (ngModelChange)="set({ zone: $event })"><option value="tunisia">Tunisie</option><option value="all">Tous les pays</option></select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
              <label class="field"><span class="lbl">Postes par entreprise</span><span class="sel"><select name="perCompany" [ngModel]="form().perCompany" (ngModelChange)="set({ perCompany: $event })">@for (n of [1, 2, 3]; track n) { <option [ngValue]="n">{{ n }} au plus</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span>
                <span class="hint">Les plus proches de votre profil, en 90 jours.</span></label>
              <label class="field"><span class="lbl">Langue de la candidature</span><span class="sel"><select name="lang" [ngModel]="form().lang" (ngModelChange)="set({ lang: $event })"><option value="offer">Celle de l’offre</option><option value="fr">Français</option><option value="en">Anglais</option></select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
            </div>
            <label class="check" style="align-items: flex-start"><input type="checkbox" name="without" [ngModel]="form().withoutEmail" (ngModelChange)="set({ withoutEmail: $event })" /><span>Préparer aussi les offres sans adresse e-mail<br><span class="c11 c-sec">Elles ne partent pas en automatique : vous les trouvez dans Offres › Recommandées, avec le CV et la lettre prêts.</span></span></label>
            <label class="check" style="align-items: flex-start"><input type="checkbox" name="spont" [ngModel]="form().spontaneous" (ngModelChange)="set({ spontaneous: $event })" /><span>Proposer aussi des candidatures spontanées<br><span class="c11 c-sec">Quand les offres du jour ne remplissent pas votre nombre par jour : des entreprises dont le travail va avec votre CV, ou qui cherchaient plus d’années que vous n’en avez. Elles attendent toujours votre accord.</span></span></label>
          </div></details>
      </section>

      <section class="card" aria-labelledby="a-when" style="gap: 16px">
        <h2 class="h16" id="a-when">{{ setup() ? '4. ' : '' }}L’envoi</h2>
        <fieldset class="field"><legend class="sr-only">Qui décide de l’envoi</legend>
          <label class="opt" [class.on]="form().mode === 'review'"><input type="radio" name="mode" value="review" [ngModel]="form().mode" (ngModelChange)="set({ mode: $event })" /><span><b>J’approuve chaque candidature</b><span class="c11 c-sec">Rien ne part sans votre accord.</span></span></label>
          <label class="opt" [class.on]="form().mode === 'auto'"><input type="radio" name="mode" value="auto" [ngModel]="form().mode" (ngModelChange)="set({ mode: $event })" /><span><b>Envoi automatique</b><span class="c11 c-sec">Les e-mails partent seuls. En cas de doute, ils vous attendent.</span></span></label>
        </fieldset>
        <div class="two">
          <label class="field"><span class="lbl">Candidatures par jour</span><span class="sel"><select name="perDay" [ngModel]="form().perDay" (ngModelChange)="set({ perDay: $event })">@for (n of perDay; track n) { <option [ngValue]="n">{{ n }}</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
          <label class="field"><span class="lbl">Fuseau horaire</span><span class="sel"><select name="tz" [ngModel]="form().timezone" (ngModelChange)="set({ timezone: $event })">@for (z of zones(); track z.v) { <option [value]="z.v">{{ z.label }}</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
        </div>
        <div class="field"><span class="lbl">Jours d’envoi</span>
          <span class="days" role="group" aria-label="Jours d’envoi">@for (d of days; track d.v) { <button type="button" [attr.aria-pressed]="form().days.includes(d.v)" [attr.aria-label]="d.label" (click)="day(d.v)">{{ d.short }}</button> }</span></div>
        <div class="two">
          <label class="field"><span class="lbl">Entre</span><span class="sel"><select name="from" [ngModel]="form().fromHour" (ngModelChange)="set({ fromHour: $event })">@for (h of from; track h) { <option [ngValue]="h">{{ h }} h</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
          <label class="field"><span class="lbl">et</span><span class="sel"><select name="to" [ngModel]="form().toHour" (ngModelChange)="set({ toHour: $event })">@for (h of to; track h) { <option [ngValue]="h">{{ h }} h</option> }</select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
        </div>
        <span class="hint">Chaque e-mail part à un moment différent, jamais tous ensemble, et aux horaires de l’entreprise quand son site les donne.</span>
        <label class="check"><input type="checkbox" name="report" [ngModel]="form().report" (ngModelChange)="set({ report: $event })" />M’envoyer un rapport par e-mail les jours d’envoi</label>
      </section>

      @if (problem()) { <p class="callout warn" style="margin: 0" role="alert"><svg nrIcon="info"></svg>{{ problem() }}</p> }
      <div class="row wrap" style="gap: 10px">
        <button class="btn btn-primary" type="submit" [disabled]="!!busy() || !!problem()">@if (busy() === 'save') { <span class="spin"></span>Enregistrement… } @else { {{ setup() && canStart() ? 'Enregistrer et commencer' : 'Enregistrer' }} }</button>
        @if (setup() && left()) { <span class="hint">Il reste : {{ left() }}.</span> }
      </div>
    </form>
  `,
})
export class AutoSettings {
  readonly view = input.required<AutoView>();
  /** The first visit: the steps are numbered, and saving starts the daily search when everything is there. */
  readonly setup = input(false);
  readonly busy = input<string | null>(null);
  readonly save = output<Settings>();

  protected readonly contracts = CONTRACTS;
  protected readonly modes = MODES;
  protected readonly days = DAYS;
  protected readonly perDay = Array.from({ length: 10 }, (_, i) => i + 1);
  protected readonly from = Array.from({ length: 12 }, (_, i) => i + 7);
  protected readonly to = Array.from({ length: 13 }, (_, i) => i + 8);
  protected readonly form = signal<Settings>(NO_SETTINGS);
  protected typed: Record<Words, string> = { keywords: '', cities: '', excluded: '' };
  private kept = '';

  protected readonly zones = computed(() => {
    const own = [this.form().timezone, Intl.DateTimeFormat().resolvedOptions().timeZone].filter((z) => z && !ZONES.some((x) => x.v === z));
    return [...ZONES, ...[...new Set(own)].map((v) => ({ v, label: v.split('/').pop()!.replace(/_/g, ' ') }))];
  });
  protected readonly problem = computed(() => {
    const f = this.form();
    if (!f.days.length) return 'Choisissez au moins un jour d’envoi.';
    return f.toHour - f.fromHour < 2 ? 'Laissez au moins deux heures entre le début et la fin des envois.' : '';
  });
  /** Nothing is missing but the words being typed here. */
  protected readonly canStart = computed(() => this.view().missing.every((m) => m === 'keywords') && (this.view().jobs.length > 0 || this.form().keywords.length > 0));
  protected readonly left = computed(() => {
    const names: Record<string, string> = { gmail: 'connecter Gmail', cv: 'créer votre CV', cv_pdf: 'ajouter votre CV en PDF', keywords: 'choisir un métier' };
    return this.view().missing.filter((m) => m !== 'keywords' || !this.form().keywords.length).map((m) => names[m]).join(', ');
  });

  constructor() {
    // The form takes what the server keeps when that changes, never in the middle of the person's choices: the CV and
    // « Arrêter » have their own buttons, so they do not count.
    effect(() => {
      const v = this.view();
      const now = JSON.stringify({ ...v.settings, cvMode: '', enabled: false });
      if (now === this.kept) return;
      this.kept = now;
      const s = v.settings;
      untracked(() => this.form.set({
        ...s,
        keywords: s.keywords.length || v.jobs.length ? [...s.keywords] : [...v.suggested.keywords],
        cities: s.keywords.length || s.cities.length || v.lastRunAt ? [...s.cities] : [...v.suggested.cities],
      }));
    });
  }

  protected set(part: Partial<Settings>): void {
    this.form.update((f) => ({ ...f, ...part }));
  }

  protected add(list: Words): void {
    const words = [...this.form()[list]];
    const have = new Set(words.map((w) => w.toLowerCase()));
    for (const w of this.typed[list].split(',').map((x) => x.trim()).filter((x) => x.length >= 2)) {
      if (!have.has(w.toLowerCase()) && words.length < MOST[list]) {
        words.push(w);
        have.add(w.toLowerCase());
      }
    }
    this.typed[list] = '';
    this.set({ [list]: words });
  }

  protected drop(list: Words, word: string): void {
    this.set({ [list]: this.form()[list].filter((w) => w !== word) });
  }

  protected flip(list: 'contracts' | 'modes', v: string): void {
    const now = this.form()[list];
    this.set({ [list]: now.includes(v) ? now.filter((x) => x !== v) : [...now, v] });
  }

  protected day(d: number): void {
    const now = this.form().days;
    this.set({ days: (now.includes(d) ? now.filter((x) => x !== d) : [...now, d]).sort((a, b) => a - b) });
  }

  protected submit(): void {
    for (const list of ['keywords', 'cities', 'excluded'] as Words[]) if (this.typed[list].trim()) this.add(list);
    // The way the CV is made is chosen in its own card: what the server keeps now goes back with the rest.
    this.save.emit({ ...this.form(), cvMode: this.view().settings.cvMode, enabled: this.setup() ? this.canStart() : this.view().settings.enabled });
  }
}
