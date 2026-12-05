import { Component, inject, output, signal } from '@angular/core';
import { Router } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { CvView } from './model';

/**
 * After a CV import (lot CV-4): offers to make a CV from the updated profile and to review it.
 * The new CV is one more CV in « Mes CV »; nothing else changes.
 */
@Component({
  selector: 'nr-review-offer',
  imports: [Icon],
  template: `
    <div class="callout brand"><svg nrIcon="sparkle"></svg>
      <span class="grow">Votre CV importé peut être relu : créez un CV depuis votre profil, puis recevez des corrections à valider.</span>
      <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="go()">
        @if (busy()) { <span class="spin"></span>Création… } @else { Créer et relire }</button>
      <button class="btn btn-ghost btn-sm" type="button" (click)="closed.emit()">Plus tard</button>
    </div>
  `,
})
export class ReviewOffer {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toaster);
  protected readonly busy = signal(false);
  readonly closed = output<void>();

  protected async go(): Promise<void> {
    this.busy.set(true);
    try {
      const cv = await this.api.post<CvView>('/api/career/cvs', { from: 'profile', name: 'CV importé' });
      if (cv.aiError) this.toast.ok(cv.aiError);
      await this.router.navigate(['/app/cv', cv.id, 'revue'], { queryParams: { lancer: 1 } });
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
