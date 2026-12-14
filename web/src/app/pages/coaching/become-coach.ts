import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Contact } from '../public/contact';
import { JOBS, SPECIALTIES, SPECIALTY_LABEL, Specialty } from './common';

interface Application { status: 'pending' | 'approved' | 'rejected' | 'suspended'; appliedAt: string; decisionNote: string | null }

/** S56 Devenir coach: the public page and the application, sent once signed in. */
@Component({
  selector: 'nr-become-coach',
  imports: [FormsModule, RouterLink, Icon, Contact],
  styleUrl: '../../../design/boards/S56-become-coach.css',
  template: `
    <div class="ds lp">
      <div class="dark">
        <header class="ctn hdr">
          <a class="brand" routerLink="/">nextrole<svg nrIcon="arrow-up-right"></svg></a>
          <nav aria-label="Navigation publique"><a routerLink="/" fragment="parcours">Le parcours</a><a class="on" routerLink="/devenir-coach" aria-current="page">Pour les coachs</a><a routerLink="/a-propos">À propos</a></nav>
          <div class="row" style="gap: 14px">
            @if (auth.user()) { <a class="btn btn-accent" routerLink="/app">Mon espace</a> }
            @else { <a class="login" routerLink="/connexion">Se connecter</a><a class="btn btn-accent" routerLink="/inscription">Commencer</a> }
          </div>
        </header>
        <section class="ctn coh" aria-labelledby="h-co">
          <div style="display: flex; flex-direction: column; gap: 26px">
            <span class="eyb">Pour les coachs</span>
            <h1 id="h-co">Recruteur ou RH&nbsp;?<span class="srf">Devenez coach.</span></h1>
            <p>Vous connaissez les entretiens de l’intérieur. Aidez des candidats à les réussir.</p>
            <div class="row" style="gap: 22px; margin-top: 6px"><a class="btn btn-accent btn-lg" routerLink="/devenir-coach" fragment="rejoindre">Proposer ma candidature</a>
              <a class="lk" routerLink="/devenir-coach" fragment="espace">Découvrir l’espace coach ↓</a></div>
          </div>
          <div class="stg" aria-hidden="true">
            <div class="gl" style="inset-inline-start: 0; top: 8px; width: 300px"><span class="k">Nouvelle demande</span><b>Simulation d’entretien</b><span>Jeudi, 18:00 · 75 min</span></div>
            <div class="gl" style="inset-inline-end: 0; top: 128px; width: 250px"><span class="k">Partagé avec vous</span><b>L’offre visée</b><span>Et la date de l’entretien</span></div>
            <div class="gl" style="inset-inline-start: 48px; top: 250px; width: 230px"><span class="stars">★★★★★</span><b>Des avis vérifiés</b><span>Laissés après chaque séance</span></div>
          </div>
        </section>
      </div>
      <main>
        <section class="ctn sec" id="espace" aria-labelledby="h-esp">
          <span class="slb">L’espace coach</span>
          <h2 class="h2" id="h-esp">Vous coachez. <span class="srf">On s’occupe du reste.</span></h2>
          <div class="g4">
            <div><span class="n">I</span><h3>Des clients prêts</h3><p>Ils arrivent avec un CV, une offre précise, et déjà entraînés.</p></div>
            <div><span class="n">II</span><h3>Des séances préparées</h3><p>Ce que le candidat partage, une grille, vos notes. L’IA résume, vous décidez.</p></div>
            <div><span class="n">III</span><h3>Vos séances, vos tarifs</h3><p>Une simulation, un bilan, un programme en plusieurs séances. Toujours en individuel, payés dans l’app.</p></div>
            <div><span class="n">IV</span><h3>Une réputation qui grandit</h3><p>Des avis laissés après chaque séance, par de vrais clients.</p></div>
          </div>
        </section>
        <section class="ctn sec" aria-labelledby="h-join3">
          <span class="slb">Rejoindre</span>
          <h2 class="h2" id="h-join3">Trois étapes. <span class="srf">Une vraie rencontre.</span></h2>
          <div class="st3">
            <div><span class="n">01</span><h3>Vous postulez</h3><p>Votre parcours, en quelques lignes.</p></div>
            <div><span class="n">02</span><h3>Nous échangeons</h3><p>Une conversation avec l’équipe, pour vérifier et se connaître.</p></div>
            <div><span class="n">03</span><h3>Vous ouvrez votre agenda</h3><p>Vos créneaux, vos séances, vos tarifs.</p></div>
          </div>
        </section>
        <section class="ctn sec" id="charte" aria-label="La charte des coachs">
          <div class="dk">
            <div style="display: flex; flex-direction: column; gap: 16px"><span class="eyb">La charte</span><h2>Ce que le candidat vous confie, il le garde.</h2></div>
            <div style="display: flex; flex-direction: column; gap: 14px; justify-content: center">
              <span class="li"><svg nrIcon="check"></svg>Vous ne voyez que ce qu’il partage, offre par offre.</span>
              <span class="li"><svg nrIcon="check"></svg>La vidéo des séances n’est jamais enregistrée.</span>
              <span class="li"><svg nrIcon="check"></svg>Vous jugez des réponses, jamais une personne.</span>
              <span class="li"><svg nrIcon="check"></svg><span>Tout passe par l’app : 15&nbsp;% de commission par séance.</span></span>
            </div>
          </div>
        </section>
        <section class="ctn sec" id="rejoindre" aria-labelledby="h-join" style="padding-bottom: 120px">
          <div class="jn">
            <div>
              <span class="slb">Votre candidature</span>
              <h2 class="h2" id="h-join">Parlez-nous <span class="srf">de vous.</span></h2>
              <p class="lead">Une personne de l’équipe vous lit et vous répond. Rien n’est publié avant notre échange.</p>
              <p class="b13 c-sec" style="margin: 14px 0 0">Une question avant&nbsp;? <nr-contact topic="coaching" /></p>
            </div>
            @if (application(); as a) {
              <div class="fm" role="status">
                @switch (a.status) {
                  @case ('pending') {
                    <h3 class="h16">Votre candidature est bien reçue</h3>
                    <p class="b13 c-sec">Envoyée le {{ day(a.appliedAt) }}. Une personne de l’équipe la lit, puis vous propose un échange.
                      La réponse arrive dans <a routerLink="/aide">Aide</a>, « Mes demandes », et par e-mail.</p>
                  }
                  @case ('approved') {
                    <h3 class="h16">Vous êtes coach sur nextrole</h3>
                    <p class="b13 c-sec">Ouvrez votre espace : votre profil public, vos programmes et vos créneaux.</p>
                    <a class="btn btn-primary" routerLink="/pro">Ouvrir l’espace coach</a>
                  }
                  @case ('suspended') {
                    <h3 class="h16">Votre profil de coach est suspendu</h3>
                    <p class="b13 c-sec">{{ a.decisionNote || 'L’équipe vous a écrit pour en parler.' }}</p>
                  }
                  @default {
                    <h3 class="h16">Votre candidature n’a pas été retenue</h3>
                    @if (a.decisionNote) { <p class="b13 c-sec">{{ a.decisionNote }}</p> }
                    <button class="btn btn-secondary" type="button" (click)="application.set(null)">Proposer une nouvelle candidature</button>
                  }
                }
              </div>
            } @else {
              <form class="fm" aria-label="Proposer ma candidature de coach" (ngSubmit)="send()">
                @if (auth.user(); as me) {
                  <div class="grid2" style="gap: 16px">
                    <label class="field"><span class="lbl">Prénom et nom</span><span class="input"><input type="text" [value]="me.displayName" disabled></span></label>
                    <label class="field"><span class="lbl">E-mail</span><span class="input"><input type="email" [value]="me.email" disabled></span></label>
                  </div>
                } @else {
                  <div class="callout"><svg nrIcon="info"></svg><span>Pour envoyer votre candidature, <a routerLink="/inscription" [queryParams]="{ suite: '/devenir-coach' }">créez votre compte</a>
                    ou <a routerLink="/connexion" [queryParams]="{ suite: '/devenir-coach' }">connectez-vous</a>.</span></div>
                }
                <div class="grid2" style="gap: 16px">
                  <label class="field"><span class="lbl">Votre métier</span><span class="sel" style="width: 100%"><select name="job" [(ngModel)]="job">
                    @for (j of jobs; track j) { <option [value]="j">{{ j }}</option> }
                  </select><svg nrIcon="chevron-down"></svg></span></label>
                  <label class="field"><span class="lbl">Années d’expérience</span><span class="sel" style="width: 100%"><select name="experience" [(ngModel)]="experience">
                    <option value="lt3">Moins de 3 ans</option><option value="3to5">3 à 5 ans</option><option value="5to10">5 à 10 ans</option><option value="gt10">Plus de 10 ans</option>
                  </select><svg nrIcon="chevron-down"></svg></span></label>
                </div>
                <fieldset style="border: 0; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 10px">
                  <legend class="lbl" style="padding: 0; margin-bottom: 10px">Ce que vous aimez préparer</legend>
                  <div class="row wrap" style="gap: 8px">
                    @for (s of specialties; track s) {
                      <label class="spc"><input type="checkbox" [checked]="picked().has(s)" (change)="toggle(s)">{{ specialtyLabel[s] }}</label>
                    }
                  </div>
                </fieldset>
                <label class="field"><span class="lbl">Un lien vers votre parcours <span class="c-sec" style="font-weight: 400">(facultatif)</span></span>
                  <span class="input"><input type="url" name="link" [(ngModel)]="link" placeholder="https://… un profil en ligne ou un site"></span></label>
                <label class="field"><span class="lbl">Ce que vous voulez transmettre</span>
                  <span class="input area"><textarea name="motivation" maxlength="400" style="min-height: 96px" [(ngModel)]="motivation" placeholder="En quelques lignes."></textarea></span>
                  <span class="c11 c-sec">{{ motivation.length }} / 400 caractères</span></label>
                <label class="check"><input type="checkbox" name="charter" [(ngModel)]="charter">J’ai lu la <a routerLink="/devenir-coach" fragment="charte">charte des coachs</a></label>
                @if (error()) { <p class="callout danger" role="alert">{{ error() }}</p> }
                <div class="row between wrap" style="gap: 12px; padding-top: 4px">
                  <span class="c11 c-sec">Vos données servent seulement à étudier votre candidature.</span>
                  @if (auth.user()) {
                    <button class="btn btn-primary btn-lg" type="submit" [disabled]="busy() || !charter || motivation.trim().length < 10">{{ busy() ? 'Envoi…' : 'Envoyer ma candidature' }}</button>
                  } @else {
                    <a class="btn btn-primary btn-lg" routerLink="/inscription" [queryParams]="{ suite: '/devenir-coach' }">Créer mon compte</a>
                  }
                </div>
              </form>
            }
          </div>
        </section>
      </main>
      <div class="dark">
        <footer class="ctn foot">
          <div style="display: flex; flex-direction: column; gap: 10px"><a class="brand" routerLink="/" style="display: inline-flex">nextrole<svg nrIcon="arrow-up-right"></svg></a>
            <span class="fn">Votre prochain poste. © 2026 nextrole</span></div>
          <div style="display: flex; flex-direction: column; gap: 14px; align-items: flex-end">
            <nav aria-label="Pied de page"><a routerLink="/" fragment="parcours">Le parcours</a><a routerLink="/devenir-coach">Pour les coachs</a><a routerLink="/a-propos">À propos</a><a routerLink="/confidentialite">Confidentialité</a><a routerLink="/connexion">Se connecter</a></nav>
          </div>
        </footer>
      </div>
    </div>
  `,
})
export class BecomeCoach {
  protected readonly auth = inject(Auth);
  private readonly api = inject(Api);

