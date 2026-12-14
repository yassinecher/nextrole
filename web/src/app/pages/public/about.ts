import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon } from '../../core/icons';
import { Contact } from './contact';

/** S39 À propos: why nextrole, the five steps, the rules, what goes to the AI. */
@Component({
  selector: 'nr-about',
  imports: [RouterLink, Icon, Contact],
  styleUrl: '../../../design/boards/S39-about.css',
  template: `
    <div class="ds lp">
      <div class="dark">
        <header class="ctn hdr">
          <a class="brand" routerLink="/">nextrole<svg nrIcon="arrow-up-right"></svg></a>
          <nav aria-label="Navigation publique">
            <a routerLink="/" fragment="parcours">Le parcours</a>
            <a routerLink="/devenir-coach">Pour les coachs</a>
            <a class="on" routerLink="/a-propos" aria-current="page">À propos</a>
          </nav>
          <div class="row" style="gap: 14px">
            <a class="login" routerLink="/connexion">Se connecter</a>
            <a class="btn btn-accent" routerLink="/inscription">Commencer</a>
          </div>
        </header>
        <section class="ctn abh" aria-labelledby="h-about">
          <div style="display: flex; flex-direction: column; gap: 24px">
            <span class="eyb">À propos</span>
            <h1 id="h-about">Pourquoi chercher<span class="srf">seul ?</span></h1>
          </div>
          <p>Un CV écrit vite et un entretien préparé seul, ce n’est pas assez. Ici, l’IA écrit avec vous et de vrais recruteurs vous préparent. Vous décidez de tout.</p>
        </section>
      </div>

      <main class="ctn">
        <section class="sec" aria-labelledby="h-steps">
          <span class="lbl">Le parcours</span>
          <h2 class="h2" id="h-steps">Cinq étapes, de votre profil à l’entretien.</h2>
          <div class="strip">
            @for (s of steps; track s.n) { <div><span class="n">{{ s.n }}</span><b>{{ s.t }}</b></div> }
          </div>
          <p style="margin-top: 18px"><a class="c11" routerLink="/" fragment="parcours">Voir les cinq étapes</a></p>
        </section>

        <section class="sec" aria-labelledby="h-rules">
          <span class="lbl">Nos principes</span>
          <h2 class="h2" id="h-rules">Cinq règles, sans exception.</h2>
          <div class="pr5">
            @for (r of rules; track r.n) { <div><span class="n">{{ r.n }}</span><h3>{{ r.t }}</h3><p>{{ r.p }}</p></div> }
          </div>
        </section>

        <section class="sec" aria-labelledby="h-ai">
          <span class="lbl">L’IA, concrètement</span>
          <h2 class="h2" id="h-ai">Ce qui part, ce qui reste, combien de temps.</h2>
          <div class="flow">
            <div class="card"><h3 class="h16">Ce qui part vers l’IA</h3>
              <ul>
                <li class="li b13"><svg nrIcon="arrow-up-right"></svg>Vos réponses à l’entretien CV</li>
                <li class="li b13"><svg nrIcon="arrow-up-right"></svg>Votre CV, sans nom ni coordonnées, et le texte de l’offre</li>
                <li class="li b13"><svg nrIcon="arrow-up-right"></svg>Vos réponses dans la salle d’entraînement</li>
              </ul>
              <p class="c11 c-sec" style="margin: 0">Avant l’envoi, nous retirons votre nom, vos adresses e-mail, vos numéros de téléphone et vos liens.</p></div>
            <div class="card"><h3 class="h16">Ce qui ne part jamais</h3>
              <ul>
                <li class="li b13"><svg nrIcon="lock"></svg>Vos coordonnées : vous les ajoutez vous-même au CV</li>
                <li class="li b13"><svg nrIcon="lock"></svg>Votre e-mail et votre mot de passe</li>
                <li class="li b13"><svg nrIcon="lock"></svg>L’image de votre caméra</li>
              </ul></div>
            <div class="card"><h3 class="h16">Combien de temps</h3>
              <ul>
                <li class="li b13"><svg nrIcon="clock"></svg>Vos CV, lettres et candidatures : jusqu’à ce que vous les supprimiez</li>
                <li class="li b13"><svg nrIcon="clock"></svg>Vos entraînements et leurs rapports : jusqu’à ce que vous les supprimiez</li>
                <li class="li b13"><svg nrIcon="clock"></svg>Votre compte : jusqu’à ce que vous demandiez sa suppression</li>
              </ul></div>
          </div>
        </section>

        <section class="sec" aria-labelledby="h-who">
          <span class="lbl">Pour qui</span>
          <h2 class="h2" id="h-who">Deux publics, un même respect.</h2>
          <div class="k3">
            <div class="card"><span class="c11 c-sec">Candidats</span><h3 class="h16">Vous cherchez un emploi</h3>
              <p class="b13 c-sec" style="margin: 0">Jeunes diplômés, changement de métier, recherche active. En Tunisie, à distance, ou les deux.</p>
              <a class="btn btn-primary" routerLink="/inscription" style="align-self: flex-start">Commencer</a></div>
            <div class="card"><span class="c11 c-sec">Coachs</span><h3 class="h16">Vous êtes recruteur ou RH</h3>
              <p class="b13 c-sec" style="margin: 0">Recruteurs et responsables RH, vérifiés par notre équipe. Payés dans l’app, notés par leurs clients.</p>
              <a class="btn btn-secondary" routerLink="/devenir-coach" style="align-self: flex-start">Devenir coach</a></div>
            <div class="card"><span class="c11 c-sec">Ce que nous ne faisons pas</span>
              <span class="li b13"><svg nrIcon="x"></svg>Trier des candidats pour des recruteurs</span>
              <span class="li b13"><svg nrIcon="x"></svg>Envoyer des candidatures sans votre accord</span>
              <span class="li b13"><svg nrIcon="x"></svg>Lire vos CV, vos réponses ou vos séances</span>
              <span class="li b13"><svg nrIcon="x"></svg>Contourner les règles des sites d’emploi</span></div>
          </div>
        </section>

        <section class="sec" style="padding-bottom: 96px" aria-labelledby="h-model">
          <div class="dk">
            <div style="display: flex; flex-direction: column; gap: 14px"><span class="eyb">Notre modèle · à valider</span>
              <h2 id="h-model">Vous payez un service. Jamais avec vos données.</h2></div>
            <div style="display: flex; flex-direction: column; gap: 12px; justify-content: center">
              <span class="li b14"><svg nrIcon="check"></svg>Des pass d’entraînement, sans renouvellement automatique.</span>
              <span class="li b14"><svg nrIcon="check"></svg>Une commission sur les séances avec un coach.</span>
              <span class="li b14"><svg nrIcon="check"></svg>Vos données ne sont ni vendues, ni utilisées pour de la publicité.</span>
            </div>
          </div>
          <div class="k3" style="grid-template-columns: repeat(2, minmax(0, 1fr))">
            <div class="card"><h3 class="h16">Vos droits</h3>
              <p class="b13" style="margin: 0">Une copie de vos données, ou la suppression de votre compte : écrivez à l’administrateur de la plateforme.</p>
              <a class="c11" routerLink="/confidentialite">Lire la page Confidentialité</a></div>
            <div class="card"><h3 class="h16">Une question, une idée ?</h3>
              <p class="b13" style="margin: 0">Coach, école, partenaire ou simple curieux&nbsp;: écrivez-nous. Une personne vous répond.</p>
              <nr-contact topic="partnership" />
              <p class="b13" style="margin: 0">Un bug&nbsp;? <nr-contact box="aide" topic="bug" /></p></div>
          </div>
        </section>
      </main>

      <div class="dark">
        <footer class="ctn foot">
          <div style="display: flex; flex-direction: column; gap: 10px"><a class="brand" routerLink="/" style="display: inline-flex">nextrole<svg nrIcon="arrow-up-right"></svg></a>
            <span class="fn">Votre prochain poste. © 2026 nextrole</span></div>
          <div style="display: flex; flex-direction: column; gap: 14px; align-items: flex-end">
            <nav aria-label="Pied de page"><a routerLink="/" fragment="parcours">Le parcours</a><a routerLink="/devenir-coach">Pour les coachs</a><a routerLink="/a-propos">À propos</a><a routerLink="/confidentialite">Confidentialité</a><a routerLink="/aide">Aide</a><a routerLink="/connexion">Se connecter</a></nav>
            <span class="fn">Noms, offres et chiffres donnés à titre d’exemple.</span></div>
        </footer>
      </div>
    </div>
  `,
})
export class AboutPage {
  protected readonly steps = [
    { n: 'I', t: 'Votre profil' },
    { n: 'II', t: 'Les offres' },
    { n: 'III', t: 'La candidature' },
    { n: 'IV', t: 'La salle d’entraînement' },
    { n: 'V', t: 'L’entretien' },
  ];
  protected readonly rules = [
    { n: '01', t: 'Vous validez chaque ligne', p: 'Rien n’entre dans votre CV sans votre accord.' },
    { n: '02', t: 'Rien d’inventé', p: 'Chaque phrase renvoie à vos réponses.' },
    { n: '03', t: 'Rien ne part sans vous', p: 'Aucune candidature envoyée sans votre accord.' },
    { n: '04', t: 'Vos données restent à vous', p: 'Un coach ne voit que ce que vous partagez.' },
    { n: '05', t: 'Vos réponses, jamais vos émotions', p: 'Nous n’analysons ni vos émotions, ni votre personnalité, ni votre apparence.' },
  ];
}
