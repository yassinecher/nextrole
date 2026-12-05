import { Ranked } from './model';

const exact = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'Africa/Tunis' });
const short = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'short', timeZone: 'Africa/Tunis' });

/** « 2026-11-28 » (a day, no time) or an ISO date-time → a Date at noon in Tunis, so the day never shifts. */
function toDay(v: string): Date {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(v);
  return m ? new Date(Date.UTC(+m[1], +m[2] - 1, +m[3], 11)) : new Date(v);
}

/** Whole days between that day and today, in Tunis. */
function daysAgo(d: Date, now = new Date()): number {
  const key = (x: Date) => new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Tunis' }).format(x);
  const a = Date.parse(key(d) + 'T00:00:00Z');
  const b = Date.parse(key(now) + 'T00:00:00Z');
  return Math.max(0, Math.round((b - a) / 86_400_000));
}

/** « aujourd’hui », « hier », « il y a 3 jours », « il y a 2 semaines », « il y a 1 mois ». */
export function ago(v: string, now = new Date()): string {
  const n = daysAgo(toDay(v), now);
  if (n === 0) return 'aujourd’hui';
  if (n === 1) return 'hier';
  if (n < 7) return `il y a ${n} jours`;
  if (n < 30) return `il y a ${Math.floor(n / 7)} semaine${n >= 14 ? 's' : ''}`;
  return `il y a ${Math.floor(n / 30)} mois`;
}

/**
 * The date shown on an offer: « Publiée il y a 3 jours » with the exact day on hover, or, when the
 * site gives no publication date, « Trouvée le 28 nov. ».
 */
export function offerDate(j: Pick<Ranked, 'postedAt' | 'foundAt'>, now = new Date()): { label: string; title: string; iso: string } {
  if (j.postedAt) {
    const d = toDay(j.postedAt);
    return { label: 'Publiée ' + ago(j.postedAt, now), title: 'Publiée le ' + exact.format(d), iso: j.postedAt };
  }
  const d = toDay(j.foundAt);
  return { label: 'Trouvée le ' + short.format(d), title: 'Trouvée par nextrole le ' + exact.format(d) + ' (le site ne donne pas la date de publication)', iso: j.foundAt.slice(0, 10) };
}
