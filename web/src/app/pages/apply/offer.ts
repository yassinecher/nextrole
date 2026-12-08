import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { fmtDateTime, fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Lang } from '../career/model';
import { ApplicationBase } from './base';
import { Detail, fromLocal, localInput, NEXT_KINDS, NextKind, STAGES, Stage, scored } from './model';

/** S06: one offer, its tracking, its text, its CV of one page and its letter. Nothing is sent from here. */
@Component({
  selector: 'nr-offer',
  imports: [FormsModule, RouterLink, Icon, Confirm],
  styleUrl: '../../../design/boards/S06-offer.css',
  template: `
    <main class="main">
      @if (missing()) {
        <div class="card"><h1 class="h22">Candidature introuvable</h1><p class="b13 c-sec">Elle a peut-être été supprimée.</p>
          <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="arrow-left"></svg>Mes candidatures</a></div>
      } @else if (app(); as a) {
        <div class="crumb"><a routerLink="/app/candidatures"><svg nrIcon="arrow-left" class="ic-12"></svg> Mes candidatures</a></div>
        <div class="ph">
          <div class="hd">
            <h1 class="d28">{{ a.title }}</h1>
            <p class="b13 c-sec">{{ where(a.company, a.city) }}@if (a.foundOn) { · trouvée sur {{ a.foundOn }} }</p>
          </div>
          <div class="row wrap" style="gap: 8px">
            @if (a.url) { <a class="btn btn-secondary" [href]="a.url" target="_blank" rel="noopener noreferrer"><svg nrIcon="external"></svg>Voir l’annonce</a> }
            <a class="btn btn-secondary" [routerLink]="['/app/candidatures', a.id, 'relance']"><svg nrIcon="mail"></svg>Relancer</a>
            <a class="btn btn-primary" [routerLink]="['/app/candidatures', a.id, 'preparer']"><svg nrIcon="message"></svg>Préparer l’entretien</a>
          </div>
        </div>
        @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }

        <div class="cols" style="align-items: flex-start">
          <div class="mc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
            <section class="card" aria-labelledby="h-cv">
              <div class="row between wrap"><h2 class="h16" id="h-cv">CV pour cette offre</h2>
                @if (a.cv) { <span class="badge" [class.bd-s]="!a.cvStale" [class.bd-w]="a.cvStale">{{ a.cvStale ? 'À refaire' : 'Prêt' }}</span> }</div>
              <p class="b13 c-sec">Un CV d’une page tiré de votre CV : il choisit, ordonne et met en avant ce qui compte pour cette offre, sans rien inventer.</p>
              @if (a.cvStale) {
                <p class="callout warn" role="note"><svg nrIcon="info"></svg>Votre CV ou le texte de l’offre a changé depuis : refaites ce CV pour qu’il en tienne compte.</p>
              }
              @if (a.cvPlan; as p) {
                @if (missingSkills(a).length) {
                  <p class="b13"><b>L’offre le demande, votre CV ne le montre pas :</b> {{ missingSkills(a).join(', ') }}.</p>
                  <p class="c11 c-sec">N’ajoutez une compétence que si vous l’avez vraiment : dans Mon CV, puis refaites ce CV. Sinon, préparez-vous à en parler en entretien.</p>
                }
                <p class="c11 c-sec">Fait le {{ fmtDateTime(a.cvMadeAt) }}{{ p.by === 'rules' ? ', avec des règles simples' : '' }}, depuis la version {{ a.cvFromVersion }} de votre CV.</p>
              }
              <div class="row wrap" style="gap: 8px; align-items: flex-end">
                <label class="field" style="min-width: 180px"><span class="lbl">Langue du CV</span>
                  <span class="sel"><select [(ngModel)]="cvLang" name="cvLang">
                    <option value="offer">Celle de l’offre</option><option value="fr">Français</option><option value="en">English</option>
                  </select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
                <button class="btn" [class.btn-primary]="!a.cv || a.cvStale" [class.btn-secondary]="a.cv && !a.cvStale" type="button"
                        [disabled]="!!busy() || a.cvVersion === null" (click)="makeCv()">
                  @if (busy() === 'cv') { <span class="spin"></span>Préparation… } @else { <svg nrIcon="sparkle"></svg>{{ a.cv ? 'Refaire le CV' : 'Faire le CV' }} }</button>
                @if (a.cv) {
                  <a class="btn btn-secondary" [routerLink]="['/app/candidatures', a.id, 'cv']"><svg nrIcon="eye"></svg>Voir les changements</a>
                  <a class="btn btn-ghost" [routerLink]="'/cv/imprimer'" [queryParams]="{ candidature: a.id }" target="_blank" rel="noopener"><svg nrIcon="download"></svg>Ouvrir le PDF</a>
                }
              </div>
              @if (a.cvVersion === null) {
                <p class="callout warn" role="note">Créez d’abord votre CV dans <a routerLink="/app/profil/cv">Profil et CV</a> : le CV d’une offre et la lettre en sont tirés.</p>
              }
            </section>

            <section class="card" aria-labelledby="h-letter">
              <div class="row between wrap"><h2 class="h16" id="h-letter">Lettre de motivation</h2>
                @if (a.letter) { <span class="badge" [class.bd-s]="a.letterEdited" [class.bd-n]="!a.letterEdited">{{ a.letterEdited ? 'Relue par vous' : 'À relire' }}</span> }</div>
              <p class="b13 c-sec">Une lettre courte (150 à 200 mots) écrite à partir de votre CV et de l’offre. Relisez-la, modifiez-la : c’est vous qui l’envoyez.</p>
              @if (a.letter !== null) {
                @if (a.letterProblems.length) {
                  <p class="callout warn" role="note"><svg nrIcon="info"></svg>
                    <span>Absent de votre CV : <b>{{ a.letterProblems.join(', ') }}</b>. Vérifiez ces passages avant d’envoyer.</span></p>
                }
                <label class="field"><span class="sr-only">Texte de la lettre</span>
                  <span class="input area"><textarea rows="14" name="letter" [(ngModel)]="letter" maxlength="6000"></textarea></span></label>
                <div class="row wrap" style="gap: 8px">
                  <button class="btn btn-primary" type="button" [disabled]="!!busy() || letter === a.letter" (click)="saveLetter()">Enregistrer mes changements</button>
                  <button class="btn btn-secondary" type="button" (click)="copy(letter)"><svg nrIcon="copy"></svg>Copier</button>
                  <button class="btn btn-ghost" type="button" [disabled]="!!busy()" (click)="rewrite()">
                    @if (busy() === 'letter') { <span class="spin"></span>Écriture… } @else { <svg nrIcon="refresh"></svg>Réécrire avec l’IA }</button>
                </div>
              } @else {
                <button class="btn btn-primary" type="button" style="align-self: flex-start" [disabled]="!!busy() || a.cvVersion === null" (click)="makeLetter()">
                  @if (busy() === 'letter') { <span class="spin"></span>Écriture… } @else { <svg nrIcon="sparkle"></svg>Écrire la lettre }</button>
              }
              <p class="c11 c-sec">La plateforme n’envoie rien : collez la lettre dans votre e-mail ou dans le formulaire du recruteur.</p>
            </section>

            <section class="card" aria-labelledby="h-text">
              <div class="row between wrap"><h2 class="h16" id="h-text">Texte de l’offre</h2>
                @if (!editing()) { <button class="btn btn-ghost btn-sm" type="button" (click)="editing.set(true)"><svg nrIcon="edit"></svg>Modifier</button> }</div>
              @if (editing()) {
                <div class="grid3" style="gap: 12px">
                  <label class="field"><span class="lbl">Poste</span><span class="input"><input [(ngModel)]="facts.title" name="title" maxlength="200" required></span></label>
                  <label class="field"><span class="lbl">Entreprise</span><span class="input"><input [(ngModel)]="facts.company" name="company" maxlength="160"></span></label>
                  <label class="field"><span class="lbl">Ville</span><span class="input"><input [(ngModel)]="facts.city" name="city" maxlength="120"></span></label>
                </div>
                <label class="field"><span class="lbl">Lien de l’annonce</span><span class="input"><input type="url" [(ngModel)]="facts.url" name="url" maxlength="600"></span></label>
                <label class="field"><span class="lbl">Texte</span><span class="input area"><textarea rows="12" [(ngModel)]="facts.text" name="text" maxlength="20000"></textarea></span></label>
                <div class="row" style="gap: 8px; justify-content: flex-end">
                  <button class="btn btn-ghost" type="button" (click)="cancelEdit()">Annuler</button>
                  <button class="btn btn-primary" type="button" [disabled]="!!busy() || !facts.title.trim()" (click)="saveFacts()">Enregistrer</button>
                </div>
              } @else {
                @if (a.skills.length) {
                  <div class="row wrap" style="gap: 6px">
                    @for (s of a.skills; track s) { <span class="chip static" [class.c-sec]="a.match.missing.includes(s)">{{ s }}</span> }
                  </div>
                }
                <div class="otext b13" style="white-space: pre-line; max-height: 420px; overflow: auto">{{ a.text }}</div>
              }
            </section>
          </div>

          <aside class="sc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
            <section class="card" aria-labelledby="h-track">
              <h2 class="h16" id="h-track">Où en est la candidature</h2>
              <label class="field"><span class="lbl">Étape</span>
                <span class="sel"><select [(ngModel)]="track.stage" name="stage">
                  @for (s of stages; track s.v) { <option [value]="s.v">{{ s.label }}</option> }
                </select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
              <label class="field"><span class="lbl">Envoyée le</span><span class="input"><input type="date" [(ngModel)]="track.sentAt" name="sentAt"></span></label>
              <label class="field"><span class="lbl">Prochaine étape</span>
                <span class="sel"><select [(ngModel)]="track.nextKind" name="nextKind">
                  <option value="">Aucune</option>
                  @for (k of kinds; track k.v) { <option [value]="k.v">{{ k.label }}</option> }
                </select><svg nrIcon="chevron-down" class="ic"></svg></span></label>
              @if (track.nextKind) {
                <label class="field"><span class="lbl">Date de cette étape</span><span class="input"><input type="datetime-local" [(ngModel)]="track.nextAt" name="nextAt"></span></label>
              }
              <label class="field"><span class="lbl">Notes</span><span class="input area"><textarea class="short" rows="3" [(ngModel)]="track.notes" name="notes" maxlength="4000"
                placeholder="Le nom du recruteur, ce qui a été dit au téléphone…"></textarea></span></label>
              <button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="saveTrack()">Enregistrer</button>
            </section>

            <section class="card" aria-labelledby="h-match">
              <h2 class="h16" id="h-match">Ce que l’offre demande</h2>
              @if (scored(a.match)) {
                <p class="b13"><b class="d28" style="font-size: 28px">{{ a.match.score }}&nbsp;%</b>&ngsp;<span class="c-sec">de correspondance avec votre CV</span></p>
              } @else if (!a.match.matched.length && !a.match.missing.length) {
                <p class="b13 c-sec">L’offre ne cite aucune compétence précise.</p>
              }
              @if (a.match.matched.length) { <p class="c11"><b>Dans votre CV :</b> {{ a.match.matched.join(', ') }}</p> }
              @if (a.match.missing.length) { <p class="c11"><b>Absent :</b> {{ a.match.missing.join(', ') }}</p> }
            </section>

            <section class="card" aria-labelledby="h-prep">
              <h2 class="h16" id="h-prep">Préparer l’entretien</h2>
              <p class="b13 c-sec">Les exigences de l’offre, vos exemples et les questions probables.</p>
              <a class="btn btn-secondary" [routerLink]="['/app/candidatures', a.id, 'preparer']">{{ a.prep ? 'Revoir la préparation' : 'Commencer' }}<svg nrIcon="arrow-right"></svg></a>
            </section>

            <section class="card" aria-labelledby="h-hist">
              <h2 class="h16" id="h-hist">Historique</h2>
              @for (e of a.events.slice().reverse(); track e.id) {
                <div class="b13"><b>{{ e.text }}</b><br><span class="c11 c-sec">{{ fmtDateTime(e.at) }}</span></div>
              }
            </section>

            <button class="btn btn-ghost" type="button" style="color: var(--text-danger, #b42318); align-self: flex-start" (click)="askDelete()">
              <svg nrIcon="trash"></svg>Supprimer cette offre</button>
          </aside>
        </div>
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class Offer extends ApplicationBase {
  protected readonly scored = scored;
  private readonly router = inject(Router);
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly fmtDay = fmtDay;
  protected readonly stages = STAGES;
  protected readonly kinds = NEXT_KINDS;
  protected readonly editing = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected cvLang: 'offer' | Lang = 'offer';
  protected letter = '';
  protected facts = { title: '', company: '', city: '', url: '', text: '' };
  protected track = { stage: 'to_send' as Stage, sentAt: '', nextKind: '' as NextKind | '', nextAt: '', notes: '' };

  protected override loaded(a: Detail): void {
    this.letter = a.letter ?? '';
    this.facts = { title: a.title, company: a.company, city: a.city, url: a.url ?? '', text: a.text };
    this.track = { stage: a.stage, sentAt: a.sentAt ?? '', nextKind: a.nextKind ?? '', nextAt: localInput(a.nextAt, true), notes: a.notes };
    if (a.cvLang && this.cvLang === 'offer' && a.cvLang !== a.language) this.cvLang = a.cvLang;
  }

  protected missingSkills(a: Detail): string[] {
    return a.cvPlan ? a.cvPlan.skills.filter((s) => !s.ok).map((s) => s.name) : [];
  }

  protected makeCv(): void {
    void this.run('cv', () => this.api.post<Detail>(this.url('/cv'), { lang: this.cvLang }), 'CV prêt pour cette offre');
  }

  protected makeLetter(): void {
    void this.run('letter', () => this.api.post<Detail>(this.url('/letter'), {}), 'Lettre écrite : relisez-la');
  }

  protected rewrite(): void {
    const a = this.app();
    if (a && this.letter !== a.letter && !confirm('Vos changements non enregistrés seront remplacés. Continuer ?')) return;
    this.makeLetter();
  }

  protected saveLetter(): void {
    void this.run('save', () => this.api.put<Detail>(this.url('/letter'), { text: this.letter }), 'Lettre enregistrée');
  }

  protected async copy(text: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(text);
      this.toast.ok('Copié');
    } catch {
      this.toast.error('La copie a échoué : sélectionnez le texte à la main.');
    }
  }

  protected cancelEdit(): void {
    const a = this.app();
    if (a) this.loaded(a);
    this.editing.set(false);
  }

  protected async saveFacts(): Promise<void> {
    const ok = await this.run('facts', () => this.api.put<Detail>(this.url('/offer'), {
      title: this.facts.title.trim(), company: this.facts.company.trim(), city: this.facts.city.trim(),
      url: this.facts.url.trim() || null, text: this.facts.text,
    }), 'Offre enregistrée');
    if (ok) this.editing.set(false);
  }

  protected saveTrack(): void {
    void this.run('track', () => this.api.put<Detail>(this.url('/track'), {
      stage: this.track.stage, sentAt: this.track.sentAt || null, nextKind: this.track.nextKind || null,
      nextAt: this.track.nextKind ? fromLocal(this.track.nextAt) : null, notes: this.track.notes,
    }), 'Suivi enregistré');
  }

  protected askDelete(): void {
    this.ask.set({
      title: 'Supprimer cette offre ?', confirm: 'Supprimer', danger: true,
      text: 'L’offre, son CV, sa lettre et son suivi seront supprimés. Cette action est définitive.',
      run: async () => {
        await this.api.delete(this.url());
        this.toast.ok('Offre supprimée');
        void this.router.navigate(['/app/candidatures']);
      },
    });
  }
}
