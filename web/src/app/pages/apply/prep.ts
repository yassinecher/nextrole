import { Component, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { ApiError, messageOf } from '../../core/api';
import { fmtDateTime } from '../../core/format';
import { Icon } from '../../core/icons';
import { ApplicationBase } from './base';
import { Detail, NEED_LABEL, Need, QUESTION_LABEL, scored } from './model';

/** S32: what the offer asks for, the candidate's examples, likely questions, and a training session on the offer. */
@Component({
  selector: 'nr-interview-prep',
  imports: [RouterLink, Icon],
  styleUrl: '../../../design/boards/S32-interview-prep.css',
  template: `
    <main class="main">
      @if (missing()) {
        <div class="card"><h1 class="h22">Candidature introuvable</h1>
          <a class="btn btn-secondary" routerLink="/app/candidatures"><svg nrIcon="arrow-left"></svg>Mes candidatures</a></div>
      } @else if (app(); as a) {
        <div class="crumb"><a [routerLink]="['/app/candidatures', a.id]"><svg nrIcon="arrow-left" class="ic-12"></svg> Candidature {{ a.title }}</a></div>
        <div class="ph">
          <div class="hd"><h1 class="d28">Préparer l’entretien</h1>
            <p class="b13 c-sec">{{ a.title }}{{ a.company ? ' · ' + a.company : '' }}</p></div>
          <div class="row wrap" style="gap: 8px">
            <button class="btn btn-secondary" type="button" [disabled]="!!busy() || a.cvVersion === null" (click)="prepare()">
              @if (busy() === 'prep') { <span class="spin"></span>Préparation… } @else { <svg nrIcon="sparkle"></svg>{{ a.prep ? 'Refaire la préparation' : 'Préparer avec l’IA' }} }</button>
            <button class="btn btn-primary" type="button" [disabled]="!!busy()" (click)="train()">
              @if (busy() === 'train') { <span class="spin"></span>Création… } @else { <svg nrIcon="mic"></svg>S’entraîner sur cette offre }</button>
          </div>
        </div>

        <div class="grid4">
          <div class="metric"><span class="c11 c-sec">Entretien</span>
            <b class="h16" style="font-size: 16px">{{ a.nextKind === 'interview' && a.nextAt ? fmtDateTime(a.nextAt) : 'Date à préciser' }}</b>
            <span class="c11 c-sec">Notez-la dans le suivi de l’offre</span></div>
          <div class="metric"><span class="c11 c-sec">Correspondance</span><b class="d28">{{ scored(a.match) ? a.match.score + ' %' : '–' }}</b><span class="c11 c-sec">Entre l’offre et votre CV</span></div>
          <div class="metric"><span class="c11 c-sec">Exigences avec un exemple</span><b class="d28">{{ withExample(a) }} / {{ a.prep?.needs?.length ?? 0 }}</b><span class="c11 c-sec">Tirés de votre CV</span></div>
          <div class="metric"><span class="c11 c-sec">Questions probables</span><b class="d28">{{ a.prep?.questions?.length ?? 0 }}</b><span class="c11 c-sec">À travailler à voix haute</span></div>
        </div>

        @if (a.cvVersion === null) {
          <p class="callout warn" role="note">Créez d’abord votre CV dans <a routerLink="/app/profil/cv">Profil et CV</a> : les exemples viennent de lui.</p>
        }
        @if (a.prep; as p) {
          <section class="card" aria-labelledby="h-needs">
            <h2 class="h16" id="h-needs">Ce que l’offre demande, et vos exemples</h2>
            <div class="tbl-box">
              <table class="tbl">
                <thead><tr><th>Exigence</th><th>Votre exemple</th><th>État</th></tr></thead>
                <tbody>
                  @for (n of p.needs; track $index) {
                    <tr><td class="wr"><b>{{ n.need }}</b></td>
                      <td class="wr">{{ n.example || 'Aucun exemple dans votre CV' }}</td>
                      <td><span class="badge" [class.bd-s]="n.state === 'ready'" [class.bd-w]="n.state === 'defend'" [class.bd-n]="n.state === 'prepare' || n.state === 'explain'">{{ label(n) }}</span></td></tr>
                  }
                </tbody>
              </table>
            </div>
            <p class="c11 c-sec">« À défendre » : l’offre le demande et votre CV ne le montre pas. Préparez une réponse honnête : ce que vous savez déjà, comment vous apprenez vite.</p>
          </section>

          <section class="card" aria-labelledby="h-q">
            <h2 class="h16" id="h-q">Questions probables</h2>
            <p class="b13 c-sec">Personne ne connaît les questions du recruteur à l’avance. Celles-ci viennent de l’offre et de votre CV.</p>
            @for (q of p.questions; track $index) {
              <div class="q"><span class="badge bd-n">{{ QUESTION_LABEL[q.kind] ?? q.kind }}</span>
                <b class="t14">{{ q.text }}</b>@if (q.why) { <span class="hint c11 c-sec">{{ q.why }}</span> }</div>
            }
          </section>

          @if (p.ask.length) {
            <section class="card" aria-labelledby="h-ask">
              <h2 class="h16" id="h-ask">Vos questions au recruteur</h2>
              @for (q of p.ask; track $index) { <p class="ask b13"><span class="n">{{ $index + 1 }}</span>{{ q }}</p> }
            </section>
          }
          <p class="c11 c-sec">Préparé le {{ fmtDateTime(a.prepMadeAt) }}.</p>
        } @else {
          <section class="card">
            <p class="b13">Pas encore de préparation pour cette offre. L’IA lit l’offre et votre CV, sans votre nom, et propose les exigences, vos exemples et des questions probables.</p>
          </section>
        }

        <section class="hero" aria-labelledby="h-day">
          <h2 class="h16" id="h-day">Le jour J</h2>
          <p class="hrow b13"><svg nrIcon="check" class="ic-12"></svg>Relisez l’offre et votre CV pour cette offre.</p>
          <p class="hrow b13"><svg nrIcon="check" class="ic-12"></svg>Pour chaque exemple : la situation, ce que vous avez fait, le résultat.</p>
          <p class="hrow b13"><svg nrIcon="check" class="ic-12"></svg>Arrivez dix minutes en avance, ou testez le lien de la visioconférence la veille.</p>
        </section>
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class InterviewPrep extends ApplicationBase {
  protected readonly scored = scored;
  private readonly router = inject(Router);
  protected readonly fmtDateTime = fmtDateTime;
  protected readonly QUESTION_LABEL = QUESTION_LABEL;

  protected label(n: Need): string {
    return NEED_LABEL[n.state];
  }

  protected withExample(a: Detail): number {
    return a.prep?.needs.filter((n) => n.example).length ?? 0;
  }

  protected prepare(): void {
    void this.run('prep', () => this.api.post<Detail>(this.url('/prep'), {}), 'Préparation prête');
  }

  protected async train(): Promise<void> {
    this.busy.set('train');
    try {
      const s = await this.api.post<{ id: string }>('/api/coach/practice/sessions', { source: 'offer', offerId: this.id, count: 6, language: this.app()?.language ?? 'fr' });
      void this.router.navigate(['/app/entrainement/seances', s.id]);
    } catch (e) {
      if (e instanceof ApiError && e.code === 'pass_required') {
        this.toast.error(messageOf(e));
        void this.router.navigate(['/app/pass']);
      } else {
        this.toast.error(messageOf(e));
      }
    } finally {
      this.busy.set('');
    }
  }
}
