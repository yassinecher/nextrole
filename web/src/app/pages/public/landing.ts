import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon } from '../../core/icons';

/** S38 Accueil public. The pictures of each step are examples, as the footer says. */
@Component({
  selector: 'nr-landing',
  imports: [RouterLink, Icon],
  styleUrl: '../../../design/boards/S38-landing.css',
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
        <section class="ctn lhero" aria-label="Présentation">
          <div style="display: flex; flex-direction: column; gap: 28px">
            <span class="eyb">Votre prochain poste</span>
            <h1 class="h1">Il existe déjà.<span class="srf">Allons le chercher.</span></h1>
            <p class="sub">Cinq étapes entre «&nbsp;je&nbsp;cherche&nbsp;»<br />et «&nbsp;je&nbsp;commence&nbsp;lundi&nbsp;».</p>
            <div class="row wrap" style="gap: 28px">
              <a class="btn btn-accent btn-lg" routerLink="/inscription">Commencer</a>
              <a class="down" routerLink="/" fragment="parcours">Voir les étapes<svg nrIcon="chevron-down" class="ic-14"></svg></a>
            </div>
          </div>
          <div class="stage" aria-hidden="true">
            <span class="glow"></span>
            <div class="sheet"><i class="t"></i><i style="width: 44%"></i><i class="s"></i><i></i><i style="width: 88%"></i>
              <p class="hl"><span>utilisés chaque jour par l’équipe logistique</span></p>
              <i style="width: 72%"></i><i class="s"></i><i></i><i style="width: 80%"></i><i style="width: 64%"></i><i class="s"></i><i style="width: 90%"></i><i style="width: 70%"></i></div>
            <div class="gls" style="right: -64px; top: 30px"><b>86&nbsp;%</b><span>de correspondance</span></div>
            <div class="gls" style="left: -40px; top: 250px"><span class="wv">
              @for (h of wave1; track $index) { <i [style.height.px]="h"></i> }
            </span><span>0:42</span></div>
            <div class="gls" style="right: 20px; top: 352px"><svg nrIcon="calendar"></svg><span>Vendredi, 10:00 · entretien</span></div>
          </div>
        </section>
      </div>
      <main>
        <section class="ctn par" id="parcours" aria-labelledby="h-par">
          <span class="lbl">Le parcours</span>
          <h2 id="h-par">Cinq étapes. <span class="srf">Jamais seul.</span></h2>
          <div class="chs">
            <article class="ch" aria-labelledby="h-c1">
              <span class="num">I</span>
              <div><span class="lbl">Étape I</span><h3 id="h-c1">Votre profil</h3><p>Répondez à quelques questions. Votre CV s’écrit avec vos mots.</p></div>
              <div class="gl" aria-hidden="true"><span class="q">Qui s’en servait, et qu’est-ce que ça a changé&nbsp;?</span>
                <div class="cvl"><i style="width: 70%"></i><span>Tableau de bord <em>utilisé chaque jour par l’équipe logistique</em></span><i style="width: 52%"></i></div></div>
            </article>
            <article class="ch" aria-labelledby="h-c2">
              <span class="num">II</span>
              <div><span class="lbl">Étape II</span><h3 id="h-c2">Les offres</h3><p>Nous cherchons pour vous. Même les offres qu’on ne voit pas ailleurs.</p></div>
              <div class="gl" aria-hidden="true">
                <div class="orow"><span class="lg lg-d lg-s">MS</span><span class="grow">Développeur full-stack</span><b>86&nbsp;%</b></div>
                <div class="orow b1"><span class="lg lg-g lg-s">BW</span><span class="grow">Full-stack Developer</span><b>72&nbsp;%</b></div>
                <div class="orow b2"><span class="lg lg-w lg-s">OD</span><span class="grow">Développeur TypeScript</span><b>70&nbsp;%</b></div></div>
            </article>
            <article class="ch" aria-labelledby="h-c3">
              <span class="num">III</span>
              <div><span class="lbl">Étape III</span><h3 id="h-c3">La candidature</h3><p>Un CV et une lettre pour chaque offre. Vous suivez tout au même endroit.</p></div>
              <div class="gl" aria-hidden="true"><div class="pp"><span><svg nrIcon="file" class="ic-14"></svg>CV · 1 page</span><span><svg nrIcon="letter" class="ic-14"></svg>Lettre</span></div>
                <div class="trk"><span class="st">Envoyée</span><span class="ln"></span><span class="st">Relance</span><span class="ln"></span><span class="st on">Entretien</span></div></div>
            </article>
            <article class="ch" aria-labelledby="h-c4">
              <span class="num">IV</span>
              <div><span class="lbl">Étape IV</span><h3 id="h-c4">La salle d’entraînement</h3><p>Entraînez-vous comme en vrai. Prenez les bons réflexes, corrigez vos erreurs.</p></div>
              <div class="gl" aria-hidden="true"><span class="wv2">
                @for (h of wave2; track $index) { <i [style.height.px]="h"></i> }
              </span><p class="qt">«&nbsp;Posez la situation dès le début.&nbsp;»</p></div>
            </article>
            <article class="ch" aria-labelledby="h-c5">
              <span class="num">V</span>
              <div><span class="lbl">Étape V</span><h3 id="h-c5">L’entretien</h3><p>Un vrai recruteur vous prépare, en visio, à l’entretien qui compte.</p></div>
              <div class="gl" aria-hidden="true"><div class="row" style="gap: 12px"><span class="av" style="width: 42px; height: 42px; font-size: 14px">AB</span>
                <div style="display: flex; flex-direction: column; gap: 2px"><b class="t14">Amira</b><span class="c11 c-sec">Ancienne responsable RH</span></div></div>
                <div class="row wrap" style="gap: 8px"><span class="tag">Simulation</span><span class="tag">75 min</span><span class="tag on">Jeudi, 18:00</span></div></div>
            </article>
          </div>
        </section>
       <section class="ctn prm" aria-labelledby="h-prm">
  <span class="lbl" id="h-prm">Trois promesses</span>

  <div class="prm-grid">
    <article class="prm-item">
      <span class="prm-num">I</span>
      <p>Rien<br />d’inventé.</p>
    </article>

    <article class="prm-item">
      <span class="prm-num">II</span>
      <p>Rien n’est envoyé<br />sans vous.</p>
    </article>

    <article class="prm-item">
      <span class="prm-num">III</span>
      <p>On lit vos mots.<br />Jamais vos émotions.</p>
    </article>
  </div>

  <p class="prm-link">
    <a class="c11s" routerLink="/confidentialite">
      Comment nous gérons vos données
    </a>
  </p>
</section>
        <section class="ctn" aria-label="Pour les coachs" style="padding-bottom: 110px">
          <div class="cb"><div style="display: flex; flex-direction: column; gap: 8px"><h3>Vous travaillez dans le recrutement&nbsp;?</h3>
            <p class="b14 c-sec" style="font-size: 17px; line-height: 26px">Aidez des candidats à réussir leurs entretiens. Devenez coach.</p></div>
            <a class="btn btn-primary btn-lg" routerLink="/devenir-coach">Devenir coach</a></div>
        </section>
      </main>
      <div class="dark">
        <section class="ctn epi" aria-labelledby="h-epi">
          <span class="eyb">À vous</span>
          <h2 id="h-epi">Tout commence ici.</h2>
          <p>Créer votre profil prend 15 minutes.</p>
          <a class="btn btn-accent btn-lg" routerLink="/inscription" style="margin-top: 12px">Commencer</a>
        </section>
        <footer class="ctn foot">
          <div style="display: flex; flex-direction: column; gap: 10px"><a class="brand" routerLink="/" style="display: inline-flex">nextrole<svg nrIcon="arrow-up-right"></svg></a>
            <span class="fn">Votre prochain poste. © 2026 nextrole</span></div>
          <div style="display: flex; flex-direction: column; gap: 14px; align-items: flex-end">
            <nav aria-label="Pied de page"><a routerLink="/" fragment="parcours">Le parcours</a><a routerLink="/devenir-coach">Pour les coachs</a><a routerLink="/a-propos">À propos</a><a routerLink="/confidentialite">Confidentialité</a><a routerLink="/connexion">Se connecter</a></nav>
            <span class="fn">Noms, offres et chiffres donnés à titre d’exemple.</span></div>
        </footer>
      </div>
    </div>
  `,
})
export class Landing {
  protected readonly wave1 = [8, 16, 24, 12, 20, 26, 10, 18, 6, 14];
  protected readonly wave2 = [10, 22, 34, 18, 28, 38, 14, 26, 8, 20, 32, 16, 24, 10, 30, 18];
}
