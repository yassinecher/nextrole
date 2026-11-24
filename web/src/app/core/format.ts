/** French formats for Tunisia: dates, times in Tunis time, dinars (amounts travel in millimes). */
const timeZone = 'Africa/Tunis';
const day = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', month: 'short', year: 'numeric', timeZone });
const dayShort = new Intl.DateTimeFormat('fr-FR', { weekday: 'short', day: 'numeric', month: 'short', timeZone });
const time = new Intl.DateTimeFormat('fr-FR', { hour: '2-digit', minute: '2-digit', timeZone });
const long = new Intl.DateTimeFormat('fr-FR', { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', timeZone });
const dayKey = new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone });

const toDate = (value: string | number | Date) => (value instanceof Date ? value : new Date(value));

export const fmtDay = (v?: string | null) => (v ? day.format(toDate(v)) : '');
export const fmtDayShort = (v?: string | null) => (v ? dayShort.format(toDate(v)) : '');
export const fmtTime = (v?: string | null) => (v ? time.format(toDate(v)) : '');
export const fmtDateTime = (v?: string | null) => (v ? `${day.format(toDate(v))} à ${time.format(toDate(v))}` : '');
export const fmtLong = (v: Date) => long.format(v);
/** The day in Tunis, « 2026-11-26 »: to group times by day. */
export const tunisDay = (v: string | Date) => dayKey.format(toDate(v));

/** 1080 → « 18:00 ». */
export function hm(minute: number): string {
  const h = Math.floor(minute / 60);
  const m = minute % 60;
  return `${String(h).padStart(2, '0')}:${String(m).padStart(2, '0')}`;
}

/** « 18:00 » → 1080. */
export function toMinute(value: string): number {
  const [h, m] = value.split(':').map(Number);
  return h * 60 + (m || 0);
}

/** 75 → « 75 min », 120 → « 2 h ». */
export function fmtMinutes(minutes: number): string {
  return minutes % 60 === 0 && minutes >= 120 ? `${minutes / 60} h` : `${minutes} min`;
}

/** 4.3 → « ★★★★☆ ». */
export function stars(value?: number | null): string {
  const n = Math.round(value ?? 0);
  return '★★★★★'.slice(0, n) + '☆☆☆☆☆'.slice(0, 5 - n);
}

/** 4.85 → « 4,9 ». */
export function fmtRating(value?: number | null): string {
  return value === null || value === undefined ? '—' : value.toLocaleString('fr-FR', { minimumFractionDigits: 1, maximumFractionDigits: 1 });
}

/** 39000 millimes → « 39 DT »; 39500 → « 39,5 DT ». */
export function fmtDt(millimes?: number | null): string {
  if (millimes === null || millimes === undefined) return '';
  const dt = millimes / 1000;
  return `${dt.toLocaleString('fr-FR', { maximumFractionDigits: 3 })} DT`;
}

/** « Sarra Mansour » → « SM ». */
export function initials(name?: string | null): string {
  if (!name) return '?';
  const parts = name.trim().split(/\s+/).filter(Boolean);
  return ((parts[0]?.[0] ?? '') + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase() || '?';
}

/** « il y a 2 h », « il y a 3 j ». */
export function ago(v?: string | null): string {
  if (!v) return '';
  const minutes = Math.round((Date.now() - toDate(v).getTime()) / 60000);
  if (minutes < 1) return 'à l’instant';
  if (minutes < 60) return `il y a ${minutes} min`;
  const hours = Math.round(minutes / 60);
  if (hours < 24) return `il y a ${hours} h`;
  return `il y a ${Math.round(hours / 24)} j`;
}

export function plural(n: number, one: string, many: string): string {
  return `${n.toLocaleString('fr-FR')} ${n > 1 ? many : one}`;
}
