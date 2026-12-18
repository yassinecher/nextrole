import { Component, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink, RouterLinkActive } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { CvImport } from './cv-import';
import { ReviewOffer } from './review-offer';
import { COUNTRY_LABEL } from '../apply/model';
import { ExperienceView } from '../paths/experience';
import { ExperienceTotal, LEVEL, Level as Readiness } from '../paths/model';
import {
  CONTRACTS, Contract, Earlier, Entry, InterviewView, LEVELS, Link, ProfileDoc, ProfileView, Skill, WORK_MODES, WORK_TYPES, WorkMode, WorkType,
  clone, label,
} from './model';

/** What the answers, the CV and the repositories add up to: /api/career/profile/overview. */
interface Overview {
  experience: ExperienceTotal; experienceText: string; sections: Record<string, number>; skills: number; skillsShown: number;
  sources: { cv: number; said: number; github: number; confirmed: number; toConfirm: number };
  repositories: { name: string; owner: string; url: string; technologies: string[]; own: boolean; contributors: number | null; readAt: string }[];
  jobs: { id: string; title: string; score: number | null; readiness: Readiness | null; known: number; asked: number; review: string[] }[];
  questions: number; hasCv: boolean;
}

/** Where an entry comes from, in the person's words. */
const ORIGIN: Record<string, string> = { cv: 'Lu dans votre CV', github: 'Vu dans un dépôt GitHub', interview: 'Dit dans l’entretien de départ' };

/** The tabs of « Profil et CV » (S26, S05, S27, S50). */
@Component({
  selector: 'nr-profile-tabs',
  imports: [RouterLink, RouterLinkActive],
  template: `
    <nav class="tabs" aria-label="Profil et CV">
      <a class="tab" routerLink="/app/profil" routerLinkActive="is-active" [routerLinkActiveOptions]="{ exact: true }" ariaCurrentWhenActive="page">Profil</a>
      <a class="tab" routerLink="/app/mes-cv" [class.is-active]="onCv" [attr.aria-current]="onCv ? 'page' : null">Mes CV</a>
      <a class="tab" routerLink="/app/candidatures" title="Un CV adapté à chaque offre, depuis vos candidatures">CV par offre</a>
      <a class="tab" routerLink="/app/profil/competences" routerLinkActive="is-active" ariaCurrentWhenActive="page">Compétences</a>
      <a class="tab" routerLink="/app/profil/liens" routerLinkActive="is-active" ariaCurrentWhenActive="page">Liens et portfolio</a>
    </nav>
  `,
})
export class ProfileTabs {
  /** The list of CVs and the editor of each one are the same tab. */
  protected readonly onCv = /^\/app\/(mes-cv|cv|profil\/cv)(\/|\?|$)/.test(inject(Router).url);
}

/** Loads and saves the whole profile document; the pages below edit a copy. */
abstract class ProfileBase {
  protected readonly api = inject(Api);
  protected readonly auth = inject(Auth);
  protected readonly toaster = inject(Toaster);
  protected readonly profile = signal<ProfileView | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly name = computed(() => this.auth.user()?.displayName ?? '');

  /** Called after each change that the server kept. */
  protected kept(): void {}

  constructor() {
    void this.api.get<ProfileView>('/api/career/profile')
      .then((p) => {
        this.profile.set(p);
        this.loaded(p);
      })
      .catch((e) => this.error.set(messageOf(e)));
  }

  /** Called once the profile is there. */
  protected loaded(_p: ProfileView): void {}

  protected doc(): ProfileDoc {
    return clone(this.profile()!.doc);
  }

