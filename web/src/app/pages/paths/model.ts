import { CatalogEntry, OfferRef, Proposal, Status } from '../growth/model';

/** « Mes métiers »: what /api/career/paths returns. Every figure is counted by the server from the profile and the offers. */

export type Level = 'ready' | 'minor' | 'prepare' | 'long_term';
export type PathStatus = 'chosen' | 'proposed' | 'hidden';

/** One skill the job needs; by: the word of the CV or the profile that shows it, null when nothing does. */
export interface NeedRow { name: string; core: boolean; by: string | null; offers: number }

/** Years: all the work together, as an employee only, for clients. elsewhere: in another line of work, counted in none of them. */
export interface ExperienceTotal {
  development: number; company: number; freelance: number; internshipMonths: number; toConfirm: number; elsewhere: number; software: boolean;
}
/** partly: enough experience, not enough of it inside a company. */
export interface Compared { asked: number; where: 'company' | 'any' | 'unsaid'; level: 'ok' | 'partly' | 'short'; credited: number; note: string; total: ExperienceTotal }

export interface Fit {
  score: number; level: Level; coreShown: number; core: number; usefulShown: number; useful: number;
  years: number; yearsAsked: number; needs: NeedRow[]; experience?: Compared | null;
}

export interface Progress {
  learnDone: number; learn: number; certificationsDone: number; certifications: number; projectsDone: number; projects: number;
  interviewKnown: number; interview: number; percent: number;
}

export interface PathCard {
  id: string; title: string; source: 'ai' | 'person'; status: PathStatus; idea: boolean; why: string; keywords: string[]; fit: Fit;
  offers: number; examples: OfferRef[]; experience: string; next: string[]; weeks: number; planned: boolean; progress: Progress | null;
}

/** into: the line of the profile it completes; type: what kind of work it is (employment, freelance, client…). */
export interface AddedEntry {
  into?: string; kind: string; type?: string; typeSure?: boolean; title?: string; org?: string; place?: string; dates?: string; text?: string;
  bullets?: string[]; tools?: string[]; repo?: string;
}

export interface Adds {
  entries?: AddedEntry[];
  skills?: { name: string; evidence?: string }[]; languages?: { name: string; level?: string }[]; quote?: string;
}

/** One follow-up of an answer; the last one waits while it has no answer and is not passed. */
export interface AnswerStep {
  kind: 'type' | 'company' | 'repo' | 'part' | 'detail'; question: string; choices: { value: string; label: string }[]; answer: string | null; skipped: boolean;
}

/** What a public repository shows: features have a file of the code as proof, planned ones are only announced. */
export interface RepoProof {
  url: string; name: string; owner: string; mine: boolean; contributors: number; share: number | null; fork: boolean; architecture: string;
  technologies: string[]; features: { text: string; file: string }[]; planned: string[]; practices: string[]; note: string | null;
}

/** A question about what the profile does not say yet; need: the words of the offer it comes from. */
export interface ProfileQuestion {
  id: string; pathId: string | null; applicationId?: string | null; need?: string | null; question: string; why: string; kind: string; status: string;
  answer: string | null; improved: string | null; adds: Adds | null; ask: string; steps?: AnswerStep[]; repo?: RepoProof | null;
  /** Why the AI has not read the last words, or null. */
  note?: string | null;
}

export interface Board { analysedAt: string | null; stale: boolean; empty: boolean; paths: PathCard[]; questions: ProfileQuestion[] }

export interface Resource { id: string; title: string; by: string; url: string; skills: string[]; lang: string; kind: string; checkedOn: string }

export interface StepDetail {
  goal?: string; weeks?: number; skills?: string[]; offers?: number; offersOf?: number; why?: string; result?: string;
  build?: { text: string; done: boolean }[];
}

export interface PathStep {
  id: string; stage: number; kind: 'learn' | 'certification' | 'project' | 'cv' | 'interview' | 'apply'; title: string; essential: boolean;
  status: Status; profileStatus: 'offered' | 'added' | 'declined' | null; doneAt: string | null; detail: StepDetail;
  resources: Resource[]; certification: CatalogEntry | null; proposal: Proposal | null;
}

export interface InterviewQuestion {
  n: number; kind: 'technical' | 'scenario' | 'coding' | 'architecture' | 'behavioural'; skill: string; question: string; why: string;
  answer: string; mark: 'known' | 'review' | null;
}

export interface PathDetail {
  path: PathCard; steps: PathStep[]; scores: { day: string; score: number; readiness: Level }[];
  interview: { questions: InterviewQuestion[]; madeAt: string } | null;
  weak: { skill: string; resources: Resource[] }[]; questions: ProfileQuestion[];
}

export const LEVELS: { v: Level; label: string; text: string; badge: string }[] = [
  { v: 'ready', label: 'Prêt à postuler', text: 'Vous avez l’essentiel. Postulez dès maintenant.', badge: 'bd-s' },
  { v: 'minor', label: 'Presque prêt', text: 'Postulez déjà, et comblez un ou deux points en même temps.', badge: 'bd-a' },
  { v: 'prepare', label: 'À préparer', text: 'Il faut quelques semaines de travail avant de postuler.', badge: 'bd-w' },
  { v: 'long_term', label: 'À plus long terme', text: 'Un vrai changement : avancez pas à pas.', badge: 'bd-n' },
];
export const LEVEL = Object.fromEntries(LEVELS.map((l) => [l.v, l])) as Record<Level, (typeof LEVELS)[number]>;

export const INTERVIEW_KIND: Record<InterviewQuestion['kind'], string> = {
  technical: 'Technique', scenario: 'Cas pratique', coding: 'Exercice de code', architecture: 'Architecture', behavioural: 'Comportement',
};

/** 0.5 → « 6 mois », 1 → « 1 an », 2.5 → « 2,5 ans ». */
export function yearsText(years: number): string {
  if (years <= 0) return 'aucune expérience datée';
  if (years < 1) return `${Math.max(1, Math.round(years * 12))} mois`;
  const y = Math.round(years * 10) / 10;
  return `${y.toLocaleString('fr-FR')} an${y >= 2 ? 's' : ''}`;
}

/** The missing skills, the indispensable ones first, then the most asked for. */
export function missing(fit: Fit): NeedRow[] {
  return fit.needs.filter((n) => !n.by).sort((a, b) => Number(b.core) - Number(a.core) || b.offers - a.offers);
}

export function shown(fit: Fit): NeedRow[] {
  return fit.needs.filter((n) => !!n.by).sort((a, b) => Number(b.core) - Number(a.core) || b.offers - a.offers);
}