  protected readonly application = signal<Application | null>(null);
  protected readonly picked = signal(new Set<Specialty>());
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly jobs = JOBS;
  protected readonly specialties = SPECIALTIES;
  protected readonly specialtyLabel = SPECIALTY_LABEL;
  protected readonly day = fmtDay;
  protected job = JOBS[0];
  protected experience = '3to5';
  protected link = '';
  protected motivation = '';
  protected charter = false;

  constructor() {
    if (this.auth.user()) void this.load();
  }

  private async load(): Promise<void> {
    try {
      this.application.set(await this.api.get<Application>('/api/coach/applications/me'));
    } catch (e) {
      if ((e as ApiError).status !== 404) this.error.set(messageOf(e));
    }
  }

  protected toggle(s: Specialty): void {
    const next = new Set(this.picked());
    if (!next.delete(s)) next.add(s);
    this.picked.set(next);
  }

  protected async send(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      this.application.set(await this.api.post<Application>('/api/coach/applications', {
        job: this.job, experience: this.experience, specialties: [...this.picked()],
        link: this.link.trim() || null, motivation: this.motivation.trim(), charter: this.charter,
      }));
    } catch (e) {
      const fields = Object.values((e as ApiError).fields ?? {});
      this.error.set(fields.length ? fields.join(' ') : messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
