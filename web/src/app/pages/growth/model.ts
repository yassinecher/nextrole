/** « Progresser » (lot CV-3): what /api/career/growth returns. */

export interface OfferRef { id: string; title: string; company: string; source: string; url: string }

export interface SkillCount { skill: string; offers: number; percent: number; examples: OfferRef[] }

export interface Needs { roles: string[]; days: number; offers: number; enough: boolean; skills: SkillCount[]; note: string }

export interface Gap { skill: string; offers: number; percent: number; examples: OfferRef[]; catalogue: string[] }

export interface Gaps { needs: Needs; proven: SkillCount[]; gaps: Gap[]; noBackground: boolean; note: string }

export type Kind = 'certification' | 'training' | 'path' | 'completion';

export interface CatalogEntry {
  id: string; name: string; issuer: string; kind: Kind; kindLabel: string; skills: string[]; level: string; prep: string;
  price: string; free: boolean; url: string; checkedOn: string; note: string;
}

export interface Target { cvId: string | null; label: string; role: string }

export type Status = 'todo' | 'doing' | 'done';

export interface Proposal { kind: string; title: string; org: string; text: string; skills: string[] }

export interface ItemDetail { why: string; answers: string[]; practice: string; cvAfter: string; resources: string[]; offers: OfferRef[] }

export interface Item {
  id: string; kind: 'certification' | 'project'; ref: string | null; title: string; priority: 'high' | 'medium' | 'low';
  weeks: number; status: Status; profileStatus: 'offered' | 'added' | 'declined' | null; doneAt: string | null;
  detail: ItemDetail; resources: CatalogEntry[]; proposal: Proposal | null;
}

export interface Phase { n: number; title: string; items: Item[] }

export interface Plan {
  role: string; cvId: string | null; createdAt: string;
  market: { offers: number; days: number; enough: boolean; note: string; gaps: { skill: string; offers: number }[] };
  phases: Phase[]; counts: { todo: number; doing: number; done: number };
}

export const STATUS_LABEL: Record<Status, string> = { todo: 'À faire', doing: 'En cours', done: 'Fait' };
export const PRIORITY_LABEL: Record<Item['priority'], string> = { high: 'Priorité haute', medium: 'Priorité moyenne', low: 'Priorité basse' };

// ---------------------------------------------------------------- GitHub projects

export interface GithubAccount { linked: boolean; login: string | null; url: string | null; declared: boolean }

export interface GithubRepo {
  id: number; name: string; description: string; language: string; stars: number; pushedAt: string; url: string;
  archived: boolean; proposalStatus: 'offered' | 'added' | 'declined' | null; inCv: boolean; reviewed: boolean;
}

export interface GithubReview {
  checks: { id: string; label: string; ok: boolean; detail: string }[];
  ai: { recruiter: string; strengths: string[]; cvAfter: string } | null;
  aiNote: string | null;
  fixes: { priority: 'high' | 'medium' | 'low'; text: string }[];
  gaps: { skill: string; offers: number }[];
  roadmap: string[];
}

/** « Lire le code » : what the code of a repository shows, and the entries of the profile it may belong to (best: the likeliest). */
export interface GithubDeep {
  proof: {
    name: string; url: string; title: string; summary: string; contributors: number; fork: boolean; note: string | null;
    technologies: string[]; features: { text: string; file: string }[]; bullets: { text: string; file: string }[];
  };
  homes: { id: string; kind: string; title: string; org: string; best: boolean }[];
}

export interface GithubAttached { entryId: string; title: string; added: number; inCv: boolean }

export interface GithubView {
  snapshot: { name: string; url: string };
  proposal: { title: string; text: string; dates: string; tools: string[] };
  proposalStatus: 'offered' | 'added' | 'declined';
  inCv: boolean;
  review: GithubReview | null;
  reviewedAt: string | null;
}
