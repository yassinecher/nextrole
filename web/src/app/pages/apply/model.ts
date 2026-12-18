import { CvTree, Lang } from '../career/model';

export type Stage = 'to_send' | 'sent' | 'interview' | 'offer' | 'rejected' | 'dropped';
export type NextKind = 'follow_email' | 'follow_phone' | 'interview' | 'other';

export const STAGES: { v: Stage; label: string; column: string }[] = [
  { v: 'to_send', label: 'À envoyer', column: 'À envoyer' },
  { v: 'sent', label: 'Envoyée', column: 'Envoyées' },
  { v: 'interview', label: 'Entretien', column: 'Entretiens' },
  { v: 'offer', label: 'Proposition reçue', column: 'Propositions reçues' },
  { v: 'rejected', label: 'Refusée', column: 'Terminées' },
  { v: 'dropped', label: 'Abandonnée', column: 'Terminées' },
];
export const STAGE_LABEL: Record<Stage, string> = Object.fromEntries(STAGES.map((s) => [s.v, s.label])) as Record<Stage, string>;

export const NEXT_KINDS: { v: NextKind; label: string }[] = [
  { v: 'follow_phone', label: 'Relancer par téléphone' },
  { v: 'follow_email', label: 'Relancer par e-mail' },
  { v: 'interview', label: 'Entretien' },
  { v: 'other', label: 'Autre' },
];
export const NEXT_LABEL: Record<NextKind, string> = Object.fromEntries(NEXT_KINDS.map((s) => [s.v, s.label])) as Record<NextKind, string>;

export interface Card {
  id: string; title: string; company: string; city: string; stage: Stage; source: 'pasted' | 'search' | 'spontaneous'; foundOn: string | null;
  nextKind: NextKind | null; nextAt: string | null; nextNote: string | null; hasCv: boolean; cvStale: boolean;
  hasLetter: boolean; letterEdited: boolean; sentAt: string | null; createdAt: string; updatedAt: string;
}
export interface Stats { active: number; toSend: number; sent: number; interviews: number; offers: number; done: number; sentTotal: number; answers: number; rejected: number }
export interface ListView { items: Card[]; stats: Stats; cvVersion: number | null }

export interface CvPlan {
  by: 'ai' | 'rules'; lang: Lang; changes: { label: string; value: string }[]; skills: { name: string; ok: boolean }[];
  gaps: string[]; notes: string[];
}
export interface FollowUp { to: string | null; subject: string; body: string; tone: 'courteous' | 'direct'; length: 'short' | 'long'; lang: Lang; at: string }
export interface Need { need: string; example: string; state: 'ready' | 'prepare' | 'explain' | 'defend' }
export interface Question { kind: string; text: string; why: string }
export interface Prep { needs: Need[]; questions: Question[]; ask: string[] }
export interface AppEvent { id: string; kind: string; text: string; at: string }

export interface Detail {
  id: string; title: string; company: string; city: string; url: string | null; source: 'pasted' | 'search' | 'spontaneous'; jobId: string | null;
  foundOn: string | null; text: string; language: Lang; skills: string[]; contactEmail: string | null; stage: Stage;
  sentAt: string | null; nextKind: NextKind | null; nextAt: string | null; nextNote: string | null; notes: string;
  cv: CvTree | null; cvPlan: CvPlan | null; cvLang: Lang | null; cvFromVersion: number | null; cvMadeAt: string | null;
  cvStale: boolean; cvVersion: number | null; letter: string | null; letterLang: Lang | null; letterEdited: boolean;
  letterProblems: string[]; letterMadeAt: string | null; followUp: FollowUp | null; prep: Prep | null; prepMadeAt: string | null;
  match: { score: number; matched: string[]; missing: string[] }; events: AppEvent[]; createdAt: string; updatedAt: string;
  aiError: string | null;
}

export interface Ranked {
  id: string; title: string; company: string; location: string; zone: 'tunisia' | 'world'; source: string; url: string;
  remote: boolean; employmentType: string; postedAt: string | null; foundAt: string; score: number; matched: string[];
  missing: string[]; applicationId: string | null; fits?: boolean; contracts?: Contract[]; contractFits?: boolean | null;
  /** Every site that publishes this offer (duplicates merged), the main one first. */
  links?: { source: string; url: string }[];
  validThrough?: string | null; summary?: string | null; why?: string | null; needsProfile?: boolean;
  /** What the offer itself states (null when it does not say). */
  facts?: OfferFacts | null;
  /** Why the score is what it is, in short French lines. */
  explain?: string[];
  /** In one of the candidate's preferred countries; null when they chose none or the offer names none. */
  inCountries?: boolean | null;
  /** Why the automatic search left it aside for this person (« years », a short reason…), null when it did not. */
  left?: string | null;
  leftWhy?: string | null;
  /** One of their jobs, a contract and a country they take: « Pour votre profil ». */
  forYou?: boolean;
}
export interface OfferFacts {
  country: string | null; mode: 'remote' | 'hybrid' | 'onsite' | null; minYears: number | null; salary: string | null;
  language: 'fr' | 'en' | 'ar' | null; relocation: boolean; sponsorship: boolean | null;
}
/** A percentage says something only when the offer names skills and the CV has a part of what it asks. */
export const scored = (m: { score: number; matched: string[]; missing: string[] }): boolean =>
  m.score > 0 && m.matched.length + m.missing.length > 0;
