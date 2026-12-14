import { Component, computed, input, output } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Icon } from '../../core/icons';

/**
 * « Vous avez trouvé une adresse ? »: nextrole never searches Google itself. The person opens the search in their own browser,
 * and gives the address they read there. It serves their application only.
 */
@Component({
  selector: 'nr-own-address',
  imports: [FormsModule, Icon],
  styles: `
    :host { display: block; min-width: 0; }
    form { display: flex; flex-direction: column; gap: 10px; padding: 12px; border-radius: var(--r-md); background: var(--bg-subtle); }
    .in { display: flex; flex-wrap: wrap; gap: 8px; align-items: flex-end; }
    .in .field { flex: 1 1 200px; min-width: 0; }
  `,
  template: `
    <form (ngSubmit)="send()">
      <p class="b13" style="margin: 0">L’adresse est parfois visible sur Google. <a [href]="google()" target="_blank" rel="noopener noreferrer">Chercher « {{ words() }} »<svg nrIcon="external" class="ic-12" style="margin-inline-start: 4px"></svg></a></p>
      <div class="in">
        <label class="field"><span class="lbl">Adresse que vous avez trouvée</span>
          <span class="input"><input type="email" name="address" [(ngModel)]="email" maxlength="254" placeholder="recrutement@entreprise.tn" autocomplete="off" [readonly]="busy()" /></span></label>
        <button class="btn btn-secondary" type="submit" [disabled]="busy() || blocked() || !ok(email)">@if (busy()) { <span class="spin"></span>Préparation… } @else { <svg nrIcon="mail"></svg>{{ label() }} }</button>
      </div>
    </form>
  `,
})
export class OwnAddress {
  readonly company = input.required<string>();
  readonly label = input('Préparer l’e-mail');
  readonly working = input(false);
  readonly blocked = input(false);
  readonly use = output<string>();

  protected email = '';
  protected readonly busy = computed(() => this.working());
  protected readonly words = computed(() => `${this.company()} RH mail`);
  protected readonly google = computed(() => 'https://www.google.com/search?q=' + encodeURIComponent(`"${this.company()}" (RH OR recrutement OR careers) mail`));

  protected ok(v: string): boolean {
    return /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(v.trim());
  }

  protected send(): void {
    if (this.ok(this.email)) this.use.emit(this.email.trim());
  }
}