  /** Saves the document; false when the server refused it (the message is shown). */
  protected async save(doc: ProfileDoc, ok = 'Enregistré'): Promise<boolean> {
    this.busy.set(true);
    try {
      this.profile.set(await this.api.put<ProfileView>('/api/career/profile', doc));
      this.kept();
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

interface WantsDraft {
  target: string; alsoOpen: string; city: string; available: string; priorities: string; keywords: string;
  workModes: WorkMode[]; contracts: Contract[]; countries: string[];
}
interface EntryDraft { entry: Entry; bullets: string; tools: string; isNew: boolean }
/** What a project report proved, each line with the sentence of the report: /api/career/profile/entries/{id}/document. */
interface ReportLine { text: string; quote: string }
interface ReportRead { id: string; title: string; bullets: ReportLine[]; features: ReportLine[]; note: string | null }
interface ReportKept { entryId: string; title: string; added: number; inCv: boolean }

/** S26: the profile: what the candidate looks for, the path, their own words, what is left to fill. */
@Component({
  selector: 'nr-profile-page',
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm, ProfileTabs, CvImport, ReviewOffer, ExperienceView],
  styleUrl: '../../../design/boards/S26-profile.css',
  styles: `
    .grp { margin: 6px 0 10px; font: 600 13px/18px var(--font); color: var(--text-secondary); }
    .grp:not(:first-child) { margin-top: 20px; padding-top: 16px; border-top: 1px solid var(--border-default); }
    .sure { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; padding: 8px 10px; border-radius: var(--r-md); background: var(--bg-warning); font: 500 12px/16px var(--font); color: var(--text-warning); }
    .was { margin-top: 2px; }
    /* The lines of an entry are an ordinary list, not steps of the timeline */
    .tln ul li { display: list-item; padding-bottom: 0; }
    .tln ul li:not(:last-child)::after { content: none; }
    .was summary { cursor: pointer; }
    .rep { border: 1px solid var(--border-default); border-radius: var(--r-md); padding: 12px; display: flex; flex-direction: column; gap: 8px; margin-top: 4px; }
    .rep .line { display: flex; align-items: flex-start; gap: 8px; }
    .rep .line input { margin-top: 3px; flex: none; }
    .rep q { font-style: italic; }
    @media (max-width: 600px) {
      .tln > li { grid-template-columns: 12px 1fr; row-gap: 2px; }
      .tln > li > .when { grid-column: 2; text-align: start; }
      .tln > li > .pt { grid-column: 1; grid-row: 1; }
      .tln > li > div { grid-column: 2; }
      .tln > li:not(:last-child)::after { inset-inline-start: 5px; }
    }
    .was > div { margin-top: 6px; padding: 10px 12px; border-radius: var(--r-md); background: var(--bg-subtle); display: flex; flex-direction: column; gap: 6px; align-items: flex-start; }
  `,
  template: `
    <main class="main">
      <nr-profile-tabs />
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!profile()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let pv = profile()!;
        @let d = pv.doc;
        <section class="card" style="flex-direction: row; flex-wrap: wrap; align-items: center; gap: 18px">
          <span class="av av-l">{{ initials(name()) }}</span>
          <div class="grow" style="display: flex; flex-direction: column; gap: 8px; min-width: 240px">
            <h1 class="d28">{{ name() }}</h1>
            <p class="b14 c-sec">{{ headline() || 'Poste visé : à remplir' }}</p>
            <div class="row wrap" style="gap: 6px">
              @if (d.city) { <span class="pill"><svg nrIcon="pin" class="ic-12"></svg>{{ d.city }}</span> }
              @if (d.available) { <span class="pill"><svg nrIcon="calendar" class="ic-12"></svg>{{ d.available }}</span> }
              @if (d.contracts.length) { <span class="pill"><svg nrIcon="briefcase" class="ic-12"></svg>{{ contracts(d) }}</span> }
              @if (d.languages.length) { <span class="pill"><svg nrIcon="globe" class="ic-12"></svg>{{ languages(d) }}</span> }
            </div>
          </div>
          <div class="row" style="gap: 14px">
            <div class="ring" role="img" [attr.aria-label]="'Profil rempli à ' + pv.completion + ' %'" [style.--p]="pv.completion"><b>{{ pv.completion }}&nbsp;%</b></div>
            <div style="display: flex; flex-direction: column; gap: 6px">
              <a class="btn btn-secondary btn-sm" [routerLink]="interviewActive() ? '/app/entretien-de-depart' : '/app/premiers-pas'"><svg nrIcon="message"></svg>{{ interviewActive() ? 'Reprendre l’entretien' : 'Entretien de départ' }}</a>
              <button class="btn btn-secondary btn-sm" type="button" (click)="importing.set(!importing())"><svg nrIcon="upload"></svg>Importer mon CV</button>
              <button class="btn btn-primary btn-sm" type="button" (click)="editWants()"><svg nrIcon="edit"></svg>Modifier</button>
            </div>
          </div>
        </section>
        @if (reviewOffer()) { <nr-review-offer (closed)="reviewOffer.set(false)" /> }
        @if (importing()) {
          <section class="card" aria-labelledby="h-import">
            <div class="card-h"><h2 class="h16" id="h-import">Importer mon CV</h2>
              <button class="btn btn-ghost btn-sm" type="button" (click)="importing.set(false)">Fermer</button></div>
            <nr-cv-import (imported)="imported($event)" (cancelled)="importing.set(false)" />
          </section>
        }
        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-want">
              <div class="card-h"><h2 class="h16" id="h-want">Ce que vous cherchez</h2>
                @if (!wants()) { <button class="btn btn-ghost btn-sm" type="button" (click)="editWants()">Modifier</button> }</div>
              @if (wants(); as w) {
                <div class="grid2" style="gap: 12px">
                  <label class="field"><span class="lbl">Poste visé</span><span class="input"><input [(ngModel)]="w.target" maxlength="120" placeholder="Développeur Java"></span></label>
                  <label class="field"><span class="lbl">Aussi ouvert à</span><span class="input"><input [(ngModel)]="w.alsoOpen" maxlength="160"></span></label>
                  <label class="field"><span class="lbl">Ville</span><span class="input"><input [(ngModel)]="w.city" maxlength="80" placeholder="Tunis"></span></label>
                  <label class="field"><span class="lbl">Disponible</span><span class="input"><input [(ngModel)]="w.available" maxlength="80" placeholder="Dès maintenant"></span></label>
                </div>
                <label class="field"><span class="lbl">Métiers et mots-clés (séparés par des virgules)</span><span class="input"><input [(ngModel)]="w.keywords"></span></label>
                <div class="grid2" style="gap: 12px">
                  <fieldset class="field" style="border: 0; padding: 0; margin: 0"><legend class="lbl">Rythme</legend>
                    <div class="row wrap">@for (m of workModes; track m.v) {
                      <label class="row" style="gap: 6px"><input type="checkbox" [checked]="w.workModes.includes(m.v)" (change)="toggle(w.workModes, m.v)">{{ m.label }}</label> }</div></fieldset>
                  <fieldset class="field" style="border: 0; padding: 0; margin: 0"><legend class="lbl">Contrat</legend>
                    <div class="row wrap">@for (c of contractList; track c.v) {
                      <label class="row" style="gap: 6px"><input type="checkbox" [checked]="w.contracts.includes(c.v)" (change)="toggle(w.contracts, c.v)">{{ c.label }}</label> }</div></fieldset>
                </div>
                <fieldset class="field" style="border: 0; padding: 0; margin: 0"><legend class="lbl">Pays où vous cherchez (5 au plus)</legend>
                  <div class="row wrap" style="gap: 6px">
                    @for (c of w.countries; track c) {
                      <span class="chip static">{{ countryLabel[c] ?? c }}<button type="button" class="ib ib-ghost ib-sm" style="width: 22px; height: 22px"
                        [attr.aria-label]="'Retirer ' + (countryLabel[c] ?? c)" (click)="toggle(w.countries, c)"><svg nrIcon="x" class="ic-12"></svg></button></span>
                    }
                    @if (w.countries.length < 5) {
                      <span class="sel"><select aria-label="Ajouter un pays" (change)="addCountry(w, $any($event.target))">
                        <option value="">Ajouter un pays</option>
                        @for (c of countryList; track c.v) { @if (!w.countries.includes(c.v)) { <option [value]="c.v">{{ c.label }}</option> } }
                      </select><svg nrIcon="chevron-down" class="ic"></svg></span>
                    }
                  </div></fieldset>
                <label class="field"><span class="lbl">Ce qui compte pour vous</span><span class="input area"><textarea rows="2" [(ngModel)]="w.priorities" maxlength="300"></textarea></span></label>
                <div class="row"><button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="saveWants(w)">Enregistrer</button>
                  <button class="btn btn-ghost btn-sm" type="button" (click)="wants.set(null)">Annuler</button></div>
              } @else {
                <div class="grid2">
                  <div class="kv"><span class="k">Métiers et mots-clés</span>
                    <div class="row wrap">@for (k of keywords(d); track k) { <span class="chip static">{{ k }}</span> } @empty { <span class="b13 c-sec">—</span> }</div></div>
                  <div class="kv"><span class="k">Où</span><span class="b13">{{ d.city || '—' }}</span></div>
                  <div class="kv"><span class="k">Pays</span><span class="b13">{{ countries(d) || '—' }}</span></div>
                  <div class="kv"><span class="k">Rythme</span><span class="b13">{{ modes(d) || '—' }}</span></div>
                  <div class="kv"><span class="k">Contrat</span><span class="b13">{{ contracts(d) || '—' }}</span></div>
                  <div class="kv"><span class="k">Aussi ouvert à</span><span class="b13">{{ d.alsoOpen || '—' }}</span></div>
                  <div class="kv"><span class="k">Ce qui compte pour vous</span><span class="b13">{{ d.priorities || '—' }}</span></div>
                </div>
                <p class="c11 c-sec">Ces réglages guideront la recherche et le classement des offres.</p>
              }
            </section>
            @if (overview(); as o) {
              @if (o.experience.development > 0 || o.experience.internshipMonths > 0) {
                <section class="card" aria-labelledby="h-exp">
                  <div><h2 class="h16" id="h-exp">Votre expérience</h2>
                    <p class="b13 c-sec" style="margin: 2px 0 0">Comptée à partir des dates de votre parcours. Le travail en freelance et l’emploi en entreprise restent séparés, dans votre CV comme dans les offres.</p></div>
                  <nr-experience [figures]="o.experience" />
                  @if (o.experience.toConfirm > 0) { <p class="callout warn" style="margin: 0"><svg nrIcon="info"></svg><span>Certaines lignes ne disent pas si vous étiez salarié ou en freelance. Précisez-le dans votre parcours.</span></p> }
                  @if (o.experience.elsewhere > 0) { <p class="c11 c-sec" style="margin: 0">Vos années dans un autre métier ne sont pas comptées ici.</p> }
                </section>
              }
            }
            <section class="card" aria-labelledby="h-path">
              <div class="card-h"><h2 class="h16" id="h-path">Parcours</h2>
                <button class="btn btn-secondary btn-sm" type="button" (click)="newEntry()"><svg nrIcon="plus"></svg>Ajouter</button></div>
              @if (unread(); as n) {
                <p class="callout" style="margin: 0"><svg nrIcon="file-text"></svg><span class="grow">{{ plural(n, 'information lue', 'informations lues') }} dans votre CV, que vous n’avez pas encore confirmée{{ n > 1 ? 's' : '' }}.</span>
                  <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="confirmAll()">Tout est juste</button></p>
              }
              @if (d.entries.length) {
                <div>@for (g of groups(); track g.label) {
                <h3 class="grp">{{ g.label }}</h3>
                <ol class="tln">
                  @for (e of g.entries; track e.id) {
                    <li><span class="when">{{ e.dates || 'Sans date' }}</span><span class="pt" aria-hidden="true"></span>
                      <div style="display: flex; flex-direction: column; gap: 4px; min-width: 0">
                        <div class="row between" style="align-items: flex-start"><b class="t13">{{ e.title }}{{ e.org ? ' · ' + e.org : '' }}{{ e.place ? ', ' + e.place : '' }}</b>
                          <span class="row" style="gap: 2px; flex: none">
                            <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Modifier ' + e.title" (click)="editEntry(e)"><svg nrIcon="edit"></svg></button>
                            <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Supprimer ' + e.title" (click)="removeEntry(e)"><svg nrIcon="trash"></svg></button>
                          </span></div>
                        @if (e.text) { <span class="p12 c-sec">{{ e.text }}</span> }
                        @if (e.bullets.length) { <ul class="p12 c-sec" style="margin: 0; padding-inline-start: 18px">@for (b of e.bullets; track $index) { <li>{{ b }}</li> }</ul> }
                        @if (e.tools.length) { <div class="row wrap">@for (t of e.tools; track t) { <span class="chip static">{{ t }}</span> }</div> }
                        @if (e.kind !== 'education' && !e.typeSure) {
                          <div class="sure" role="group" [attr.aria-label]="'Dans quel cadre : ' + e.title"><span>Dans quel cadre ?</span>
                            @for (t of typesOf(e); track t.v) { <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="setType(e, t.v)">{{ t.label }}</button> }</div>
                        }
                        <span class="c11 c-sec">{{ origin(e) }}@if (e.repo) { · <a [href]="e.repo" target="_blank" rel="noopener noreferrer">dépôt GitHub</a> }</span>
                        @if (e.kind !== 'education') {
                          @if (reports()[e.id]; as r) {
                            <div class="rep" [attr.aria-label]="'Ce que le rapport montre : ' + e.title">
                              <b class="b13">Ce que le rapport montre</b>
                              <span class="c11 c-sec">{{ r.title }}. Chaque ligne vient d’une phrase du rapport. Cochez ce que vous voulez dans votre CV.</span>
                              @if (r.note) { <p class="callout warn" role="status">{{ r.note }}</p> }
                              @for (l of [...r.bullets, ...r.features]; track l.text; let i = $index) {
                                @if (i === r.bullets.length && r.features.length) { <b class="c11">Autres choses que le rapport montre</b> }
                                <label class="line b13"><input type="checkbox" [checked]="reportPicked(e.id, l.text)" (change)="reportFlip(e.id, l.text)" />
                                  <span>{{ l.text }}<br /><span class="c11 c-sec">Dans le rapport : <q>{{ l.quote }}</q></span></span></label>
                              } @empty {
                                <p class="b13 c-sec">Le rapport ne montre pas de ligne sûre pour un CV. Il parle peut-être surtout du travail des autres.</p>
                              }
                              <span class="row" style="gap: 6px">
                                @if (r.bullets.length || r.features.length) {
                                  <button class="btn btn-primary btn-sm" type="button" [disabled]="busy() || !reportCount(e.id)" (click)="keepReport(e)">Ajouter à cette expérience</button>
                                }
                                <button class="btn btn-ghost btn-sm" type="button" (click)="closeReport(e.id)">Fermer</button>
                              </span>
                            </div>
                          } @else {
                            <label class="btn btn-ghost btn-sm" style="align-self: flex-start" [style.opacity]="reading() && reading() !== e.id ? 0.5 : 1" [style.cursor]="reading() ? 'progress' : 'pointer'">
                              <svg nrIcon="file-text"></svg>{{ reading() === e.id ? 'Lecture du rapport…' : 'Ajouter un rapport' }}
                              <input type="file" accept=".pdf,.docx,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document" hidden
                                [disabled]="!!reading()" [attr.aria-label]="'Ajouter le rapport de ' + e.title + ' (PDF ou Word)'" (change)="readReport(e, $event)" />
                            </label>
                          }
                        }
                        @if (e.earlier?.[0]; as w) {
                          <details class="was c11 c-sec"><summary>Voir la version d’avant</summary><div>
                            <b>{{ w.title }}{{ w.org ? ' · ' + w.org : '' }}</b>
                            @if (w.text) { <span>{{ w.text }}</span> }
                            @if (w.bullets.length) { <ul style="margin: 0; padding-inline-start: 18px">@for (b of w.bullets; track $index) { <li>{{ b }}</li> }</ul> }
                            @if (w.tools.length) { <span>{{ w.tools.join(', ') }}</span> }
                            <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="restore(e, w)"><svg nrIcon="undo"></svg>Reprendre cette version</button></div></details>
                        }
                      </div></li>
                  }
                </ol>
                }</div>
              } @else {
                <p class="b13 c-sec">Pas encore d’expérience, de projet ou de formation. L’entretien de départ les remplit avec vous, ou ajoutez-les ici.</p>
              }
            </section>
            @if (d.quotes.length) {
              <section class="card" aria-labelledby="h-words">
                <div class="card-h"><h2 class="h16" id="h-words">Ce que vous dites de vous</h2><span class="c11 c-sec">Repris tels quels, pour vos lettres et vos entretiens</span></div>
                <div class="grid2">
                  @for (q of d.quotes; track $index) {
                    <div class="qt"><p class="p13">« {{ q.text }} »</p>
                      <span class="row between"><span class="c11 c-sec">{{ q.source === 'interview' ? 'Entretien de départ' : q.source }}</span>
                        <button class="ib ib-ghost ib-sm" type="button" aria-label="Retirer cette phrase" (click)="removeQuote($index)"><svg nrIcon="x"></svg></button></span></div>
                  }
                </div>
              </section>
            }
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-todo">
              <div class="card-h"><h2 class="h16" id="h-todo">À compléter</h2><span class="badge" [class.bd-w]="todo().length" [class.bd-s]="!todo().length">{{ todo().length }}</span></div>
              @for (t of todo(); track t.title; let n = $index) {
                <div class="lrow tight"><span class="lg lg-w lg-s">{{ n + 1 }}</span><div class="grow"><b class="t13">{{ t.title }}</b><p class="p12 c-sec">{{ t.text }}</p>
                  @if (t.check) { <button class="c11s" type="button" style="background: none; border: 0; padding: 0; cursor: pointer; color: #2f7053" (click)="removeCheck(t.check)">C’est juste</button> }</div></div>
              } @empty { <p class="b13 c-sec">Rien à compléter. Bravo.</p> }
            </section>
            <section class="card" aria-labelledby="h-sk">
              <div class="card-h"><h2 class="h16" id="h-sk">Compétences</h2><span class="c11m c-sec">{{ d.skills.length }}</span></div>
              <div class="row wrap">@for (s of d.skills; track s.name) { <span class="chip static">{{ s.name }}</span> } @empty { <span class="b13 c-sec">Aucune pour l’instant.</span> }</div>
              <a class="btn btn-secondary btn-sm" routerLink="/app/profil/competences">Voir le détail</a>
            </section>
            @if (overview(); as o) {
              @if (o.jobs.length) {
                <section class="card" aria-labelledby="h-jobs">
                  <div class="card-h"><h2 class="h16" id="h-jobs">Vos métiers visés</h2><span class="c11m c-sec">{{ o.jobs.length }}</span></div>
                  @for (j of o.jobs; track j.id) {
                    <div class="lrow tight"><svg nrIcon="briefcase"></svg><div class="grow"><a [routerLink]="['/app/metiers', j.id]"><b class="t13">{{ j.title }}</b></a>
                      <p class="p12 c-sec" style="margin: 0">{{ j.readiness ? LEVEL[j.readiness].label : 'Pas encore évalué' }}@if (j.asked) { · entretien : {{ j.known }} réponse{{ j.known > 1 ? 's' : '' }} prête{{ j.known > 1 ? 's' : '' }} sur {{ j.asked }} }</p>
                      @if (j.review.length) { <p class="p12 c-sec" style="margin: 0">À revoir : {{ j.review.join(', ') }}</p> }</div></div>
                  }
                </section>
              }
              @if (o.repositories.length) {
                <section class="card" aria-labelledby="h-repo">
                  <div class="card-h"><h2 class="h16" id="h-repo">Dépôts GitHub lus</h2><span class="c11m c-sec">{{ o.repositories.length }}</span></div>
                  @for (r of o.repositories.slice(0, 6); track r.url) {
                    <div class="lrow tight"><svg nrIcon="code"></svg><div class="grow" style="min-width: 0"><a [href]="r.url" target="_blank" rel="noopener noreferrer"><b class="t13" style="overflow-wrap: anywhere">{{ r.name }}</b></a>
                      <p class="p12 c-sec" style="margin: 0">{{ r.technologies.slice(0, 5).join(', ') }}@if ((r.contributors ?? 1) > 1) { · en équipe, {{ r.contributors }} contributeurs }@if (!r.own) { · au nom de {{ r.owner }} }</p></div></div>
                  }
                </section>
              }
              @if (o.sources.cv + o.sources.said + o.sources.github > 0) {
                <section class="card" aria-labelledby="h-src">
                  <h2 class="h16" id="h-src">D’où vient votre profil</h2>
                  @if (o.sources.cv) { <div class="lrow tight"><svg nrIcon="file-text"></svg><span class="b13 grow">Lu dans votre CV</span><b class="b13">{{ o.sources.cv }}</b></div> }
                  @if (o.sources.said) { <div class="lrow tight"><svg nrIcon="message"></svg><span class="b13 grow">Dit par vous</span><b class="b13">{{ o.sources.said }}</b></div> }
                  @if (o.sources.github) { <div class="lrow tight"><svg nrIcon="code"></svg><span class="b13 grow">Vu dans vos dépôts GitHub</span><b class="b13">{{ o.sources.github }}</b></div> }
                  @if (o.sources.toConfirm) { <div class="lrow tight"><svg nrIcon="info"></svg><span class="b13 grow">À confirmer</span><b class="b13">{{ o.sources.toConfirm }}</b></div> }
                  <p class="p12 c-sec" style="margin: 0">Les propositions de l’IA n’entrent ici qu’avec votre accord.</p>
                </section>
              }
            }
            <section class="card" aria-labelledby="h-lnk">
              <div class="card-h"><h2 class="h16" id="h-lnk">Liens et portfolio</h2><span class="c11m c-sec">{{ d.links.length }}</span></div>
              @for (l of d.links; track l.id) {
                <div class="lrow tight"><svg nrIcon="link"></svg><span class="b13 grow" style="overflow-wrap: anywhere">{{ l.label || l.url }}</span>
                  @if (l.onCv) { <span class="badge bd-s">Sur le CV</span> } @else { <span class="c11 c-sec">Pas sur le CV</span> }</div>
              } @empty { <p class="b13 c-sec">GitHub, LinkedIn, un site : ajoutez-les.</p> }
              <a class="btn btn-secondary btn-sm" routerLink="/app/profil/liens">Gérer vos liens</a>
            </section>
            <section class="card" aria-labelledby="h-use">
              <h2 class="h16" id="h-use">Où sert votre profil</h2>
              <div class="lrow tight"><svg nrIcon="file-text"></svg><span class="b13 grow">Écrire votre CV, en français et en anglais</span></div>
              <div class="lrow tight"><svg nrIcon="search"></svg><span class="b13 grow">Classer les offres</span></div>
              <div class="lrow tight"><svg nrIcon="letter"></svg><span class="b13 grow">Écrire vos lettres</span></div>
              <div class="lrow tight"><svg nrIcon="mic"></svg><span class="b13 grow">Préparer vos entraînements</span></div>
            </section>
            <section class="card" aria-labelledby="h-share">
              <h2 class="h16" id="h-share">Qui le voit</h2>
              <p class="p12 c-sec">Personne d’autre que vous. Un coach voit votre CV seulement si vous le partagez avec lui. Vos coordonnées ne sont jamais envoyées à l’IA.</p>
            </section>
          </aside>
        </div>
      }
    </main>

    @if (entryDraft(); as x) {
      <nr-modal [title]="x.isNew ? 'Ajouter au parcours' : 'Modifier'" [width]="620" (closed)="entryDraft.set(null)">
        <div style="display: flex; flex-direction: column; gap: 12px">
          <div class="grid2" style="gap: 10px">
            <label class="field"><span class="lbl">Type</span><span class="sel"><select [ngModel]="x.entry.type ?? ''" (ngModelChange)="pickType(x, $event)">
              @if (!x.entry.type) { <option value="">Choisissez</option> }
              @for (k of types; track k.v) { <option [value]="k.v">{{ k.label }}</option> }</select><svg nrIcon="chevron-down"></svg></span></label>
            <label class="field"><span class="lbl">Dates</span><span class="input"><input [(ngModel)]="x.entry.dates" maxlength="60" placeholder="2024 – 2025"></span></label>
          </div>
          <label class="field"><span class="lbl">{{ x.entry.kind === 'education' ? (x.entry.type === 'certification' ? 'Certification' : 'Diplôme') : x.entry.kind === 'project' ? 'Nom du projet' : 'Poste' }}</span>
            <span class="input"><input [(ngModel)]="x.entry.title" maxlength="160"></span></label>
          <div class="grid2" style="gap: 10px">
            <label class="field"><span class="lbl">{{ x.entry.kind === 'education' ? (x.entry.type === 'certification' ? 'Organisme' : 'École') : x.entry.type === 'client' || x.entry.type === 'freelance' ? 'Client (facultatif)' : x.entry.type === 'academic' ? 'École' : x.entry.kind === 'project' ? 'Cadre (facultatif)' : 'Entreprise' }}</span>
              <span class="input"><input [(ngModel)]="x.entry.org" maxlength="120"></span></label>
            <label class="field"><span class="lbl">Ville</span><span class="input"><input [(ngModel)]="x.entry.place" maxlength="80"></span></label>
          </div>
          <label class="field"><span class="lbl">En une phrase</span><span class="input"><input [(ngModel)]="x.entry.text" maxlength="600"></span></label>
          @if (x.entry.kind !== 'education') {
            <label class="field"><span class="lbl">Ce que vous avez fait (une ligne par point)</span><span class="input area"><textarea rows="4" [(ngModel)]="x.bullets"></textarea></span></label>
            <label class="field"><span class="lbl">Outils (séparés par des virgules)</span><span class="input"><input [(ngModel)]="x.tools"></span></label>
          }
        </div>
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-ghost" type="button" (click)="entryDraft.set(null)">Annuler</button>
          <button class="btn btn-primary" type="button" [disabled]="busy() || !x.entry.title.trim() || !x.entry.type" (click)="saveEntry(x)">Enregistrer</button>
        </div>
      </nr-modal>
    }
    <nr-confirm [(ask)]="ask" />
  `,
})
export class ProfilePage extends ProfileBase {
  protected readonly wants = signal<WantsDraft | null>(null);
  protected readonly entryDraft = signal<EntryDraft | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly interviewActive = signal(false);
  protected readonly importing = signal(false);
  protected readonly reviewOffer = signal(false);
  protected readonly initials = initials;
  protected readonly workModes = WORK_MODES;
  protected readonly contractList = CONTRACTS;
  protected readonly countryLabel = COUNTRY_LABEL;
  protected readonly countryList = Object.entries(COUNTRY_LABEL).map(([v, label]) => ({ v, label }));
  protected readonly types = WORK_TYPES;
  protected readonly plural = plural;
  protected readonly LEVEL = LEVEL;
  protected readonly overview = signal<Overview | null>(null);
  /** The report of a project being read, and what each report showed, by entry. */
  protected readonly reading = signal('');
  protected readonly reports = signal<Record<string, ReportRead>>({});
  private readonly reportPicks = signal<Record<string, string[]>>({});

  /** The entries by what they are; those nobody has placed yet come first, to be answered. */
  protected readonly groups = computed(() => {
    const all = this.profile()?.doc.entries ?? [];
    const of = WORK_TYPES.map((t) => ({ label: t.many, entries: all.filter((e) => e.type === t.v) }));
    return [{ label: 'À préciser', entries: all.filter((e) => !WORK_TYPES.some((t) => t.v === e.type)) }, ...of].filter((g) => g.entries.length);
  });
  /** Read in the imported CV and not confirmed yet. */
  protected readonly unread = computed(() => {
    const d = this.profile()?.doc;
    return d ? [...d.entries, ...d.skills].filter((x) => x.source === 'cv' && !x.confirmed).length : 0;
  });

  protected readonly headline = computed(() => {
    const d = this.profile()?.doc;
    if (!d) return '';
    const school = d.entries.find((e) => e.kind === 'education');
    return [d.target, school ? [school.title, school.dates].filter(Boolean).join(', ') : ''].filter(Boolean).join(' · ');
  });
  protected readonly todo = computed(() => {
    const d = this.profile()?.doc;
    if (!d) return [];
    const out: { title: string; text: string; check?: string }[] = d.checks.map((c) => ({ title: 'À vérifier', text: c.text, check: c.id }));
    if (!d.target) out.push({ title: 'Le poste visé', text: 'Le métier que vous cherchez, avec vos mots.' });
    if (!d.entries.some((e) => e.kind === 'education')) out.push({ title: 'Votre formation', text: 'Le diplôme, l’école, les années.' });
    if (!d.entries.some((e) => e.kind !== 'education')) out.push({ title: 'Une expérience ou un projet', text: 'Un stage, un emploi, un projet de fin d’études.' });
    if (d.skills.length < 3) out.push({ title: 'Vos compétences', text: 'Au moins trois, chacune avec un exemple.' });
    if (!d.languages.length) out.push({ title: 'Vos langues', text: 'Arabe, français, anglais… avec votre niveau.' });
    if (!d.links.length) out.push({ title: 'Un lien', text: 'GitHub, LinkedIn ou un portfolio.' });
    return out;
  });

  constructor() {
    super();
    this.kept();
    void this.api.get<InterviewView>('/api/career/interview').then((i) => this.interviewActive.set(i.status === 'active')).catch(() => undefined);
  }

  /** The summary follows the profile; without it the page still works. */
  protected override kept(): void {
    void this.api.get<Overview>('/api/career/profile/overview').then((o) => this.overview.set(o)).catch(() => undefined);
  }

  protected imported(p: ProfileView): void {
    this.profile.set(p);
    this.kept();
    this.importing.set(false);
    this.reviewOffer.set(true);
  }

  protected editWants(): void {
    const d = this.profile()?.doc;
    if (!d) return;
    this.wants.set({
      target: d.target, alsoOpen: d.alsoOpen, city: d.city, available: d.available, priorities: d.priorities,
      keywords: d.keywords.join(', '), workModes: [...d.workModes], contracts: [...d.contracts],
      countries: [...(d.countries ?? [])],
    });
  }

  protected async saveWants(w: WantsDraft): Promise<void> {
    const doc = this.doc();
    Object.assign(doc, { ...w, keywords: w.keywords.split(',').map((k) => k.trim()).filter(Boolean) });
    if (await this.save(doc)) this.wants.set(null);
  }

  protected addCountry(w: WantsDraft, sel: HTMLSelectElement): void {
    if (sel.value && !w.countries.includes(sel.value) && w.countries.length < 5) w.countries.push(sel.value);
    sel.value = '';
  }

  protected countries(d: ProfileDoc): string {
    return (d.countries ?? []).map((c) => COUNTRY_LABEL[c] ?? c).join(', ');
  }

  protected toggle<T>(list: T[], v: T): void {
    const i = list.indexOf(v);
    if (i >= 0) list.splice(i, 1);
    else list.push(v);
  }

  protected newEntry(): void {
    this.entryDraft.set({
      entry: { id: crypto.randomUUID(), kind: 'job', type: '', title: '', org: '', place: '', dates: '', text: '', bullets: [], tools: [], source: 'profile' },
      bullets: '', tools: '', isNew: true,
    });
  }

  protected editEntry(e: Entry): void {
    this.entryDraft.set({ entry: { ...e }, bullets: e.bullets.join('\n'), tools: e.tools.join(', '), isNew: false });
  }

  protected async saveEntry(x: EntryDraft): Promise<void> {
    const doc = this.doc();
    const entry: Entry = {
      ...x.entry,
      typeSure: true,
      confirmed: true,
      bullets: x.entry.kind === 'education' ? [] : x.bullets.split('\n').map((b) => b.trim()).filter(Boolean),
      tools: x.entry.kind === 'education' ? [] : x.tools.split(',').map((t) => t.trim()).filter(Boolean),
    };
    doc.entries = x.isNew ? [...doc.entries, entry] : doc.entries.map((e) => (e.id === entry.id ? entry : e));
    if (await this.save(doc)) this.entryDraft.set(null);
  }

  protected pickType(x: EntryDraft, v: WorkType | ''): void {
    x.entry.type = v;
    x.entry.kind = WORK_TYPES.find((t) => t.v === v)?.kind ?? x.entry.kind;
  }

  protected typesOf(e: Entry): typeof WORK_TYPES {
    return WORK_TYPES.filter((t) => t.kind === e.kind);
  }

  protected origin(e: Entry): string {
    const from = ORIGIN[e.source] ?? 'Dit par vous';
    return e.source === 'cv' ? `${from}${e.confirmed ? ', confirmé par vous' : ', à confirmer'}` : from;
  }

  /** One click: what the person says of their own work is final. */
  protected setType(e: Entry, type: WorkType): Promise<boolean> {
    const doc = this.doc();
    doc.entries = doc.entries.map((x) => (x.id === e.id ? { ...x, type, typeSure: true, confirmed: true } : x));
    return this.save(doc, 'C’est noté');
  }

  protected confirmAll(): Promise<boolean> {
    const doc = this.doc();
    doc.entries = doc.entries.map((x) => ({ ...x, confirmed: true }));
    doc.skills = doc.skills.map((x) => ({ ...x, confirmed: true }));
    return this.save(doc, 'C’est noté');
  }

  protected restore(e: Entry, was: Earlier): Promise<boolean> {
    const doc = this.doc();
    const { title, org, dates, text, bullets, tools } = was;
    doc.entries = doc.entries.map((x) => (x.id === e.id ? { ...x, title, org, dates, text, bullets: [...bullets], tools: [...tools] } : x));
    return this.save(doc, 'Version d’avant reprise');
  }

  /** A report (PDF or Word) read for one experience: nothing changes before the person ticks lines. */
  protected async readReport(e: Entry, ev: Event): Promise<void> {
    const input = ev.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    if (!file || this.reading()) return;
    this.reading.set(e.id);
    const form = new FormData();
    form.append('file', file);
    try {
      const r = await this.api.post<ReportRead>(`/api/career/profile/entries/${encodeURIComponent(e.id)}/document`, form);
      this.reports.update((m) => ({ ...m, [e.id]: r }));
      this.reportPicks.update((m) => ({ ...m, [e.id]: r.bullets.map((l) => l.text) }));
    } catch (err) {
      this.toaster.error(messageOf(err));
    } finally {
      this.reading.set('');
    }
  }

  protected reportPicked(id: string, text: string): boolean {
    return (this.reportPicks()[id] ?? []).includes(text);
  }

  protected reportCount(id: string): number {
    return (this.reportPicks()[id] ?? []).length;
  }

  protected reportFlip(id: string, text: string): void {
    this.reportPicks.update((m) => {
      const now = m[id] ?? [];
      return { ...m, [id]: now.includes(text) ? now.filter((t) => t !== text) : [...now, text] };
    });
  }

  protected closeReport(id: string): void {
    this.reports.update((m) => {
      const { [id]: _, ...rest } = m;
      return rest;
    });
  }

  protected async keepReport(e: Entry): Promise<void> {
    const r = this.reports()[e.id];
    if (!r) return;
    this.busy.set(true);
    try {
      const k = await this.api.post<ReportKept>(`/api/career/profile/entries/${encodeURIComponent(e.id)}/document/${encodeURIComponent(r.id)}`,
        { lines: this.reportPicks()[e.id] ?? [] });
      this.toaster.ok(k.added ? `${plural(k.added, 'ligne ajoutée', 'lignes ajoutées')}${k.inCv ? ', aussi dans votre CV principal' : ''}` : 'Ces lignes y étaient déjà');
      this.closeReport(e.id);
      this.profile.set(await this.api.get<ProfileView>('/api/career/profile'));
      this.kept();
    } catch (err) {
      this.toaster.error(messageOf(err));
    } finally {
      this.busy.set(false);
    }
  }

  protected removeEntry(e: Entry): void {
    this.ask.set({
      title: 'Supprimer du parcours ?', text: `« ${e.title} » sera retiré de votre profil. Votre CV ne change pas.`, confirm: 'Supprimer', danger: true,
      run: async () => {
        const doc = this.doc();
        doc.entries = doc.entries.filter((x) => x.id !== e.id);
        await this.save(doc, 'Supprimé');
      },
    });
  }

  protected async removeQuote(i: number): Promise<void> {
    const doc = this.doc();
    doc.quotes.splice(i, 1);
    await this.save(doc, '');
  }

  protected async removeCheck(id: string): Promise<void> {
    const doc = this.doc();
    doc.checks = doc.checks.filter((c) => c.id !== id);
    await this.save(doc, '');
  }

  protected contracts(d: ProfileDoc): string {
    return d.contracts.map((c) => label(CONTRACTS, c)).join(' ou ');
  }

  protected modes(d: ProfileDoc): string {
    return d.workModes.map((m) => label(WORK_MODES, m)).join(', ');
  }

  protected languages(d: ProfileDoc): string {
    return d.languages.map((l) => l.name).join(', ');
  }

  protected keywords(d: ProfileDoc): string[] {
    return d.keywords.length ? d.keywords : d.target ? [d.target] : [];
  }
}

/** S27: skills, each with where it was used, and which ones go on the CV; languages. */
@Component({
  selector: 'nr-skills-page',
  imports: [FormsModule, Icon, ProfileTabs],
  styleUrl: '../../../design/boards/S27-skills.css',
  template: `
    <main class="main">
      <nr-profile-tabs />
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!profile()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <div class="ph"><div class="hd"><h1 class="d28">Compétences</h1>
          <p class="b13 c-sec">Chaque compétence avec un exemple : là où vous l’avez utilisée. Les recruteurs croient les exemples, pas les listes.</p></div></div>
        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-skills">
              <div class="card-h"><h2 class="h16" id="h-skills">Vos compétences</h2><span class="c11m c-sec">{{ plural(skills().length, 'compétence', 'compétences') }}</span></div>
              @if (skills().length) {
                <div class="tbl-box"><table class="tbl">
                  <thead><tr><th scope="col">Compétence</th><th scope="col">Groupe</th><th scope="col">Exemple</th><th scope="col">Sur le CV</th><th scope="col" aria-label="Retirer"></th></tr></thead>
                  <tbody>
                    @for (s of skills(); track $index) {
                      <tr>
                        <td><span class="input"><input [(ngModel)]="s.name" maxlength="40" aria-label="Compétence"></span></td>
                        <td><span class="input"><input [(ngModel)]="s.group" maxlength="40" aria-label="Groupe" placeholder="Langages, Outils…"></span></td>
                        <td><span class="input"><input [(ngModel)]="s.evidence" maxlength="160" aria-label="Exemple" placeholder="Stage chez…"></span></td>
                        <td><input class="switch" type="checkbox" [(ngModel)]="s.onCv" [attr.aria-label]="'Mettre ' + s.name + ' sur le CV'"></td>
                        <td><button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Retirer ' + s.name" (click)="removeSkill($index)"><svg nrIcon="trash"></svg></button></td>
                      </tr>
                    }
                  </tbody>
                </table></div>
              } @else {
                <p class="b13 c-sec">Aucune compétence pour l’instant.</p>
              }
              <div class="row wrap"><span class="input" style="flex: 1 1 220px"><input [(ngModel)]="newSkill" maxlength="40" placeholder="Ajouter une compétence" (keydown.enter)="addSkill()"></span>
                <button class="btn btn-secondary btn-sm" type="button" [disabled]="!newSkill.trim()" (click)="addSkill()"><svg nrIcon="plus"></svg>Ajouter</button></div>
            </section>
            <section class="card" aria-labelledby="h-lang">
              <div class="card-h"><h2 class="h16" id="h-lang">Langues</h2></div>
              @for (l of langs(); track $index) {
                <div class="row wrap" style="gap: 10px">
                  <span class="input" style="flex: 1 1 180px"><input [(ngModel)]="l.name" maxlength="40" aria-label="Langue"></span>
                  <span class="sel" style="flex: 1 1 180px"><select [(ngModel)]="l.level" aria-label="Niveau"><option value="">Niveau</option>
                    @for (v of levels; track v.v) { <option [value]="v.v">{{ v.label }}</option> }</select><svg nrIcon="chevron-down"></svg></span>
                  <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Retirer ' + l.name" (click)="removeLang($index)"><svg nrIcon="trash"></svg></button>
                </div>
              }
              <div class="row"><button class="btn btn-secondary btn-sm" type="button" (click)="addLang()"><svg nrIcon="plus"></svg>Ajouter une langue</button></div>
            </section>
            <div class="savebar"><button class="btn btn-primary" type="button" [disabled]="busy()" (click)="saveAll()">Enregistrer</button>
              <button class="btn btn-ghost" type="button" (click)="reset()">Annuler les modifications</button></div>
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-gap">
              <h2 class="h16" id="h-gap">Les écarts avec vos offres</h2>
              <p class="p12 c-sec">Chaque candidature montre les compétences demandées par l’offre que votre CV ne montre pas encore.</p>
              <a class="btn btn-secondary btn-sm" routerLink="/app/candidatures">Voir mes candidatures</a>
            </section>
            <section class="card" aria-labelledby="h-tip">
              <h2 class="h16" id="h-tip">Un bon exemple</h2>
              <div class="stp"><span class="n">1</span><p class="p12">Où : « Stage chez Vermeg, 2025 ».</p></div>
              <div class="stp"><span class="n">2</span><p class="p12">Quoi : « API de paiement en Spring Boot ».</p></div>
              <div class="stp"><span class="n">3</span><p class="p12">Pas d’exemple ? Gardez-la hors du CV : on vous la demandera en entretien.</p></div>
            </section>
          </aside>
        </div>
      }
    </main>
  `,
})
export class SkillsPage extends ProfileBase {
  protected readonly skills = signal<Skill[]>([]);
  protected readonly langs = signal<{ name: string; level: ProfileDoc['languages'][number]['level'] }[]>([]);
  protected readonly levels = LEVELS;
  protected readonly plural = plural;
  protected newSkill = '';

  protected override loaded(p: ProfileView): void {
    this.fill(p);
  }

  private fill(p: ProfileView): void {
    this.skills.set(clone(p.doc.skills));
    this.langs.set(clone(p.doc.languages));
  }

  protected reset(): void {
    const p = this.profile();
    if (p) this.fill(p);
  }

  protected addSkill(): void {
    const name = this.newSkill.trim();
    if (!name) return;
    if (!this.skills().some((s) => s.name.toLowerCase() === name.toLowerCase())) {
      this.skills.update((l) => [...l, { name, group: '', evidence: '', onCv: true, source: 'profile' }]);
    }
    this.newSkill = '';
  }

  protected removeSkill(i: number): void {
    this.skills.update((l) => l.filter((_, n) => n !== i));
  }

  protected addLang(): void {
    this.langs.update((l) => [...l, { name: '', level: '' }]);
  }

  protected removeLang(i: number): void {
    this.langs.update((l) => l.filter((_, n) => n !== i));
  }

  protected async saveAll(): Promise<void> {
    const doc = this.doc();
    doc.skills = this.skills().filter((s) => s.name.trim());
    doc.languages = this.langs().filter((l) => l.name.trim());
    if (await this.save(doc)) this.fill(this.profile()!);
  }
}

/** S50: links (GitHub, LinkedIn, a site), which ones print on the CV, and the projects of the path. */
@Component({
  selector: 'nr-links-page',
  imports: [FormsModule, RouterLink, Icon, ProfileTabs, Confirm],
  styleUrl: '../../../design/boards/S50-portfolio.css',
  template: `
    <main class="main">
      <nr-profile-tabs />
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!profile()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <div class="ph"><div class="hd"><h1 class="d28">Liens et portfolio</h1>
          <p class="b13 c-sec">Les liens qui montrent votre travail. Choisissez ceux qui vont sur le CV.</p></div></div>
        <div class="cols">
          <div class="mc">
            <section class="card" aria-labelledby="h-links">
              <div class="card-h"><h2 class="h16" id="h-links">Vos liens</h2><span class="c11m c-sec">{{ links().length }} sur 10</span></div>
              @for (l of links(); track l.id) {
                <div class="lk">
                  <span class="i" [class.off]="!l.onCv"><svg nrIcon="link"></svg></span>
                  <div style="display: flex; flex-direction: column; gap: 2px; min-width: 0"><b class="t13">{{ l.label || 'Lien' }}</b>
                    <a class="c11" [href]="l.url" target="_blank" rel="noopener noreferrer" style="overflow-wrap: anywhere">{{ l.url }}</a></div>
                  <label class="oncv"><input class="switch" type="checkbox" [checked]="l.onCv" (change)="toggleCv(l)">Sur le CV</label>
                  <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Retirer ' + (l.label || l.url)" (click)="remove(l)"><svg nrIcon="trash"></svg></button>
                </div>
              } @empty {
                <p class="b13 c-sec">Pas encore de lien.</p>
              }
              @if (links().length < 10) {
                <div class="grid2" style="gap: 10px; align-items: end">
                  <label class="field"><span class="lbl">Nom</span><span class="input"><input [(ngModel)]="label" maxlength="40" placeholder="GitHub"></span></label>
                  <label class="field"><span class="lbl">Adresse</span><span class="input"><input [(ngModel)]="url" maxlength="200" placeholder="https://github.com/…" type="url"></span></label>
                </div>
                @if (urlError()) { <p class="callout danger" role="alert">{{ urlError() }}</p> }
                <div class="row"><button class="btn btn-secondary btn-sm" type="button" [disabled]="busy() || !url.trim()" (click)="add()"><svg nrIcon="plus"></svg>Ajouter le lien</button></div>
              }
            </section>
            <section class="card" aria-labelledby="h-proj">
              <div class="card-h"><h2 class="h16" id="h-proj">Vos projets</h2><a class="c11s" routerLink="/app/profil">Modifier dans le parcours</a></div>
              @for (p of projects(); track p.id) {
                <div class="pj"><span class="th"><svg nrIcon="code" class="ic-18"></svg></span>
                  <div style="display: flex; flex-direction: column; gap: 4px; min-width: 0"><b class="t13">{{ p.title }}</b>
                    <span class="c11 c-sec">{{ meta(p) }}</span>
                    @if (p.text) { <p class="p12 c-sec">{{ p.text }}</p> }
                    @if (p.tools.length) { <div class="row wrap">@for (t of p.tools; track t) { <span class="chip static">{{ t }}</span> }</div> }</div></div>
              } @empty {
                <p class="b13 c-sec">Pas encore de projet. Ajoutez-en un dans votre parcours.</p>
              }
            </section>
          </div>
          <aside class="sc">
            <section class="card"><h2 class="h16">Documents</h2>
              <p class="p12 c-sec">Bientôt : déposer un diplôme, une attestation de stage ou un certificat, pour les retrouver au moment de postuler.</p></section>
            <div class="callout brand"><svg nrIcon="lock"></svg><span>Les liens ne sont jamais envoyés à l’IA.</span></div>
          </aside>
        </div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class LinksPage extends ProfileBase {
  protected readonly links = computed(() => this.profile()?.doc.links ?? []);
  protected readonly projects = computed(() => (this.profile()?.doc.entries ?? []).filter((e) => e.kind === 'project'));
  protected readonly urlError = signal('');
  protected label = '';
  protected url = '';

  protected meta(p: Entry): string {
    return [p.org, p.dates].filter(Boolean).join(' · ');
  }

  protected async add(): Promise<void> {
    const url = this.url.trim();
    if (!/^https?:\/\/\S{3,}$/.test(url)) {
      this.urlError.set('L’adresse commence par https:// (par exemple https://github.com/votre-nom).');
      return;
    }
    this.urlError.set('');
    const doc = this.doc();
    const link: Link = { id: crypto.randomUUID(), label: this.label.trim(), url, onCv: true };
    doc.links = [...doc.links, link];
    if (await this.save(doc, 'Lien ajouté')) {
      this.label = '';
      this.url = '';
    }
  }

  protected async toggleCv(l: Link): Promise<void> {
    const doc = this.doc();
    doc.links = doc.links.map((x) => (x.id === l.id ? { ...x, onCv: !x.onCv } : x));
    await this.save(doc, '');
  }

  protected readonly ask = signal<Ask | null>(null);

  protected remove(l: Link): void {
    this.ask.set({
      title: 'Retirer ce lien ?', text: `« ${l.label || l.url} » sera retiré de votre profil et de vos CV.`, confirm: 'Retirer', danger: true,
      run: async () => {
        const doc = this.doc();
        doc.links = doc.links.filter((x) => x.id !== l.id);
        await this.save(doc, 'Lien retiré');
      },
    });
  }
}

