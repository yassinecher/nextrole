import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { Icon, IconName } from '../../core/icons';
import { CvImport } from './cv-import';
import { ReviewOffer } from './review-offer';
import { InterviewView, Lang, ProfileView } from './model';

interface Theme { icon: IconName; title: string; text: string; minutes: number }

const THEMES: Theme[] = [
  { icon: 'user', title: 'Vous et votre objectif', text: 'Le poste visé, la ville, la date à laquelle vous pouvez commencer.', minutes: 2 },
  { icon: 'school', title: 'Formation', text: 'Diplômes, écoles, années, et les cours utiles si vous débutez.', minutes: 2 },
  { icon: 'briefcase', title: 'Expériences', text: 'Stages, emplois, missions : ce que vous avez construit, avec quels outils.', minutes: 4 },
  { icon: 'code', title: 'Projets', text: 'Projet de fin d’études, projets personnels : le problème, votre part, le résultat.', minutes: 3 },
  { icon: 'star', title: 'Compétences et langues', text: 'Chaque compétence est reliée à un exemple tiré de vos réponses.', minutes: 2 },
  { icon: 'sliders', title: 'Vos préférences', text: 'Contrat, rythme, télétravail. Elles guideront le classement des offres.', minutes: 2 },
];

/** S22: how to start the profile, with the onboarding interview or a blank CV. */
@Component({
  selector: 'nr-career-start',
  imports: [FormsModule, RouterLink, Icon, CvImport, ReviewOffer],
  styleUrl: '../../../design/boards/S22-onboarding-start.css',
  template: `
    <main class="main" style="flex-direction: row; flex-wrap: wrap; justify-content: center; align-items: flex-start; gap: 24px">
      <section class="card" aria-labelledby="h-start" style="flex: 999 1 640px; padding: 28px 32px; gap: 24px">
        <div style="display: flex; flex-direction: column; gap: 8px">
          <span class="ov c-brand">Premiers pas</span>
          <h1 class="d28" id="h-start">Faisons connaissance</h1>
          <p class="b14 c-sec" style="max-width: 640px">Un entretien d’environ 15 minutes, à l’écrit ou à l’oral. L’IA pose les questions ; vos réponses remplissent votre profil et votre CV. Rien n’y entre sans votre accord.</p>
        </div>
        <fieldset class="field" style="gap: 10px; border: 0; padding: 0; margin: 0">
          <legend class="lbl" style="margin-bottom: 10px">Comment voulez-vous commencer&nbsp;?</legend>
          <div class="grid3" style="gap: 12px">
            <label class="opt" [class.is-on]="choice() === 'interview'">
              <span class="top"><span class="lg lg-d"><svg nrIcon="message"></svg></span>
                <input type="radio" name="start" [checked]="choice() === 'interview'" (change)="choice.set('interview')" aria-label="Faire l’entretien de départ"></span>
              <span class="row wrap" style="gap: 8px"><b class="t14">Faire l’entretien de départ</b><span class="badge bd-s">Conseillé</span></span>
              <span class="p12 c-sec">Crée votre profil et votre CV, en français et en anglais, à partir de vos réponses.</span>
              <span class="meta"><svg nrIcon="clock" class="ic-12"></svg>6 thèmes · environ 15 min</span>
            </label>
            <label class="opt" [class.is-on]="choice() === 'import'">
              <span class="top"><span class="lg lg-g"><svg nrIcon="file"></svg></span>
                <input type="radio" name="start" [checked]="choice() === 'import'" (change)="choice.set('import')" aria-label="Importer mon CV"></span>
              <b class="t14">Importer mon CV</b>
              <span class="p12 c-sec">PDF ou Word. Nous en tirons les faits ; l’entretien ne pose ensuite que les questions qui manquent.</span>
              <span class="meta"><svg nrIcon="clock" class="ic-12"></svg>5 à 8 min</span>
            </label>
            <label class="opt" [class.is-on]="choice() === 'blank'">
              <span class="top"><span class="lg"><svg nrIcon="pen"></svg></span>
                <input type="radio" name="start" [checked]="choice() === 'blank'" (change)="choice.set('blank')" aria-label="Partir d’un CV vide"></span>
              <b class="t14">Partir d’un CV vide</b>
              <span class="p12 c-sec">Vous remplissez le CV vous-même. Votre profil restera à compléter.</span>
              <span class="meta"><svg nrIcon="clock" class="ic-12"></svg>Sans entretien</span>
            </label>
          </div>
        </fieldset>
        @if (choice() === 'import') {
          <section class="card" aria-labelledby="h-import" style="gap: 12px">
            <h2 class="h16" id="h-import">Votre CV</h2>
            @if (imported()) {
              <div class="callout brand"><svg nrIcon="check"></svg><span>Votre CV est dans votre profil (rempli à {{ imported()!.completion }} %). L’entretien va compléter ce qui manque.</span></div>
              @if (!offerClosed()) { <nr-review-offer (closed)="offerClosed.set(true)" /> }
            } @else {
              <nr-cv-import [quiet]="true" (imported)="imported.set($event)" />
            }
          </section>
        }
        <section aria-labelledby="h-themes" style="display: flex; flex-direction: column; gap: 12px">
          <div class="row between wrap"><h2 class="h16" id="h-themes">Ce que l’entretien couvre</h2>
            <span class="c11 c-sec">Les questions suivent vos réponses : on ne vous redemande pas ce que vous avez déjà dit.</span></div>
          <div class="grid2" style="gap: 10px">
            @for (t of themes; track t.title) {
              <div class="th"><span class="n"><svg [nrIcon]="t.icon" class="ic-16"></svg></span>
                <div><b class="t13">{{ t.title }}</b><p class="p12 c-sec">{{ t.text }}</p></div><span class="c11m c-sec">{{ t.minutes }} min</span></div>
            }
          </div>
        </section>
        <div class="grid2" style="gap: 16px; align-items: start">
          <label class="field"><span class="lbl">Langue de l’entretien</span>
            <span class="sel"><select [ngModel]="language()" (ngModelChange)="language.set($event)"><option value="fr">Français</option><option value="en">English</option><option value="ar">عربي (fusha)</option></select><svg nrIcon="chevron-down"></svg></span>
            <span class="hint">Le CV sera aussi proposé dans l’autre langue.</span></label>
          <div class="field"><span class="lbl">Vous répondez</span>
            <div class="row wrap" style="gap: 6px"><span class="badge bd-n"><svg nrIcon="pen" class="ic-12"></svg>À l’écrit</span><span class="badge bd-n"><svg nrIcon="mic" class="ic-12"></svg>À l’oral</span></div>
            <span class="hint">À l’oral, le micro écrit votre réponse ; vous la relisez avant de l’envoyer. Le son n’est pas gardé.</span></div>
        </div>
        <div class="grid2" style="gap: 12px">
          <div class="callout brand"><svg nrIcon="lock"></svg><span>Vos coordonnées restent ici : elles ne sont jamais envoyées à l’IA.</span></div>
          <div class="callout"><svg nrIcon="shield"></svg><span>Aucune question sur la santé, la religion, les opinions ou la situation familiale. Inutile d’en parler dans vos réponses.</span></div>
        </div>
        @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
        <div style="display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px; padding-top: 16px; border-top: 1px solid #e2e8e3">
          <a class="btn btn-ghost" routerLink="/app"><svg nrIcon="arrow-left"></svg>Retour</a>
          <div class="row wrap" style="gap: 8px">
            @if (choice() === 'import' && imported()) { <a class="btn btn-secondary" routerLink="/app/profil">Voir mon profil</a> }
            @else { <a class="btn btn-secondary" routerLink="/app">Plus tard</a> }
            <button class="btn btn-primary btn-lg" type="button" [disabled]="busy() || (choice() === 'import' && !imported())" (click)="go()">
              {{ choice() === 'blank' ? 'Ouvrir mon CV' : choice() === 'import' ? 'Compléter avec l’entretien' : active() ? 'Reprendre l’entretien' : 'Commencer l’entretien' }}<svg nrIcon="arrow-right"></svg></button>
          </div>
        </div>
      </section>
      <aside class="hero" aria-label="Ce que vous obtenez" style="flex: 1 1 340px; padding: 26px; gap: 22px">
        <span class="ov c-lime">Ce que vous obtenez</span>
        <div class="info dark"><span class="tile"><svg nrIcon="user"></svg></span><div class="tx"><b class="t14">Un profil complet</b>
          <p class="p13 c-onbm">Poste visé, compétences, préférences. Il servira à classer vos offres et à préparer vos entretiens. Personne d’autre ne le voit.</p></div></div>
        <div class="info dark"><span class="tile"><svg nrIcon="file-text"></svg></span><div class="tx"><b class="t14">Un CV prêt en PDF</b>
          <p class="p13 c-onbm">En français et en anglais, avec le modèle Original. Vous le relisez avant de le créer.</p></div></div>
        <div class="info dark"><span class="tile"><svg nrIcon="check"></svg></span><div class="tx"><b class="t14">Rien d’inventé</b>
          <p class="p13 c-onbm">Chaque ligne vient de vos réponses. Ce qui reste flou est signalé « À vérifier ».</p></div></div>
        <hr style="border: 0; height: 1px; background: rgba(255, 255, 255, 0.14); margin: 0">
        <span class="ov c-onbs">Première question</span>
        <div class="dk"><span class="who"><svg nrIcon="sparkle" class="ic-14"></svg></span>
          <p class="p13">{{ language() === 'ar' ? 'ما هو العمل الذي تبحث عنه حاليًا؟ وفي أيّ مدينة تودّ أن تعمل؟' : language() === 'en' ? 'What job are you looking for right now, and in which city would you like to work?' : 'Quel poste cherchez-vous en ce moment, et dans quelle ville aimeriez-vous travailler ?' }}</p></div>
        <p class="b12 c-onbs">Vous pouvez arrêter quand vous voulez : vos réponses sont gardées, et vous reprenez là où vous en étiez.</p>
      </aside>
    </main>
  `,
})
export class CareerStart {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);

  protected readonly themes = THEMES;
  protected readonly choice = signal<'interview' | 'import' | 'blank'>('interview');
  protected readonly imported = signal<ProfileView | null>(null);
  protected readonly offerClosed = signal(false);
  protected readonly language = signal<Lang | 'ar'>('fr');
  protected readonly active = signal(false);
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  constructor() {
    void this.api.get<InterviewView>('/api/career/interview')
      .then((i) => {
        this.active.set(i.status === 'active');
        this.language.set(i.language);
      })
      .catch(() => undefined);
  }

  protected async go(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      if (this.choice() === 'blank') {
        try {
          await this.api.post('/api/career/cv/create', { empty: true, language: this.language() === 'ar' ? 'fr' : this.language(), email: this.auth.user()?.email ?? '' });
        } catch (e) {
          if (!(e instanceof ApiError && e.code === 'cv_exists')) throw e;
        }
        await this.router.navigateByUrl('/app/profil/cv');
      } else {
        await this.api.post('/api/career/interview', { language: this.language() });
        await this.router.navigateByUrl('/app/entretien-de-depart');
      }
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
