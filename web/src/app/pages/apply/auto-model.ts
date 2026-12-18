import { Compared } from '../paths/model';

/** « Candidatures automatiques »: what /api/career/auto-apply returns, and the words that explain it. */

export interface Settings {
  enabled: boolean; mode: 'review' | 'auto'; perDay: number; hour: number; zone: 'tunisia' | 'all'; withoutEmail: boolean;
  keywords: string[]; cities: string[]; contracts: string[]; lang: 'offer' | 'fr' | 'en'; excluded: string[]; modes: string[];
  hours: 'any' | 'full' | 'part'; fromHour: number; toHour: number; days: number[]; timezone: string; perCompany: number;
  cvMode: 'tailored' | 'file'; report: boolean; spontaneous: boolean;
}

export interface RunResult {
  status: 'done' | 'stopped'; reason?: string; at?: string; judged?: number; offers?: number; review?: number; site?: number;
  planned?: number; failed?: number; left?: number; spontaneous?: number;
}

export interface AutoView {
  settings: Settings; cvPdf: { name: string; size: number; at: string } | null;
  gmail: { available: boolean; connected: boolean; broken: boolean; sentToday: number; dailyLimit: number };
  missing: ('gmail' | 'cv' | 'cv_pdf' | 'keywords')[]; running: boolean; lastRunAt: string | null; lastResult: RunResult | null;
  nextRunAt: string | null; waiting: number; planned: number; suggested: { keywords: string[]; cities: string[] };
  jobs: { id: string; title: string; keywords: string[] }[];
  /** When the job boards are read next: a search before finds the same offers. */
  nextOffersAt?: string | null;
}

export interface OfferContact {
  source: 'offer' | 'site' | 'web' | 'person'; url?: string | null; kind?: string; status?: string; foundAt?: string | null;
  others?: { email: string; kind: string; status: string; url: string }[];
}

export interface Item {
  type: 'offer' | 'spontaneous'; id: string; jobId: string | null; applicationId: string | null; channel: 'mail' | 'site'; title: string; company: string;
  url: string | null; to: string | null; subject: string | null; body: string; letter: string | null; checkWords: string[];
  score: number | null; fit: { why?: string | null; matched?: string[]; missing?: string[]; experience?: Compared | null; quality?: Quality | null } | null; contact: OfferContact | null;
  status: 'review' | 'planned' | 'sending' | 'sent' | 'failed' | 'skipped'; error: string | null; createdAt: string;
  approvedAt: string | null; sendAt: string | null; sentAt: string | null; bounced: string[];
  /** « Retravailler avec l’IA »: the person's requests and the AI's answers. */
  talk?: TalkLine[] | null;
}

export interface TalkLine { role: 'user' | 'assistant'; text: string; at: string; parts?: 'cv' | 'letter' | 'both' | 'none' }

export interface Left {
  jobId: string; title: string; company: string | null; location: string | null; url: string; source: string; reason: string;
  detail: string | null; score: number | null; at: string;
}

export interface Run { id: string; byPerson: boolean; startedAt: string; endedAt: string | null; result: RunResult | null }

export interface Overview {
  prepared: number; waiting: number; planned: number; sent: number; failed: number; skipped: number; answers: number; interviews: number;
  judged: number; left: number; next: { title: string; company: string; at: string } | null;
  contacted: { key?: string | null; name: string; positions: number; titles: string; emails: string | null; lastAt: string; answered: boolean }[];
  days: { day: string; sent: number }[];
}

export interface GmailAccount {
  available: boolean; connected: boolean; email: string | null; connectedAt: string | null; broken: boolean; sentToday: number; dailyLimit: number;
}

export const CONTRACTS = [
  { v: 'cdi', label: 'CDI' }, { v: 'cdd', label: 'CDD' }, { v: 'sivp', label: 'SIVP' }, { v: 'freelance', label: 'Freelance' },
  { v: 'stage', label: 'Stage ou PFE' },
];
export const MODES = [{ v: 'onsite', label: 'Sur place' }, { v: 'hybrid', label: 'Hybride' }, { v: 'remote', label: 'Télétravail' }];
export const DAYS = [
  { v: 1, short: 'Lun', label: 'Lundi' }, { v: 2, short: 'Mar', label: 'Mardi' }, { v: 3, short: 'Mer', label: 'Mercredi' },
  { v: 4, short: 'Jeu', label: 'Jeudi' }, { v: 5, short: 'Ven', label: 'Vendredi' }, { v: 6, short: 'Sam', label: 'Samedi' },
  { v: 7, short: 'Dim', label: 'Dimanche' },
];
export const ZONES = [
  { v: 'Africa/Tunis', label: 'Tunis' }, { v: 'Europe/Paris', label: 'Paris' }, { v: 'Europe/London', label: 'Londres' },
  { v: 'Asia/Dubai', label: 'Dubaï' }, { v: 'Asia/Riyadh', label: 'Riyad' }, { v: 'America/Toronto', label: 'Montréal' },
];

