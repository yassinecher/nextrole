import { Component, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';

/** « Trouver une entreprise »: by its name, with or without an offer in nextrole. Its public site is read, then its page opens. */
@Component({
  selector: 'nr-company-look',
  imports: [FormsModule, Icon],
  styles: `
    :host { display: block; min-width: 0; }
    form { display: flex; flex-wrap: wrap; gap: 10px; align-items: flex-end; }
    .field { flex: 1 1 260px; min-width: 0; }
  `,
  template: `
    <section class="card" [attr.aria-label]="heading()">
      <div><h2 class="h16">{{ heading() }}</h2>
        <p class="b13 c-sec" style="margin: 2px 0 0">Écrivez son nom. Si les sites d’emploi n’ont pas ses offres, nous les cherchons sur son propre site, avec l’adresse qui reçoit les candidatures.</p></div>
      <form (ngSubmit)="look()">
        <label class="field"><span class="lbl">Nom de l’entreprise</span>
          <span class="input"><input type="text" name="company" [(ngModel)]="name" maxlength="120" placeholder="Vermeg" autocomplete="off" [readonly]="busy()" /></span></label>
        <button class="btn btn-secondary" type="submit" [disabled]="busy() || name.trim().length < 2">@if (busy()) { <span class="spin"></span>Nous cherchons… } @else { <svg nrIcon="search"></svg>Chercher }</button>
      </form>
      @if (error()) { <p class="callout warn" style="margin: 0" role="alert"><svg nrIcon="info"></svg><span>{{ error() }}</span></p> }
    </section>
  `,
})
export class CompanyLook {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);

  readonly heading = input('Ajouter une entreprise');
  protected name = '';
  protected readonly busy = signal(false);
  protected readonly error = signal('');

  protected async look(): Promise<void> {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const c = await this.api.post<{ slug: string; looked?: { found: number; added: number } | null }>('/api/career/companies/look', { name: this.name.trim() });
      if (c.looked) this.toast.ok(c.looked.found ? `${c.looked.found} offre${c.looked.found > 1 ? 's' : ''} trouvée${c.looked.found > 1 ? 's' : ''} sur son site` : 'Aucune offre publiée sur son site pour l’instant.');
      void this.router.navigate(['/app/entreprises', c.slug]);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
