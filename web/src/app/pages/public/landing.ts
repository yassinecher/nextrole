import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Icon } from '../../core/icons';
import { Reveal } from '../../core/reveal';

/**
 * S38 Accueil public. Every picture is a real screen of the app, taken with a test profile
 * (scripts/landing-media.mjs), and the demo video is a real walk through it: no invented figure,
 * company or testimonial.
 */
@Component({
  selector: 'nr-landing',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, Icon, Reveal],
  styleUrl: '../../../design/boards/S38-landing.css',
  styles: `
    .hero-shot { margin: 0; min-width: 0; height: auto; display: flex; flex-direction: column; gap: 10px }
    .hero-shot .frame { position: relative; transform: perspective(1400px) rotateY(-8deg) rotateX(3deg); transform-origin: left center;
      transition: transform .6s cubic-bezier(.2, .7, .2, 1) }
    :host-context([dir=rtl]) .hero-shot .frame { transform: perspective(1400px) rotateY(8deg) rotateX(3deg); transform-origin: right center }
    .hero-shot:hover .frame { transform: none }
    .hero-shot figcaption { color: #9fb6ab; font: 400 12px/16px var(--font); text-align: end }
    .frame { border-radius: 14px; overflow: hidden; background: #0f241f; border: 1px solid rgba(255, 255, 255, .12);
      box-shadow: 0 30px 80px rgba(0, 0, 0, .35) }
    .frame .bar { display: flex; gap: 6px; padding: 9px 12px; background: #183630 }
    .frame .bar i { width: 9px; height: 9px; border-radius: 50%; background: rgba(255, 255, 255, .25) }
    .frame img, .frame video { display: block; width: 100%; height: auto; background: #f4f6f4 }
    .shot { margin: 0; min-width: 0; max-width: 100%; border-radius: 14px; overflow: hidden; border: 1px solid #e2e8e3; box-shadow: 0 18px 40px rgba(18, 43, 38, .1);
      transition: transform .35s ease, box-shadow .35s ease }
    .shot:hover { transform: translateY(-4px); box-shadow: 0 26px 50px rgba(18, 43, 38, .16) }
    .shot img { display: block; width: 100%; height: auto }
    .coachs { align-items: flex-start }
    .coachs .ic { display: grid; place-items: center; width: 40px; height: 40px; border-radius: 10px; background: #eef6d9; color: #173a2c }
    .coachs p { margin: 0; font: 400 15px/23px var(--font); color: #3d4a44 }
    .demo { display: flex; flex-direction: column; gap: 18px; padding-block: 40px 90px }
    .demo h2 { margin: 0 }
    .demo .frame { max-width: min(1040px, 125vh); width: 100% }
    .vseg { display: inline-flex; flex-wrap: wrap; gap: 6px; padding: 4px; border-radius: 12px; background: #eef2ee; align-self: flex-start; max-width: 100% }
    .vseg button { display: flex; flex-direction: column; align-items: flex-start; gap: 1px; padding: 8px 14px; border: 0; border-radius: 9px;
      background: transparent; color: #173a2c; font: 600 14px/20px var(--font); cursor: pointer; transition: background .2s ease }
    .vseg button span { font: 400 12px/16px var(--font); color: #5b6b63 }
    .vseg button[aria-selected=true] { background: #fff; box-shadow: 0 2px 8px rgba(18, 43, 38, .12) }
    .vseg button:focus-visible { outline: 2px solid #173a2c; outline-offset: 2px }
    .steps-txt { max-width: 1040px }
    .steps-txt summary { cursor: pointer }
    .steps-txt ol { margin: 8px 0 0; padding-inline-start: 20px; display: flex; flex-direction: column; gap: 4px }
    @media (max-width: 900px) {
      .hero-shot .frame { transform: none }
      .lp .lhero { grid-template-columns: 1fr; gap: 40px; padding: 48px 20px 72px }
      .lp .ch { grid-template-columns: 56px minmax(0, 1fr); gap: 16px 20px; padding: 32px 0 }
      .lp .ch .num { font-size: 52px }
      .lp .ch > .shot, .lp .ch > .gl { grid-column: 1 / -1 }
      .lp .ctn { padding-inline: 20px }
      .lp .hdr nav { display: none }
    }
    @media (prefers-reduced-motion: reduce) { .hero-shot .frame, .shot { transition: none } .shot:hover { transform: none } }
  `,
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
              <a class="down" routerLink="/" fragment="demo">Voir la démo<svg nrIcon="play" class="ic-14"></svg></a>
              <a class="down" routerLink="/" fragment="parcours">Voir les étapes<svg nrIcon="chevron-down" class="ic-14"></svg></a>
            </div>
          </div>
          <figure class="stage hero-shot">
            <span class="glow" aria-hidden="true"></span>
            <div class="frame"><span class="bar" aria-hidden="true"><i></i><i></i><i></i></span>
              <img src="/landing/dashboard.webp" width="1440" height="900" alt="L’accueil de l’espace candidat : la prochaine action, les offres classées pour le CV et le suivi des candidatures." fetchpriority="high"></div>
            <figcaption>L’espace candidat, tel qu’il est aujourd’hui.</figcaption>
          </figure>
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
              <figure class="shot" nrReveal><img src="/landing/cv.webp" width="1440" height="900" loading="lazy" alt="Le CV écrit à partir du profil, à côté de son aperçu."></figure>
            </article>
            <article class="ch" aria-labelledby="h-c2">
              <span class="num">II</span>
              <div><span class="lbl">Étape II</span><h3 id="h-c2">Les offres</h3><p>Nous cherchons pour vous. Même les offres qu’on ne voit pas ailleurs.</p></div>
              <figure class="shot" nrReveal><img src="/landing/offres.webp" width="1440" height="900" loading="lazy" alt="Les offres trouvées par la recherche, classées selon le CV."></figure>
            </article>
            <article class="ch" aria-labelledby="h-c3">
              <span class="num">III</span>
              <div><span class="lbl">Étape III</span><h3 id="h-c3">La candidature</h3><p>Un CV et une lettre pour chaque offre. Vous suivez tout au même endroit.</p></div>
              <figure class="shot" nrReveal><img src="/landing/candidatures.webp" width="1440" height="900" loading="lazy" alt="Le tableau des candidatures : à envoyer, envoyées, entretiens."></figure>
            </article>
            <article class="ch" aria-labelledby="h-c4">
              <span class="num">IV</span>
              <div><span class="lbl">Étape IV</span><h3 id="h-c4">La salle d’entraînement</h3><p>Entraînez-vous comme en vrai. Prenez les bons réflexes, corrigez vos erreurs.</p></div>
              <figure class="shot" nrReveal><img src="/landing/entrainement.webp" width="1440" height="900" loading="lazy" alt="La salle d’entraînement : appel vocal, écrit ou vidéo, en français, en anglais ou en arabe."></figure>
            </article>
            <article class="ch" aria-labelledby="h-c5">
              <span class="num">V</span>
              <div><span class="lbl">Étape V</span><h3 id="h-c5">L’entretien</h3><p>Un vrai recruteur vous prépare, en visio, à l’entretien qui compte.</p></div>
              <div class="gl coachs" nrReveal>
                <span class="ic"><svg nrIcon="users"></svg></span>
                <p>Des coachs du recrutement, vérifiés par notre équipe. Vous choisissez le vôtre, le jour et l’heure.</p>
                <a class="t13" routerLink="/devenir-coach">Vous êtes du métier ? Devenez coach</a>
              </div>
            </article>
          </div>
        </section>
        <section class="ctn demo" id="demo" aria-labelledby="h-demo" nrReveal>
          <span class="lbl">Démo</span>
          <h2 id="h-demo">Voyez nextrole <span class="srf">en action.</span></h2>
          <div class="vseg" role="tablist" aria-label="Choisir la vidéo">
            <button type="button" role="tab" id="t-story" aria-controls="p-video" [attr.aria-selected]="video() === 'story'" (click)="video.set('story')">L’histoire d’Amine <span>1 min 45 · avec son</span></button>
            <button type="button" role="tab" id="t-app" aria-controls="p-video" [attr.aria-selected]="video() === 'app'" (click)="video.set('app')">Dans l’application <span>moins d’1 min · sans son</span></button>
          </div>
          <div class="frame" id="p-video" role="tabpanel" [attr.aria-labelledby]="video() === 'story' ? 't-story' : 't-app'">
            @if (video() === 'story') {
              <video controls playsinline preload="none" poster="/landing/amine-poster.webp" width="1280" height="720"
                aria-describedby="demo-note"><source src="/landing/amine.mp4" type="video/mp4">
                Votre navigateur ne lit pas cette vidéo.</video>
            } @else {
              <video controls muted playsinline preload="none" poster="/landing/demo-poster.webp" width="1280" height="800"
                aria-describedby="demo-note"><source src="/landing/demo.webm" type="video/webm">
                Votre navigateur ne lit pas cette vidéo.</video>
            }
          </div>
          @if (video() === 'story') {
            <p class="c11 c-sec" id="demo-note">Amine est un personnage inventé. Les écrans sont ceux de l’application, avec un profil de test.</p>
            <details class="steps-txt"><summary class="t13">Ce que montre la vidéo</summary>
              <ol class="b13 c-sec">
                <li>Amine envoie beaucoup de candidatures et reçoit peu de réponses.</li>
                <li>Il trouve les offres de plusieurs sites au même endroit.</li>
                <li>Il prépare un CV et une lettre pour une offre, puis suit sa candidature.</li>
                <li>Il s’entraîne à l’oral dans la salle d’entraînement et reçoit son rapport.</li>
                <li>Il réserve une séance avec une coach, puis passe son entretien.</li>
              </ol>
            </details>
          } @else {
            <p class="c11 c-sec" id="demo-note">Sans son. L’accueil, les offres, le CV, les candidatures et la salle d’entraînement, avec un profil de test.</p>
          }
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
          <p>Gratuit. Votre profil prend une quinzaine de minutes.</p>
          <a class="btn btn-accent btn-lg" routerLink="/inscription" style="margin-top: 12px">Commencer</a>
        </section>
        <footer class="ctn foot">
          <div style="display: flex; flex-direction: column; gap: 10px"><a class="brand" routerLink="/" style="display: inline-flex">nextrole<svg nrIcon="arrow-up-right"></svg></a>
            <span class="fn">Votre prochain poste. © 2026 nextrole</span></div>
          <div style="display: flex; flex-direction: column; gap: 14px; align-items: flex-end">
            <nav aria-label="Pied de page"><a routerLink="/" fragment="parcours">Le parcours</a><a routerLink="/devenir-coach">Pour les coachs</a><a routerLink="/a-propos">À propos</a><a routerLink="/confidentialite">Confidentialité</a><a routerLink="/aide">Aide</a><a routerLink="/connexion">Se connecter</a></nav>
            <span class="fn">Images : l’application réelle, avec un profil de test.</span></div>
        </footer>
      </div>
    </div>
  `,
})
export class Landing {
  /** The demo shown: Amine's story (with sound) or the silent walk through the app. */
  protected readonly video = signal<'story' | 'app'>('story');
}