export interface Insight { summary: string | null; why: string | null; needsProfile: boolean }
export type Sort = 'best' | 'recent' | 'score' | 'closing';
export type Contract = 'cdi' | 'cdd' | 'sivp' | 'stage' | 'freelance';
export const CONTRACT_LABEL: Record<Contract, string> = { cdi: 'CDI', cdd: 'CDD', sivp: 'SIVP', stage: 'Stage / PFE', freelance: 'Freelance' };
export interface Company { name: string; location: string | null; zone: string; offers: number; bestScore: number; top: Ranked[]; slug?: string }
/** An employer's page: only what its public offers say. */
export interface CompanyPage {
  name: string; slug: string; offers: number; places: string[]; countries: string[]; sources: string[]; contracts: string[];
  modes: string[]; firstSeen: string | null; lastSeen: string | null; items: Ranked[];
}
/** The employer page's address, as the server makes it: lower case, single dashes, letters and digits kept. */
export function companySlug(name: string): string {
  const key = name.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, '')
    .replace(/\b(sarl|sa|suarl|sas|ltd|llc|inc|gmbh|group|groupe)\b\.?/g, ' ').replace(/[^a-z0-9]+/g, ' ').trim();
  return key.replace(/ /g, '-');
}
/** An employer's file for this person: what its site says, its published addresses, and what they already sent there. */
export interface CompanyFile {
  slug: string; name: string; site: string | null; siteSource: string | null; status: string | null; checkedAt: string | null; industry: string | null;
  about: string | null; technologies: string[]; shown: string[]; roles: string[]; readAt: string | null;
  contacts: { email: string; kind: 'recruitment' | 'general'; source: 'offer' | 'site' | 'web'; sourceUrl: string | null; status: 'published' | 'to_check' | 'refused'; foundAt: string }[];
  history: { id: string; title: string; type: 'offer' | 'spontaneous'; stage: string; sentAt: string | null; createdAt: string }[]; lastContact: string | null;
  spontaneous: { possible: boolean; reason: string; text: string; title: string | null; titles: string[]; jobId: string | null };
  /** Its open offers in Offres; looked: what « Chercher » found on its own site and job boards just now. */
  offers?: number; looked?: { found: number; added: number; where: string } | null;
}
export interface CompaniesView { items: Company[]; total: number; lastRun: string | null }
export interface Facet { value: string; offers: number }
/** The filters' menus: each value with offers, counted with the other filters kept. */
export interface Facets {
  days: Facet[]; contracts: Facet[]; remote: number; cities: Facet[]; sources: Facet[];
  countries?: Facet[]; modes?: Facet[]; experience?: Facet[]; languages?: Facet[]; skills?: Facet[];
  salary?: number; relocation?: number; sponsorship?: number;
}
/** Countries a candidate may prefer (ISO codes, as the server keeps them). */
export const COUNTRY_LABEL: Record<string, string> = {
  TN: 'Tunisie', FR: 'France', DE: 'Allemagne', BE: 'Belgique', CH: 'Suisse', LU: 'Luxembourg', NL: 'Pays-Bas', IT: 'Italie',
  ES: 'Espagne', PT: 'Portugal', GB: 'Royaume-Uni', IE: 'Irlande', MT: 'Malte', PL: 'Pologne', SE: 'Suède', CA: 'Canada',
  US: 'États-Unis', MA: 'Maroc', DZ: 'Algérie', LY: 'Libye', EG: 'Égypte', AE: 'Émirats arabes unis', SA: 'Arabie saoudite',
  QA: 'Qatar', KW: 'Koweït', OM: 'Oman', BH: 'Bahreïn',
};
export const MODE_LABEL: Record<string, string> = { remote: 'Télétravail complet', hybrid: 'Hybride', onsite: 'Sur place' };
export const EXP_LABEL: Record<string, string> = { '0-1': '0 à 1 an', '2-4': '2 à 4 ans', '5+': '5 ans et plus' };
export const LANG_LABEL: Record<string, string> = { fr: 'Français', en: 'Anglais', ar: 'Arabe' };
export interface SearchView {
  items: Ranked[]; total: number; keywords: string[]; lastRun: string | null; sources?: { name: string; offers: number }[];
  facets?: Facets;
  /** The candidate's preferred countries (profile), for « Mes pays ». */
  countries?: string[];
  /** How many of the offers are for the profile: with the best order they come first. */
  forYou?: number;
}

export const NEED_LABEL: Record<Need['state'], string> = {
  ready: 'Prêt', prepare: 'À préparer', explain: 'À expliquer', defend: 'À défendre',
};
export const QUESTION_LABEL: Record<string, string> = {
  intro: 'Présentation', behavioral: 'Situation vécue', motivation: 'Motivation', strength: 'Point fort', weakness: 'Point faible',
  technical: 'Technique',
};

/** The local value of an <input type="date"> or "datetime-local". */
export function localInput(iso: string | null, withTime = false): string {
  if (!iso) return '';
  const d = new Date(iso);
  const s = new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString();
  return withTime ? s.slice(0, 16) : s.slice(0, 10);
}

/** An ISO date-time with the browser's offset, from an <input type="datetime-local"> or "date" value. */
export function fromLocal(value: string): string | null {
  if (!value) return null;
  const d = new Date(value.length === 10 ? `${value}T09:00` : value);
  return isNaN(d.getTime()) ? null : d.toISOString();
}