/** Back from Google's page (?gmail=…): what happened, and what to do. */
export const BACK: Record<string, string> = {
  gmail_cancelled: 'Gmail n’est pas connecté : vous avez quitté la page de Google.',
  gmail_scope: 'Cochez « Envoyer des e-mails en votre nom » sur la page de Google, puis réessayez.',
  gmail_state: 'La demande a expiré. Réessayez.',
  gmail_signed_out: 'Votre session nextrole était fermée. Réessayez.',
  gmail_unavailable: 'La connexion Gmail n’est pas encore ouverte sur nextrole.',
  rate_limited: 'Trop d’essais. Réessayez dans 15 minutes.',
};

/** Why a search stopped before its end. */
export const STOPPED: Record<string, string> = {
  gmail_not_connected: 'Gmail n’était pas connecté.',
  gmail_reconnect: 'Google a fermé l’accès à votre Gmail. Reconnectez-le.',
  gmail_daily_limit: 'La limite d’e-mails du jour est atteinte.',
  gmail_google_limit: 'Gmail limite vos envois pour l’instant.',
  gmail_not_open: 'L’envoi par Gmail n’est pas encore ouvert sur nextrole.',
  quota_reached: 'Votre limite d’IA est atteinte pour l’instant.',
  ai_unavailable: 'L’IA ne répondait pas, rien n’a été préparé avec elle. Relancez dans quelques minutes.',
  no_cv: 'Votre CV n’est pas encore créé.',
  cv_pdf: 'Votre CV en PDF manque.',
  keywords: 'Choisissez au moins un métier.',
  day_full: 'Le nombre du jour est déjà atteint.',
  waiting_full: 'Beaucoup de candidatures attendent déjà votre accord. Relisez-les d’abord.',
  rate_limited: 'Trop de demandes en une heure. Réessayez plus tard.',
  restart: 'nextrole a redémarré. Nouvel essai bientôt.',
  error: 'La recherche s’est arrêtée. Relancez-la.',
};

/** Why a mail waits, or did not leave. */
export const NOT_SENT: Record<string, string> = {
  check_address: 'Vérifiez l’adresse : nous ne sommes pas sûrs qu’elle serve au recrutement.',
  bad_address: 'Cette adresse n’est pas valide. Corrigez-la.',
  bounced: 'L’e-mail est revenu. Choisissez une autre adresse.',
  bounced_address: 'Un e-mail à cette adresse est déjà revenu. Choisissez une autre adresse.',
  files: 'Le CV ou la lettre n’a pas pu être préparé. Rien n’est parti. Réessayez.',
  cv_pdf_missing: 'Ajoutez votre CV en PDF, ou choisissez le CV adapté à chaque offre.',
  gmail_rejected: 'Gmail a refusé ce message. Relisez-le, puis réessayez.',
  gmail_not_connected: 'Pas envoyé : Gmail n’était pas connecté.',
  gmail_reconnect: 'Pas envoyé : reconnectez Gmail.',
  gmail_daily_limit: 'Pas envoyé : la limite du jour était atteinte.',
  gmail_google_limit: 'Pas envoyé : Gmail limitait vos envois.',
  gmail_not_open: 'Pas envoyé : l’envoi par Gmail n’est pas encore ouvert sur nextrole.',
  gmail_unavailable: 'Envoi non confirmé. Regardez vos messages envoyés dans Gmail avant de recommencer.',
  unconfirmed: 'Envoi non confirmé. Regardez vos messages envoyés dans Gmail avant de recommencer.',
};

/** The score of the CV and the letter, measured before they leave; left: what is still to make better. */
export interface Quality { cv: number; letter: number; left: { part: string; text: string }[] }

/** Why an offer was left aside. */
export const LEFT: Record<string, string> = {
  student: 'Stage ou PFE', title: 'Autre métier', title_excluded: 'Mot exclu', contract: 'Contrat', hours: 'Temps de travail', mode: 'Lieu de travail',
  place: 'Ville', years: 'Expérience', level: 'Poste trop senior', language: 'Langue', skills: 'Compétences', ai: 'Contenu du poste', company: 'Même entreprise',
  duplicate: 'Déjà postulé', no_contact: 'Pas d’adresse',
};

export const NO_SETTINGS: Settings = {
  enabled: false, mode: 'review', perDay: 3, hour: 7, zone: 'tunisia', withoutEmail: true, keywords: [], cities: [], contracts: [],
  lang: 'offer', excluded: [], modes: [], hours: 'any', fromHour: 9, toHour: 17, days: [1, 2, 3, 4, 5], timezone: 'Africa/Tunis',
  perCompany: 3, cvMode: 'tailored', report: true, spontaneous: false,
};

export const API = '/api/career/auto-apply';
