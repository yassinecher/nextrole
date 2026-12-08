import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon } from '../../core/icons';

/**
 * S58 Confidentialité, in plain words. Only what the app does today: the training room is
 * written, so no recording is kept; a lawyer reads the text before launch.
 */
@Component({
  selector: 'nr-privacy',
  imports: [RouterLink, Icon],
  styleUrl: '../../../design/boards/S58-privacy.css',
  template: `
    <div class="ds lp">
      <div class="dark">
        <header class="ctn hdr">
          <a class="brand" routerLink="/">nextrole<svg nrIcon="arrow-up-right"></svg></a>
          <nav aria-label="Navigation publique">
            <a routerLink="/" fragment="parcours">Le parcours</a>
            <a routerLink="/devenir-coach">Pour les coachs</a>
            <a routerLink="/a-propos">À propos</a>
          </nav>
          <div class="row" style="gap: 14px">
            <a class="login" routerLink="/connexion">Se connecter</a>
            <a class="btn btn-accent" routerLink="/inscription">Commencer</a>
          </div>
        </header>
        <section class="ctn pvh" aria-labelledby="h-pv">
          <div style="display: flex; flex-direction: column; gap: 24px">
            <span class="eyb">Confidentialité</span>
            <h1 id="h-pv">Vos données,<span class="srf">expliquées simplement.</span></h1>
          </div>
          <div style="display: flex; flex-direction: column; gap: 16px">
            <p>Ce que nous gardons, pourquoi, combien de temps, et qui peut le voir.</p>
            <span class="up">Mise à jour le 5 déc. 2026</span>
          </div>
        </section>
      </div>

      <main class="ctn">
        <section class="sec" aria-labelledby="h-short">
          <span class="slb">En bref</span>
          <h2 class="h2" id="h-short">Trois choses à retenir.</h2>
          <div class="r3">
            <div><p>Votre nom ne part jamais à l’IA.</p></div>
            <div><p>Nous ne gardons jamais votre voix. Pendant un appel, Google l’écrit en texte et peut la garder.</p></div>
            <div><p>Un coach ne voit que ce que vous partagez.</p></div>
          </div>
        </section>

        <section class="sec" aria-labelledby="h-keep">
          <span class="slb">Ce que nous gardons</span>
          <h2 class="h2" id="h-keep">Chaque donnée a un but. <span class="srf">Et une date de fin.</span></h2>
          <div class="dt" role="table" aria-label="Données gardées">
            <div class="rw" role="row"><span role="columnheader">Donnée</span><span role="columnheader">Pourquoi</span><span role="columnheader">Combien de temps</span></div>
            @for (r of kept; track r.what) {
              <div class="rw" role="row">
                <span role="cell"><b>{{ r.what }}</b>@if (r.note) { <br><span class="s">{{ r.note }}</span> }</span>
                <span class="s" role="cell">{{ r.why }}</span>
                <span class="d" role="cell">{{ r.until }}</span>
              </div>
            }
          </div>
        </section>

        <section class="sec" aria-labelledby="h-ai">
          <span class="slb">L’IA</span>
          <h2 class="h2" id="h-ai">Ce qui part. <span class="srf">Ce qui reste ici.</span></h2>
          <div class="k2">
            <div class="card"><h3 class="h16">Part vers l’IA, sans votre nom</h3>
              <ul>
                <li class="li"><svg nrIcon="arrow-up-right"></svg>Vos réponses à l’entretien CV</li>
                <li class="li"><svg nrIcon="arrow-up-right"></svg>Votre CV et le texte de l’offre</li>
                <li class="li"><svg nrIcon="arrow-up-right"></svg>Vos réponses dans la salle d’entraînement</li>
                <li class="li"><svg nrIcon="arrow-up-right"></svg>Votre voix pendant un appel : Google l’écrit en texte et peut la garder</li>
              </ul>
              <p class="c11 c-sec" style="margin: 0">Avant l’envoi, nous retirons votre nom, vos adresses e-mail, vos numéros de téléphone et vos liens.</p></div>
            <div class="card"><h3 class="h16">Ne part jamais</h3>
              <ul>
                <li class="li"><svg nrIcon="lock"></svg>Vos coordonnées : vous les ajoutez vous-même au CV</li>
                <li class="li"><svg nrIcon="lock"></svg>Votre e-mail et votre mot de passe</li>
                <li class="li"><svg nrIcon="lock"></svg>L’image de votre caméra</li>
                <li class="li"><svg nrIcon="lock"></svg>Vos réponses enregistrées hors appel : elles deviennent du texte sur notre serveur, puis le son est effacé</li>
              </ul></div>
          </div>
        </section>

        <section class="sec" aria-labelledby="h-coach">
          <div class="dk">
            <h2 id="h-coach">Avec un coach. <span class="srf">Vous décidez de ce qu’il voit.</span></h2>
            <ol>
              <li><span class="n">1</span>Rien n’est partagé par défaut. Vous choisissez ce que votre coach voit.</li>
              <li><span class="n">2</span>Vous arrêtez un partage quand vous voulez, depuis votre espace.</li>
              <li><span class="n">3</span>Le coach juge des réponses, jamais une personne.</li>
              <li><span class="n">4</span>L’équipe nextrole ne lit ni vos CV, ni vos réponses, ni vos lettres.</li>
            </ol>
          </div>
        </section>

        <section class="sec" id="mesure" aria-labelledby="h-count">
          <span class="slb">Mesure d’audience</span>
          <h2 class="h2" id="h-count">Compter les visites. <span class="srf">Pas les personnes.</span></h2>
          <div class="k2">
            <div class="card"><h3 class="h16">Ce que nous comptons</h3>
              <ul>
                <li class="li"><svg nrIcon="check"></svg>Connecté : une visite par jour, avec votre compte</li>
                <li class="li"><svg nrIcon="check"></svg>Sans compte : une visite par jour, sans rien garder dans votre navigateur</li>
                <li class="li"><svg nrIcon="check"></svg>Les pages vues, sans ce qu’elles contiennent, et le site d’où vous venez</li>
              </ul>
              <p class="c11 c-sec" style="margin: 0">Pas de publicité, pas d’outil d’un autre site. Les pages vues sont effacées après 13 mois.</p></div>
            <div class="card"><h3 class="h16">Comment</h3>
              <p class="b13" style="margin: 0">Sans compte, le serveur fait chaque jour un code à partir de votre adresse et de votre navigateur.
                Ce code change tous les jours et l’adresse n’est pas gardée : on ne peut pas vous suivre d’un jour à l’autre.</p></div>
          </div>
        </section>

        <section class="sec" aria-labelledby="h-never">
          <span class="slb">Jamais</span>
          <h2 class="h2" id="h-never">Ce que nous ne ferons pas.</h2>
          <div class="nv">
            <span class="li">Analyser vos émotions, votre personnalité ou votre apparence.</span>
            <span class="li">Vendre vos données, ou nous en servir pour de la publicité.</span>
            <span class="li">Envoyer une candidature à votre place.</span>
            <span class="li">Montrer votre profil à des recruteurs.</span>
          </div>
        </section>

        <section class="sec" style="padding-bottom: 96px" aria-labelledby="h-rights">
          <div class="k2">
            <div class="card"><h3 class="h16" id="h-rights">Vos droits</h3>
              <p class="b13" style="margin: 0">Une copie de vos données, une correction, la suppression de votre compte : écrivez-nous. Une personne vous répond.</p>
              <span class="b13"><b>contact&#64;nextrole.example</b>&ngsp;<span class="c11 c-sec">· adresse d’exemple</span></span></div>
            <div class="card"><h3 class="h16">Ce texte <span class="badge">À valider</span></h3>
              <p class="b13" style="margin: 0">Une proposition. Un juriste le relira avant le lancement.</p></div>
          </div>
        </section>
      </main>

      <div class="dark">
        <footer class="ctn foot">
          <div style="display: flex; flex-direction: column; gap: 10px"><a class="brand" routerLink="/" style="display: inline-flex">nextrole<svg nrIcon="arrow-up-right"></svg></a>
            <span class="fn">Votre prochain poste. © 2026 nextrole</span></div>
          <div style="display: flex; flex-direction: column; gap: 14px; align-items: flex-end">
            <nav aria-label="Pied de page"><a routerLink="/" fragment="parcours">Le parcours</a><a routerLink="/devenir-coach">Pour les coachs</a><a routerLink="/a-propos">À propos</a><a class="on" routerLink="/confidentialite" aria-current="page">Confidentialité</a><a routerLink="/aide">Aide</a><a routerLink="/connexion">Se connecter</a></nav>
            <span class="fn">Noms, offres et chiffres donnés à titre d’exemple.</span></div>
        </footer>
      </div>
    </div>
  `,
})
export class PrivacyPage {
  protected readonly kept = [
    { what: 'Votre compte', note: 'E-mail et mot de passe chiffré. Avec Google, Microsoft ou GitHub : seulement votre nom, votre e-mail et l’identifiant du compte, jamais son mot de passe', why: 'Vous connecter', until: 'Jusqu’à la suppression du compte' },
    { what: 'Votre profil, vos CV, vos lettres', note: '', why: 'Écrire vos documents', until: 'Jusqu’à ce que vous les supprimiez' },
    { what: 'Vos projets GitHub', note: 'Seulement les dépôts publics que vous choisissez, dans le compte que vous donnez', why: 'Les ajouter à votre profil et les relire', until: 'Jusqu’à la suppression du compte' },
    { what: 'Vos offres et candidatures', note: '', why: 'Suivre vos démarches', until: 'Jusqu’à ce que vous les supprimiez' },
    { what: 'Vos entraînements et leurs rapports', note: 'À l’oral : seul le texte est gardé, jamais le son', why: 'Voir vos progrès', until: 'Jusqu’à ce que vous les supprimiez' },
    { what: 'Messages et séances avec un coach', note: '', why: 'Préparer et suivre vos séances', until: 'Jusqu’à la suppression du compte' },
  ];
}
