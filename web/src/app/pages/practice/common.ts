import { Component, input } from '@angular/core';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { Icon } from '../../core/icons';

export type Kind = 'intro' | 'motivation' | 'behavioral' | 'situational' | 'strength' | 'weakness' | 'technical' | 'project';
export type Criterion = 'answers' | 'structure' | 'examples';

export const KINDS: Kind[] = ['intro', 'behavioral', 'situational', 'motivation', 'strength', 'weakness', 'technical', 'project'];
export const KIND_LABEL: Record<Kind, string> = {
  intro: 'Présentation',
  motivation: 'Motivation',
  behavioral: 'Situation vécue',
  situational: 'Mise en situation',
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
  verdict?: string;
  strengths: string[];
  improve: string[];
  /** The answer, corrected, with [à compléter : …] where a fact is missing. */
  better?: string;
  /** Another good answer to the same question. */
  other?: string;
}
export interface Question {
  id: string; position: number; kind: Kind; text: string; expects: string | null; answer: string | null;
  answeredAt: string | null; feedback: Feedback | null; feedbackAt: string | null; feedbackError: string | null;
  metrics: SpokenMetrics | null; takes: number;
}
/** fr, en, it, es, de, ar (standard Arabic, fusha) or tn (Tunisian Derja, in Arabic letters). */
export type SessionLang = 'fr' | 'en' | 'it' | 'es' | 'de' | 'ar' | 'tn';
/** guided: hints and a feedback after each answer; real: no hint, everything in the report at the end. */
export type Style = 'guided' | 'real';
export const STYLE_LABEL: Record<Style, string> = { guided: 'Guidé', real: 'Entretien réel' };
/** « en italien »: the interview's language, as the pages say it. */
export const LANG_IN: Record<SessionLang, string> = {
  fr: 'en français', en: 'en anglais', it: 'en italien', es: 'en espagnol', de: 'en allemand', ar: 'en arabe standard', tn: 'en derja',
};
/** The detailed report at the end of a session, in the interview's language. */
export interface Report { verdict: string; strengths: string[]; improve: string[]; recruiter: string; next: string[] }

export interface Session {
  id: string; source: 'general' | 'offer' | 'bank' | 'exercise'; title: string; offerId: string | null; exerciseId: string | null;
  language: SessionLang; thinkSeconds: number; mode: 'text' | 'audio' | 'video'; status: 'open' | 'done';
  summary: {
    total: number; answered: number; score?: number; scores?: Partial<Record<Criterion, number>>;
    spoken?: {
      answers: number; wpm?: number; fillers: number; pauses: number; fillerWords: Record<string, number>;
      /** A call: how long the candidate spoke, how long the AI did, and how long it took to answer. */
      seconds?: number; aiSeconds?: number; aiDelay?: number;
    };
    report?: Report;
  } | null;
  createdAt: string; finishedAt: string | null; planned: number; questions: Question[];
  /** Absent on sessions read before phase 4: guided. */
  style?: Style;
}
export interface SessionItem {
  id: string; source: string; title: string; mode: string; status: string; createdAt: string; total: number; answered: number; score: number | null;
  style?: Style; language?: SessionLang;
}

const decimal = new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 1, maximumFractionDigits: 1 });
/** « 3,7 » */
export const score = (v: number | null | undefined) => (v == null ? '—' : decimal.format(v));
export const mean = (f: Feedback) => (f.answers.score + f.structure.score + f.examples.score) / 3;
export const MODE_LABEL: Record<string, string> = { text: 'Écrite', audio: 'Audio', video: 'Vidéo' };

