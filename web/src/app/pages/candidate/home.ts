import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Auth } from '../../core/auth';
import { Icon, IconName } from '../../core/icons';

interface Step { n: string; title: string; text: string; link: string; icon: IconName }

const STEPS: Step[] = [
  { n: 'I', title: 'Votre profil', text: 'Un court entretien, puis votre CV écrit avec vos mots.', link: '/app/premiers-pas', icon: 'user' },
  { n: 'II', title: 'Les offres', text: 'Les offres qui vous vont, et pourquoi.', link: '/app/offres', icon: 'search' },
  { n: 'III', title: 'La candidature', text: 'Un CV et une lettre pour chaque offre, envoyés par vous.', link: '/app/candidatures', icon: 'briefcase' },
  { n: 'IV', title: 'La salle d’entraînement', text: 'Les vraies questions de l’entretien, avec un avis sur vos réponses.', link: '/app/entrainement', icon: 'mic' },
  { n: 'V', title: 'L’entretien', text: 'Le jour venu, vous êtes prêt.', link: '/app/coachs', icon: 'star' },
];

/** S01, first version: the five steps. Filled with the profile, offers and applications in phases 4 and 5. */
@Component({
  selector: 'nr-candidate-home',
  imports: [RouterLink, Icon],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd">
          <h1 class="d28">Bonjour {{ firstName() }}</h1>
          <p class="b13 c-sec">Rien d’inventé. Rien n’est envoyé sans vous. On lit vos mots. Jamais vos émotions.</p>
        </div>
        <a class="btn btn-primary" routerLink="/app/premiers-pas">Commencer mon profil<svg nrIcon="arrow-right"></svg></a>
      </div>
      <div class="grid3">
        @for (s of steps; track s.n) {
          <a class="card" [routerLink]="s.link" style="text-decoration: none; color: inherit">
            <span class="row between"><span class="ov c-sec">Étape {{ s.n }}</span><svg [nrIcon]="s.icon" class="ic-18 c-brand"></svg></span>
            <b class="h16">{{ s.title }}</b>
            <span class="b13 c-sec">{{ s.text }}</span>
          </a>
        }
      </div>
    </main>
  `,
})
export class CandidateHome {
  private readonly auth = inject(Auth);
  protected readonly steps = STEPS;
  protected readonly firstName = computed(() => (this.auth.user()?.displayName ?? '').split(' ')[0]);
}
