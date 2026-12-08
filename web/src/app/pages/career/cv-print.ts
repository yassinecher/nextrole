import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Icon } from '../../core/icons';
import { CvSheet } from './cv-sheet';
import { designOf } from './cv-templates';
import { CvView, Lang, pick } from './model';

/**
 * The CV alone on the page, to print or save as PDF with the browser (« Enregistrer au format
 * PDF »). The same sheet as the preview, so the PDF is the preview. Outside the shell: nothing
 * else prints. ?langue=fr|en, or ?candidature=<id> for the CV of one offer (S51), printed in its
 * own language.
 */
@Component({
  selector: 'nr-cv-print',
  imports: [CvSheet, Icon, RouterLink],
  template: `
    <div class="bar">
      <a class="btn btn-ghost btn-sm" [routerLink]="back"><svg nrIcon="arrow-left"></svg>Retour au CV</a>
      <span class="b13 c-sec">Dans la fenêtre d’impression, choisissez « Enregistrer au format PDF ».</span>
      <button class="btn btn-primary btn-sm" type="button" [disabled]="!cv()" (click)="print()"><svg nrIcon="download"></svg>Imprimer ou enregistrer en PDF</button>
    </div>
    @if (error()) {
      <div class="callout danger" role="alert" style="max-width: 794px; margin: 24px auto">{{ error() }}</div>
    } @else if (cv(); as c) {
      <div class="page"><nr-cv-sheet [tree]="c.tree" [lang]="lang" [photo]="photo()" /></div>
    } @else {
      <div class="loading sk"><span class="spin"></span>Chargement…</div>
    }
  `,
  styles: `
    :host { display: block; min-height: 100vh; background: #eef2ef; }
    .bar { position: sticky; top: 0; z-index: 2; display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;
      padding: 10px 18px; background: #fff; border-bottom: 1px solid #e2e8e3; }
    .page { width: 794px; margin: 24px auto 48px; }
    @media print {
      :host { background: #fff; }
      .bar { display: none; }
      .page { margin: 0; width: auto; }
    }
  `,
})
export class CvPrint {
  private readonly api = inject(Api);
  private readonly query = inject(ActivatedRoute).snapshot.queryParamMap;
  private readonly application = this.query.get('candidature');
  /** ?cv=<id>: one CV of « Mes CV »; without it, the primary CV. */
  private readonly cvId = this.query.get('cv');
  protected lang: Lang = this.query.get('langue') === 'en' ? 'en' : 'fr';
  protected readonly back = this.application ? `/app/candidatures/${this.application}/cv` : this.cvId ? `/app/cv/${this.cvId}` : '/app/profil/cv';
  protected readonly cv = signal<CvView | null>(null);
  protected readonly error = signal('');
  /** The photo, loaded only when the design shows it (lot CV-2). */
  protected readonly photo = signal<string | null>(null);

  constructor() {
    void this.load();
  }

  private async load(): Promise<void> {
    try {
      let cv: CvView;
      if (this.application) {
        const a = await this.api.get<{ cv: CvView['tree'] | null; cvLang: Lang | null; cvFromVersion: number | null }>(
          `/api/career/applications/${this.application}`);
        if (!a.cv) throw new Error('Ce CV n’existe pas encore : faites-le depuis la page de l’offre.');
        this.lang = a.cvLang ?? 'fr';
        cv = { tree: a.cv, version: a.cvFromVersion ?? 0 } as CvView;
      } else {
        cv = await this.api.get<CvView>(this.cvId ? `/api/career/cvs/${encodeURIComponent(this.cvId)}` : '/api/career/cv');
      }
      if (designOf(cv.tree.design).photo) {
        // Without the photo the CV still prints: the photo is optional.
        this.photo.set(await this.api.get<{ photo: string | null }>('/api/career/photo').then((r) => r.photo, () => null));
      }
      this.cv.set(cv);
      const name = pick(cv.tree.header.name, this.lang).trim() || 'CV';
      document.title = `${name} · CV ${this.lang.toUpperCase()}`;
      // The pages are cut once the fonts are there: print after that.
      await document.fonts?.ready;
      setTimeout(() => this.print(), 600);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected print(): void {
    window.print();
  }
}
