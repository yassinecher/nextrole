import { Component, input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { Icon } from '../../core/icons';

export type Kind = 'intro' | 'motivation' | 'behavioral' | 'strength' | 'weakness' | 'technical' | 'project';
export type Criterion = 'answers' | 'structure' | 'examples';

export const KINDS: Kind[] = ['intro', 'behavioral', 'motivation', 'strength', 'weakness', 'technical', 'project'];
export const KIND_LABEL: Record<Kind, string> = {
  intro: 'Présentation',
  motivation: 'Motivation',
  behavioral: 'Situation vécue',
  strength: 'Point fort',
  weakness: 'Point faible',
  technical: 'Technique',
  project: 'Projet',
};
export const CRITERIA: Criterion[] = ['answers', 'structure', 'examples'];
export const CRITERION_LABEL: Record<Criterion, string> = {
  answers: 'Répond à la question',
  structure: 'Structure',
  examples: 'Exemples concrets',
};

export interface Feedback {
  answers: { score: number; comment: string };
  structure: { score: number; comment: string };
  examples: { score: number; comment: string };
  strengths: string[];
  improve: string[];
}
export interface Question {
  id: string; position: number; kind: Kind; text: string; expects: string | null; answer: string | null;
  answeredAt: string | null; feedback: Feedback | null; feedbackAt: string | null; feedbackError: string | null;
}
export interface Session {
  id: string; source: 'general' | 'offer' | 'bank' | 'exercise'; title: string; offerId: string | null; exerciseId: string | null;
  language: 'fr' | 'en'; thinkSeconds: number; mode: 'text' | 'audio' | 'video'; status: 'open' | 'done';
  summary: { total: number; answered: number; score?: number; scores?: Partial<Record<Criterion, number>> } | null;
  createdAt: string; finishedAt: string | null; questions: Question[];
}
export interface SessionItem {
  id: string; source: string; title: string; mode: string; status: string; createdAt: string; total: number; answered: number; score: number | null;
}

const decimal = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 1, maximumFractionDigits: 1 });
/** « 3,7 » */
export const score = (v: number | null | undefined) => (v == null ? '—' : decimal.format(v));
export const mean = (f: Feedback) => (f.answers.score + f.structure.score + f.examples.score) / 3;
export const MODE_LABEL: Record<string, string> = { text: 'Écrite', audio: 'Audio', video: 'Vidéo' };

/** The tabs of the « Coach » menu. */
@Component({
  selector: 'nr-practice-tabs',
  imports: [RouterLink, RouterLinkActive],
  template: `
    <nav class="tabs" aria-label="Coach">
      <a class="tab" routerLink="/app/entrainement" routerLinkActive="is-active" [routerLinkActiveOptions]="{ exact: true }" ariaCurrentWhenActive="page">Salle d’entraînement</a>
      <a class="tab" routerLink="/app/entrainement/progres" routerLinkActive="is-active" ariaCurrentWhenActive="page">Mes progrès</a>
      <a class="tab" routerLink="/app/entrainement/questions" routerLinkActive="is-active" ariaCurrentWhenActive="page">Mes questions</a>
      <a class="tab" routerLink="/app/coachs" routerLinkActive="is-active" ariaCurrentWhenActive="page">Coachs</a>
    </nav>
  `,
})
export class PracticeTabs {}

/** The three notes and the advice of one answer (S03, S15). */
@Component({
  selector: 'nr-feedback',
  imports: [Icon],
  styleUrl: '../../../design/boards/S03-coach-session.css',
  template: `
    @if (feedback(); as f) {
      <div class="grid3">
        @for (c of criteria; track c) {
          <div class="crit">
            <div class="row between"><span class="t13">{{ label[c] }}</span><b class="t13" [class.c-warn]="f[c].score <= 3">{{ f[c].score }}/5</b></div>
            <span class="prog" [class.warn]="f[c].score <= 3"><span [style.width.%]="f[c].score * 20"></span></span>
            <p class="c11 c-sec">{{ f[c].comment }}</p>
          </div>
        }
      </div>
      @if (f.strengths.length || f.improve.length) {
        <hr class="divider">
        <div class="grid2">
          <div class="col" style="gap: 6px"><b class="t13">Points forts</b>
            @for (s of f.strengths; track $index) { <span class="li"><svg nrIcon="check"></svg>{{ s }}</span> } @empty { <span class="c11 c-sec">—</span> }</div>
          <div class="col" style="gap: 6px"><b class="t13">À améliorer</b>
            @for (s of f.improve; track $index) { <span class="li"><svg nrIcon="arrow-right"></svg>{{ s }}</span> } @empty { <span class="c11 c-sec">—</span> }</div>
        </div>
      }
    }
  `,
})
export class FeedbackView {
  readonly feedback = input<Feedback | null>(null);
  protected readonly criteria = CRITERIA;
  protected readonly label = CRITERION_LABEL;
}