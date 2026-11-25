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
  metrics: SpokenMetrics | null; takes: number;
}
export interface Session {
  id: string; source: 'general' | 'offer' | 'bank' | 'exercise'; title: string; offerId: string | null; exerciseId: string | null;
  language: 'fr' | 'en' | 'tn'; thinkSeconds: number; mode: 'text' | 'audio' | 'video'; status: 'open' | 'done';
  summary: {
    total: number; answered: number; score?: number; scores?: Partial<Record<Criterion, number>>;
    spoken?: { answers: number; wpm?: number; fillers: number; pauses: number; fillerWords: Record<string, number> };
  } | null;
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
export interface SpokenMetrics {
  seconds?: number; speechSeconds?: number; wpm?: number; pauses?: number; longestPause?: number;
  fillers?: Record<string, number>; light?: 'ok' | 'dark' | 'bright';
}

const fmtSeconds = (s?: number) => {
  if (s == null) return '—';
  const r = Math.round(s);
  return r < 60 ? `${r} s` : `${Math.floor(r / 60)} min ${String(r % 60).padStart(2, '0')} s`;
};

/** The figures of a spoken answer (S03): words and silences only, with one piece of advice. */
@Component({
  selector: 'nr-spoken',
  styleUrl: '../../../design/boards/S03-coach-session.css',
  template: `
    @if (metrics(); as m) {
      <div class="grid2" style="gap: 10px">
        <div class="mt"><span class="c11 c-sec">Durée</span><b>{{ time(m.seconds) }}</b>@if (m.speechSeconds) { <span class="c11 c-sec">dont {{ time(m.speechSeconds) }} de parole</span> }</div>
        <div class="mt"><span class="c11 c-sec">Débit</span><b [class.c-warn]="pace(m) !== 'ok'">{{ m.wpm ?? '—' }} mots/min</b><span class="c11 c-sec">repère : 110 à 170</span></div>
        <div class="mt"><span class="c11 c-sec">Mots de remplissage</span><b [class.c-warn]="fillers(m) >= 4">{{ fillers(m) }}</b><span class="c11 c-sec">{{ fillerText(m) || 'aucun' }}</span></div>
        <div class="mt"><span class="c11 c-sec">Silences de 3 s ou plus</span><b [class.c-warn]="(m.pauses ?? 0) >= 2">{{ m.pauses ?? 0 }}</b>@if (m.longestPause) { <span class="c11 c-sec">le plus long : {{ time(m.longestPause) }}</span> }</div>
      </div>
      @if (m.light && m.light !== 'ok') {
        <div class="callout warn" role="status">{{ m.light === 'dark' ? 'Image sombre : mettez une lumière devant vous, pas derrière.' : 'Image trop claire : évitez la fenêtre en face de la caméra.' }}</div>
      }
      @if (advice(m); as a) { <div class="callout warn" role="status">{{ a }}</div> }
    }
  `,
})
export class SpokenView {
  readonly metrics = input<SpokenMetrics | null>(null);
  protected readonly time = fmtSeconds;

  protected pace(m: SpokenMetrics): 'slow' | 'fast' | 'ok' {
    if (!m.wpm) return 'ok';
    return m.wpm < 110 ? 'slow' : m.wpm > 170 ? 'fast' : 'ok';
  }

  protected fillers(m: SpokenMetrics): number {
    return Object.values(m.fillers ?? {}).reduce((a, b) => a + b, 0);
  }

  protected fillerText(m: SpokenMetrics): string {
    return Object.entries(m.fillers ?? {}).map(([w, n]) => `« ${w} » ×${n}`).join(' · ');
  }

  protected advice(m: SpokenMetrics): string {
    if ((m.pauses ?? 0) >= 2) return 'Plusieurs longs silences : préparez deux ou trois exemples avant l’entretien pour les avoir en tête.';
    if (this.fillers(m) >= 4) return 'Beaucoup de mots de remplissage : à la place, faites une courte pause, elle passe mieux.';
    if (this.pace(m) === 'fast') return 'Un débit rapide : respirez entre deux idées, le recruteur aura le temps de suivre.';
    if (this.pace(m) === 'slow') return 'Un débit lent : allez droit au but, une idée par phrase.';
    return '';
  }
}

/** The transcript with its filler words marked (S03). */
@Component({
  selector: 'nr-transcript',
  template: `<p class="p13" style="background: #f3f5f3; border-radius: 10px; padding: 12px 14px; margin: 0; white-space: pre-wrap">@for (p of parts(); track $index) {@if (p.mark) {<mark>{{ p.text }}</mark>} @else {<span>{{ p.text }}</span>}}</p>`,
})
export class TranscriptView {
  readonly text = input('');
  readonly fillers = input<Record<string, number> | undefined>(undefined);

  protected parts(): { text: string; mark: boolean }[] {
    const words = Object.keys(this.fillers() ?? {}).filter(Boolean);
    if (!words.length) return [{ text: this.text(), mark: false }];
    const escaped = words.map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|');
    const re = new RegExp(`(?<![\\p{L}'’])(${escaped})(?![\\p{L}'’])`, 'giu');
    const out: { text: string; mark: boolean }[] = [];
    let last = 0;
    for (const m of this.text().matchAll(re)) {
      if (m.index! > last) out.push({ text: this.text().slice(last, m.index), mark: false });
      out.push({ text: m[0], mark: true });
      last = m.index! + m[0].length;
    }
    if (last < this.text().length) out.push({ text: this.text().slice(last), mark: false });
    return out;
  }
}
