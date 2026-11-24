import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Holds the place of a page while it is being built, so every link of the menus leads somewhere. */
@Component({
  selector: 'nr-soon',
  imports: [RouterLink],
  template: `
    <main class="main">
      <div class="empty card">
        <h1 class="h22">Cette page arrive bientôt</h1>
        <p class="b13 c-sec">Elle est en cours de construction.</p>
        <a class="btn btn-secondary" routerLink="/">Retour à l’accueil</a>
      </div>
    </main>
  `,
})
export class Soon {}

/** Unknown address. */
@Component({
  selector: 'nr-not-found',
  imports: [RouterLink],
  template: `
    <main class="main" style="min-height: 100vh; display: grid; place-items: center">
      <div class="empty card">
        <h1 class="h22">Page introuvable</h1>
        <p class="b13 c-sec">L’adresse est peut-être mal écrite, ou la page a été déplacée.</p>
        <a class="btn btn-primary" routerLink="/">Retour à l’accueil</a>
      </div>
    </main>
  `,
})
export class NotFound {}
