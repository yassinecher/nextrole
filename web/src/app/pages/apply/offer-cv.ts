import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { fmtDateTime, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { CvPreview } from '../career/cv-sheet';
import { ApplicationBase } from './base';
import { Detail } from './model';

/** S51: the CV of one offer, what changed from the candidate's CV and why. Nothing is invented. */
@Component({
  selector: 'nr-offer-cv',
  imports: [RouterLink, Icon, CvPreview],
  styleUrl: '../../../design/boards/S51-offer-cv.css',
  template: `
    <main class="main">
      @if (missing()) {
        <div class="card"><h1 class="h22">Candidature introuvable</h1>
          <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="arrow-left"></svg>Mes candidatures</a></div>
      } @else if (app(); as a) {
        <div class="crumb"><a [routerLink]="['/app/candidatures', a.id]"><svg nrIcon="arrow-left" class="ic-12"></svg> Candidature {{ a.title }}</a></div>
        <div class="ph">
          <div class="hd"><h1 class="d28">CV pour {{ a.title }}</h1>
            <p class="b13 c-sec">{{ where(a.company, a.city) }}</p></div>
          @if (a.cv) {
            <div class="row wrap" style="gap: 8px">
              <button class="btn btn-secondary" type="button" [disabled]="!!busy()" (click)="remake()">
                @if (busy() === 'cv') { <span class="spin"></span>Préparation… } @else { <svg nrIcon="refresh"></svg>Refaire le CV }</button>
              <a class="btn btn-primary" routerLink="/cv/imprimer" [queryParams]="{ candidature: a.id }" target="_blank" rel="noopener"><svg nrIcon="download"></svg>Ouvrir le PDF</a>
            </div>
          }
        </div>
        @if (!a.cv) {
          <div class="card"><p class="b13">Ce CV n’existe pas encore.</p>
            <a class="btn btn-primary" [routerLink]="['/app/candidatures', a.id]">Le faire depuis la page de l’offre<svg nrIcon="arrow-right"></svg></a></div>
        } @else {
          <div class="flow row wrap" style="gap: 10px; align-items: center">
            <div class="fs me"><span class="k c11">Votre CV</span><b>Version {{ a.cvFromVersion }}</b><span class="s c11">{{ a.cvStale ? 'Une version plus récente existe' : 'La dernière' }}</span></div>
            <span class="fa b14">+</span>
            <div class="fs"><span class="k c11">L’offre</span><b>{{ a.title }}</b><span class="s c11">{{ plural(a.skills.length, 'compétence demandée', 'compétences demandées') }}</span></div>
            <span class="fa b14">=</span>
            <div class="fs"><span class="k c11">Ce CV</span><b>Une page · {{ a.cvLang === 'en' ? 'English' : 'Français' }}</b><span class="s c11">Fait le {{ fmtDateTime(a.cvMadeAt) }}</span></div>
          </div>
          @if (a.cvStale) {
            <p class="callout warn" role="note"><svg nrIcon="info"></svg>Votre CV ou le texte de l’offre a changé depuis : refaites ce CV pour qu’il en tienne compte.</p>
          }
          <div class="cols" style="align-items: flex-start">
            <div class="mc pv" style="min-width: 0"><nr-cv-preview [tree]="a.cv" [lang]="a.cvLang ?? 'fr'" /></div>
            @if (a.cvPlan; as p) {
              <aside class="sc" style="display: flex; flex-direction: column; gap: 20px; min-width: 0">
                <section class="card" aria-labelledby="h-chg">
                  <h2 class="h16" id="h-chg">Adapté pour cette offre</h2>
                  @if (p.by === 'rules') { <p class="c11 c-sec">Fait avec des règles simples, sans l’IA.</p> }
                  @for (c of p.changes; track $index) {
                    <div class="chg"><span class="n">{{ $index + 1 }}</span><div><b class="t13">{{ c.label }}</b><span class="c11 c-sec">{{ c.value }}</span></div></div>
                  } @empty {
                    <p class="b13 c-sec">Votre CV convenait déjà : rien n’a été déplacé.</p>
                  }
                  @for (n of p.notes; track n) { <p class="c11 c-sec">{{ n }}</p> }
                </section>
                <section class="card" aria-labelledby="h-req">
                  <h2 class="h16" id="h-req">Ce que l’offre demande · {{ okCount(a) }} sur {{ p.skills.length }}</h2>
                  <div class="req">
                    @for (s of p.skills; track s.name) {
                      <div class="rq" [class.no]="!s.ok"><svg [nrIcon]="s.ok ? 'check' : 'x'" class="ic-12"></svg>
                        <span class="b13">{{ s.name }}</span>@if (!s.ok) { <span class="c11 c-sec"> · n’est pas sur votre CV : il n’a pas été ajouté.</span> }</div>
                    }
                  </div>
                  @if (gapsBeyond(a).length) {
                    <p class="c11"><b>Autres attentes de l’offre :</b> {{ gapsBeyond(a).join(' · ') }}</p>
                  }
                  <p class="c11 c-sec">N’ajoutez une compétence que si vous l’avez vraiment : dans <a routerLink="/app/profil/cv">Mon CV</a>, puis refaites ce CV. Sinon, préparez-vous à en parler en entretien.</p>
                </section>
              </aside>
            }
          </div>
        }
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class OfferCvPage extends ApplicationBase {
  protected readonly plural = plural;
  protected readonly fmtDateTime = fmtDateTime;

  protected okCount(a: Detail): number {
    return a.cvPlan?.skills.filter((s) => s.ok).length ?? 0;
  }

  protected gapsBeyond(a: Detail): string[] {
    const asked = new Set((a.cvPlan?.skills ?? []).map((s) => s.name.toLowerCase()));
    return (a.cvPlan?.gaps ?? []).filter((g) => !asked.has(g.toLowerCase()));
  }

  protected remake(): void {
    const lang = this.app()?.cvLang ?? 'offer';
    void this.run('cv', () => this.api.post<Detail>(this.url('/cv'), { lang }), 'CV refait');
  }
}