/** The tabs of the « Entraînement » menu. */
@Component({
  selector: 'nr-practice-tabs',
  imports: [RouterLink, RouterLinkActive],
  template: `
    <nav class="tabs" aria-label="Entraînement">
      <a class="tab" routerLink="/app/entrainement" routerLinkActive="is-active" [routerLinkActiveOptions]="{ exact: true }" ariaCurrentWhenActive="page">Salle d’entraînement</a>
      <a class="tab" routerLink="/app/entrainement/progres" routerLinkActive="is-active" ariaCurrentWhenActive="page">Mes progrès</a>
      <a class="tab" routerLink="/app/entrainement/questions" routerLinkActive="is-active" ariaCurrentWhenActive="page">Mes questions</a>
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
      @if (f.verdict) { <p class="fb-verdict">{{ f.verdict }}</p> }
      @if (f.better || f.other) {
        <div class="fb-answers">
          @if (f.better) {
            <section><b class="t13"><svg nrIcon="check"></svg>{{ f.answers.score > 2 ? 'Votre réponse corrigée' : 'Une bonne réponse' }}</b>
              <p class="p13">@for (t of parts(f.better); track $index) {@if (t[0] === '[') {<mark>{{ t }}</mark>} @else {<span>{{ t }}</span>}}</p></section>
          }
          @if (f.other) {
            <section><b class="t13"><svg nrIcon="sparkle"></svg>Une autre réponse possible</b>
              <p class="p13">@for (t of parts(f.other); track $index) {@if (t[0] === '[') {<mark>{{ t }}</mark>} @else {<span>{{ t }}</span>}}</p></section>
          }
        </div>
        @if (f.better?.includes('[') || f.other?.includes('[')) {
          <span class="c11 c-sec">Remplacez chaque [à compléter] par un fait vrai de votre parcours.</span>
        }
      }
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
            @for (s of f.strengths; track $index) { <span class="li" dir="auto"><svg nrIcon="check"></svg>{{ s }}</span> } @empty { <span class="c11 c-sec">—</span> }</div>
          <div class="col" style="gap: 6px"><b class="t13">À faire la prochaine fois</b>
            @for (s of f.improve; track $index) { <span class="li" dir="auto"><svg nrIcon="arrow-right"></svg>{{ s }}</span> } @empty { <span class="c11 c-sec">—</span> }</div>
        </div>
      }
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 14px; min-width: 0; }
    .fb-verdict { margin: 0; padding: 10px 14px; border-radius: 10px; background: var(--bg-brand-soft); color: var(--text-primary);
      font-size: 14px; font-weight: 600; line-height: 1.45; }
    .fb-answers { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 1fr)); gap: 12px; }
    .fb-answers section { border: 1px solid var(--border-default); border-radius: var(--r-md); padding: 14px 16px; display: flex; flex-direction: column; gap: 8px; }
    .fb-answers b { display: flex; align-items: center; gap: 8px; }
    .fb-answers svg { width: 16px; height: 16px; color: var(--text-brand, var(--bg-brand)); }
    .fb-answers p { white-space: pre-wrap; margin: 0; }
    .fb-answers mark { background: var(--bg-brand-soft); color: inherit; border-radius: 4px; padding: 0 3px; }
  `,
})
export class FeedbackView {
  readonly feedback = input<Feedback | null>(null);
  protected readonly criteria = CRITERIA;
  protected readonly label = CRITERION_LABEL;

  /** The text, with each « [à compléter : …] » on its own. */
  protected parts(text: string): string[] {
    return text.split(/(\[[^\]]+\])/).filter(Boolean);
  }
}
export interface SpokenMetrics {
  seconds?: number; speechSeconds?: number; wpm?: number; pauses?: number; longestPause?: number;
  fillers?: Record<string, number>; light?: 'ok' | 'dark' | 'bright'; aiSeconds?: number; aiDelay?: number;
}

export const fmtSeconds = (s?: number) => {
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
        <div class="mt"><span class="c11 c-sec">Débit</span><b [class.c-warn]="pace(m) !== 'ok'">{{ m.wpm ?? '—' }} mots/min</b><span class="c11 c-sec">repère : 110 à 170</span></div>
        <div class="mt"><span class="c11 c-sec">Mots de remplissage</span><b [class.c-warn]="fillers(m) >= 4">{{ fillers(m) }}</b><span class="c11 c-sec">{{ fillerText(m) || 'aucun' }}</span></div>
        <div class="mt"><span class="c11 c-sec">Silences de 3 s ou plus</span><b [class.c-warn]="(m.pauses ?? 0) >= 2">{{ m.pauses ?? 0 }}</b>@if (m.longestPause) { <span class="c11 c-sec">le plus long : {{ time(m.longestPause) }}</span> }</div>
      </div>
      @if (m.light && m.light !== 'ok') {
        <div class="callout warn" role="status">{{ m.light === 'dark' ? 'Image sombre : mettez une lumière devant vous, pas derrière.' : 'Image trop claire : évitez la fenêtre en face de la caméra.' }}</div>
      }
      @if (advice(m); as a) { <div class="callout warn" role="status">{{ a }}</div> }
    }
  `,
  styles: `:host { display: flex; flex-direction: column; gap: 10px; min-width: 0; }`,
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
    if ((m.pauses ?? 0) >= 2) return 'Plusieurs longs silences : préparez deux ou trois exemples avant l’entretien pour les avoir en tête.';
    if (this.fillers(m) >= 4) return 'Beaucoup de mots de remplissage : à la place, faites une courte pause, elle passe mieux.';
    if (this.pace(m) === 'fast') return 'Un débit rapide : respirez entre deux idées, le recruteur aura le temps de suivre.';
    if (this.pace(m) === 'slow') return 'Un débit lent : allez droit au but, une idée par phrase.';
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
