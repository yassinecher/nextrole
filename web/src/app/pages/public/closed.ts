import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

/** Lot B: the last page after « Fermer mon compte ». The session is already gone. */
@Component({
  selector: 'nr-closed',
  imports: [RouterLink],
  template: `
    <main class="main" style="min-height: 100vh; display: grid; place-items: center; padding: 24px">
      <section class="card" aria-labelledby="h-closed" style="max-width: 480px; display: flex; flex-direction: column; gap: 14px">
        <h1 class="d28" id="h-closed">Votre compte est fermé</h1>
        <p class="b13" style="margin: 0">Vos données sont effacées et votre session est fermée. Vos paiements restent dans nos comptes, sans votre nom ni votre e-mail.</p>
        <p class="b13" style="margin: 0">Merci d’avoir utilisé nextrole. Vous pouvez créer un nouveau compte quand vous voulez.</p>
        <div><a class="btn btn-primary" routerLink="/">Retour à l’accueil</a></div>
      </section>
    </main>
  `,
})
export class ClosedPage {}
