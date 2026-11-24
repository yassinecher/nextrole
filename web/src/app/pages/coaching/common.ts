import { Kind } from '../practice/common';

/** What coaching pages share: the labels and the shapes the coach service sends. */

export type Specialty = 'hr' | 'technical' | 'first_job' | 'career_change' | 'negotiation' | 'cv_linkedin';
export const SPECIALTIES: Specialty[] = ['hr', 'technical', 'first_job', 'career_change', 'negotiation', 'cv_linkedin'];
export const SPECIALTY_LABEL: Record<Specialty, string> = {
  hr: 'Entretien RH',
  technical: 'Entretien technique',
  first_job: 'Premier emploi',
  career_change: 'Reconversion',
  negotiation: 'Négociation',
  cv_linkedin: 'CV et LinkedIn',
};

export type Language = 'fr' | 'ar' | 'en';
export const LANGUAGES: Language[] = ['fr', 'ar', 'en'];
export const LANGUAGE_LABEL: Record<Language, string> = { fr: 'Français', ar: 'Arabe', en: 'Anglais' };

export const EXPERIENCE_LABEL: Record<string, string> = {
  lt3: 'Moins de 3 ans', '3to5': '3 à 5 ans', '5to10': '5 à 10 ans', gt10: 'Plus de 10 ans',
};
export const JOBS = ['Recruteur', 'Responsable RH', 'Chargé de recrutement', 'Coach carrière', 'Autre'];

export const WEEKDAYS = ['', 'Lun.', 'Mar.', 'Mer.', 'Jeu.', 'Ven.', 'Sam.', 'Dim.'];

export type BookingStatus = 'awaiting_payment' | 'requested' | 'confirmed' | 'declined' | 'cancelled' | 'done' | 'disputed' | 'expired';
export const BOOKING_STATUS: Record<BookingStatus, { label: string; badge: string }> = {
  awaiting_payment: { label: 'Paiement en attente', badge: 'bd-w' },
  requested: { label: 'À confirmer', badge: 'bd-w' },
  confirmed: { label: 'Confirmée', badge: 'bd-a' },
  done: { label: 'Terminée', badge: 'bd-n' },
  declined: { label: 'Refusée', badge: 'bd-o' },
  cancelled: { label: 'Annulée', badge: 'bd-o' },
  expired: { label: 'Expirée', badge: 'bd-o' },
  disputed: { label: 'Litige en cours', badge: 'bd-w' },
};

export interface CoachCard {
  id: string; name: string; headline: string | null; city: string | null; job: string;
  specialties: Specialty[]; languages: Language[]; rating: number | null; reviews: number;
  fromMillimes: number | null; nextSlot: string | null; isNew: boolean;
}

export interface FormatView {
  id: string; title: string; description: string | null; minutes: number; sessions: number;
  priceMillimes: number; active: boolean; rating: number | null; reviews: number;
}

export interface ReviewView {
  bookingId: string; author: string; formatTitle: string; stars: number; text: string | null;
  reply: string | null; createdAt: string;
}

export interface CoachProfile {
  id: string; name: string; status: string; headline: string | null; city: string | null; bio: string | null;
  job: string; experience: string; specialties: Specialty[]; languages: Language[];
  rating: number | null; reviewCount: number; formats: FormatView[]; reviews: ReviewView[];
}

export interface GridRow { question: string; answers: number | null; structure: number | null; examples: number | null; note: string | null }
export interface Report {
  grid: GridRow[]; acquired: string; toWork: string; next: string; message: string; notes?: string; updatedAt?: string;
}

export interface Booking {
  id: string; coachId: string; coachName: string | null; candidateId: string; candidateName: string | null;
  formatTitle: string; minutes: number; priceMillimes: number; programId: string | null; sessionNumber: number;
  sessions: number; startsAt: string; goal: string | null; status: BookingStatus; paidAt: string | null;
  confirmBefore: string | null; confirmedAt: string | null; meetingUrl: string | null; report: Report | null;
  reportSharedAt: string | null; canCancel: boolean; canReview: boolean; canBookNext: boolean; reviewStars: number | null;
  formatId: string | null;
}

/** « 75 min », « 3 séances de 60 min ». */
export function formatFacts(f: Pick<FormatView, 'minutes' | 'sessions'>): string {
  const length = f.minutes % 60 === 0 && f.minutes >= 120 ? `${f.minutes / 60} h` : `${f.minutes} min`;
  return f.sessions > 1 ? `${f.sessions} séances de ${length}` : length;
}

/** « Simulation d’entretien · séance 2 sur 3 ». */
export function bookingTitle(b: Pick<Booking, 'formatTitle' | 'sessions' | 'sessionNumber'>): string {
  return b.sessions > 1 ? `${b.formatTitle} · séance ${b.sessionNumber} sur ${b.sessions}` : b.formatTitle;
}

export interface Shares { coachId: string; candidateId: string; progress: boolean; offerIds: string[]; cv: boolean; updatedAt: string | null }

export interface Thread { otherId: string; name: string; headline: string | null; lastBody: string; lastFromMe: boolean; lastAt: string; unread: number }
export interface Message { id: string; senderId: string; body: string; createdAt: string; readAt: string | null }

export type Origin = 'notes' | 'weakness' | 'general' | 'bank' | 'own';
export const ORIGIN_LABEL: Record<Origin, string> = {
  notes: 'IA · d’après vos notes', weakness: 'IA · d’après ses points faibles', general: 'IA · question classique',
  bank: 'Votre banque', own: 'Votre question',
};
export interface ExerciseQuestion { kind: Kind; text: string; expects: string | null; origin: Origin }

export type ExerciseStatus = 'draft' | 'sent' | 'started' | 'done' | 'declined';
export const EXERCISE_STATUS: Record<ExerciseStatus, { label: string; badge: string }> = {
  draft: { label: 'Brouillon', badge: 'bd-o' },
  sent: { label: 'Envoyé', badge: 'bd-w' },
  started: { label: 'Commencé', badge: 'bd-a' },
  done: { label: 'Fait', badge: 'bd-n' },
  declined: { label: 'Refusé', badge: 'bd-o' },
};
export interface Exercise {
  id: string; coachId: string; coachName: string | null; candidateId: string; candidateName: string | null;
  title: string; instructions: string | null; companyNotes: string | null; language: 'fr' | 'en'; thinkSeconds: number;
  questions: ExerciseQuestion[] | null; requiresVideo: boolean; dueOn: string | null; status: ExerciseStatus;
  sentAt: string | null; sessionId: string | null; updatedAt: string; questionCount: number;
}

/** Shared practice figures, as the coach reads them. */
export interface SharedProgress {
  answers: number;
  criteria: Record<'answers' | 'structure' | 'examples', number | null>;
  kinds: { kind: Kind; answers: number; score: number | null; weakest: string | null }[];
  advice: string[];
  sessions: { id: string; title: string; createdAt: string; score: number | null; status: string }[];
}

/** « 5 questions · 30 s pour réfléchir ». */
export function exerciseFacts(e: Pick<Exercise, 'questionCount' | 'thinkSeconds' | 'requiresVideo'>): string {
  const parts = [`${e.questionCount} question${e.questionCount > 1 ? 's' : ''}`];
  if (e.thinkSeconds) parts.push(`${e.thinkSeconds} s pour réfléchir`);
  if (e.requiresVideo) parts.push('analyse vidéo demandée');
  return parts.join(' · ');
}
