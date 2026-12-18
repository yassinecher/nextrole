// The profile and the CV as career stores them. A CV text is one string for both languages or
// { fr, en }; a side left empty is a text still to translate. **mot** prints in bold.

import { CvDesign, designOf } from './cv-templates';

export type Lang = 'fr' | 'en';
export type Text = string | { fr?: string; en?: string };

export type WorkMode = 'onsite' | 'hybrid' | 'remote';
export type Contract = 'cdi' | 'cdd' | 'sivp' | 'stage' | 'alternance' | 'freelance';
export type Level = '' | 'native' | 'fluent' | 'professional' | 'intermediate' | 'basic';
export type EntryKind = 'education' | 'job' | 'project';
/** What an entry really is: a job in a company and freelance work are never the same thing. */
export type WorkType = 'employment' | 'internship' | 'freelance' | 'client' | 'personal' | 'academic' | 'diploma' | 'certification';
/** How an entry was before it was completed, and what completed it. */
export interface Earlier { title: string; org: string; dates: string; text: string; bullets: string[]; tools: string[]; source: string; by: string; at: string }

export interface Entry {
  id: string; kind: EntryKind; title: string; org: string; place: string; dates: string; text: string;
  bullets: string[]; tools: string[]; source: string;
  /** typeSure: its words or the person say the type; confirmed: the person said that the entry is right. */
  type?: WorkType | ''; typeSure?: boolean; confirmed?: boolean; repo?: string; earlier?: Earlier[];
}
export interface Skill { name: string; group: string; evidence: string; onCv: boolean; source: string; confirmed?: boolean }
export interface Language { name: string; level: Level }
export interface Link { id: string; label: string; url: string; onCv: boolean }
export interface Quote { text: string; source: string }
export interface Check { id: string; text: string; source: string }

export interface ProfileDoc {
  target: string; alsoOpen: string; city: string; available: string; priorities: string;
  workModes: WorkMode[]; contracts: Contract[]; keywords: string[];
  /** Preferred countries (ISO codes, at most 5): the offers and their filters use them. */
  countries?: string[];
  entries: Entry[]; skills: Skill[]; languages: Language[]; links: Link[]; quotes: Quote[]; checks: Check[];
}
export interface ProfileView { doc: ProfileDoc; completion: number; onboardingDoneAt: string | null; updatedAt: string | null }

/** What the AI proposes from one answer of the interview. */
export interface Proposal {
  profile?: Partial<Pick<ProfileDoc, 'target' | 'alsoOpen' | 'city' | 'available' | 'priorities' | 'workModes' | 'contracts'>>;
  entries?: Omit<Entry, 'id' | 'source'>[];
  skills?: Pick<Skill, 'name' | 'group' | 'evidence'>[];
  languages?: Language[];
  toCheck?: string[];
  quote?: string;
}

export interface Turn {
  id: string; n: number; theme: number; question: string; answer: string | null; skipped: boolean; read: boolean;
  proposal: Proposal | null; proposalStatus: 'pending' | 'added' | 'rejected' | null; answeredAt: string | null;
}
export interface InterviewView {
  id: string; language: Lang | 'ar'; status: 'active' | 'done'; createdAt: string; finishedAt: string | null;
  themes: { n: number; label: string; state: 'done' | 'current' | 'todo' | 'skipped' | 'known' }[];
  turns: Turn[]; currentTurnId: string | null; complete: boolean; pending: number; aiError: string | null;
}

export type SectionType = 'jobs' | 'projects' | 'skills' | 'education' | 'bullets' | 'lines' | 'paragraph';
export { TEMPLATES } from './cv-templates';
export type { CvDesign, Template, TemplateId } from './cv-templates';
/** keep: the person wants this line in every CV made for an offer. */
export interface CvBullet { id: string; text: Text; keep?: boolean }
export interface CvItem {
  id: string; title?: Text; date?: Text; where?: Text; text?: Text; name?: Text; label?: Text; school?: Text;
  degree?: Text; place?: Text; url?: Text; bullets?: CvBullet[]; terms?: Text[];
}
export interface CvSection { id: string; type: SectionType; title: Text; items: CvItem[] }
export interface CvTree {
  design: CvDesign;
  header: { name: Text; title: Text; email: Text; phone: Text; location: Text; links: { id: string; label: Text; url: string }[] };
  summary: Text; footnote: Text; sections: CvSection[]; hidden: Record<string, boolean>;
}
export interface CvView {
  tree: CvTree; version: number; updatedAt: string; aiError: string | null;
  /** « Mes CV » (CV-1): every CV has an id and a name; one is the primary CV. */
  id: string; name: string; primary: boolean; targetRole: string | null; sector: string | null;
  applicationId: string | null; jobId: string | null;
}
export interface CvVersion { id: string; n: number; note: string | null; createdAt: string }

export const WORK_MODES: { v: WorkMode; label: string }[] = [
  { v: 'onsite', label: 'Sur site' }, { v: 'hybrid', label: 'Hybride' }, { v: 'remote', label: 'Télétravail' },
];
export const CONTRACTS: { v: Contract; label: string }[] = [
  { v: 'cdi', label: 'CDI' }, { v: 'cdd', label: 'CDD' }, { v: 'sivp', label: 'SIVP' }, { v: 'stage', label: 'Stage' },
  { v: 'alternance', label: 'Alternance' }, { v: 'freelance', label: 'Freelance' },
];
export const LEVELS: { v: Level; label: string }[] = [
  { v: 'native', label: 'Langue maternelle' }, { v: 'fluent', label: 'Courant' }, { v: 'professional', label: 'Professionnel' },
  { v: 'intermediate', label: 'Intermédiaire' }, { v: 'basic', label: 'Notions' },
];
export const KINDS: { v: EntryKind; label: string }[] = [
  { v: 'job', label: 'Expérience' }, { v: 'project', label: 'Projet' }, { v: 'education', label: 'Formation' },
];
/** The types of entry, in the order of the profile; many: the title of their group. */
export const WORK_TYPES: { v: WorkType; kind: EntryKind; label: string; many: string }[] = [
  { v: 'employment', kind: 'job', label: 'Emploi en entreprise', many: 'Emplois en entreprise' },
  { v: 'freelance', kind: 'job', label: 'Mission freelance', many: 'Missions freelance' },
  { v: 'internship', kind: 'job', label: 'Stage', many: 'Stages' },
  { v: 'client', kind: 'project', label: 'Projet pour un client', many: 'Projets pour des clients' },
  { v: 'personal', kind: 'project', label: 'Projet personnel', many: 'Projets personnels' },
  { v: 'academic', kind: 'project', label: 'Projet d’études', many: 'Projets d’études' },
  { v: 'diploma', kind: 'education', label: 'Diplôme', many: 'Formation' },
  { v: 'certification', kind: 'education', label: 'Certification', many: 'Certifications' },
];
export const label = <T extends string>(list: { v: T; label: string }[], v: T) => list.find((x) => x.v === v)?.label ?? v;
export const levelLabel = (v: Level) => (v ? label(LEVELS, v).toLowerCase() : '');

/** The text in lang, or the other side when it is empty. */
export function pick(t: Text | undefined | null, lang: Lang): string {
  if (t == null) return '';
  if (typeof t === 'string') return t;
  const v = t[lang] ?? '';
  return v.trim() ? v : (t[lang === 'fr' ? 'en' : 'fr'] ?? '');
}

/** One side only, no fallback: what the editor shows in each column. */
export function side(t: Text | undefined | null, lang: Lang): string {
  if (t == null) return '';
  return typeof t === 'string' ? t : (t[lang] ?? '');
}

/** Writes one side; a shared string becomes { fr, en }. */
export function withSide(t: Text | undefined | null, lang: Lang, value: string): Text {
  const base = t == null ? {} : typeof t === 'string' ? { fr: t, en: t } : { ...t };
  return { ...base, [lang]: value };
}

export const plain = (s: string) => s.replace(/\*\*(.+?)\*\*/g, '$1');

/** « un **mot** » → segments, the bold ones marked. */
export function segments(s: string): { t: string; b: boolean }[] {
  return s.split(/\*\*(.+?)\*\*/g).map((t, i) => ({ t, b: i % 2 === 1 })).filter((x) => x.t);
}

/** Texts with one side written and the other empty (name and contact details aside). */
export function missing(tree: CvTree, to: Lang): number {
  const from: Lang = to === 'en' ? 'fr' : 'en';
  let n = 0;
  const count = (t: Text | undefined) => {
    if (t && typeof t === 'object' && !(t[to] ?? '').trim() && (t[from] ?? '').trim()) n++;
  };
  count(tree.header.title);
  count(tree.summary);
  for (const s of tree.sections) {
    count(s.title);
    for (const i of s.items) {
      for (const f of ['title', 'date', 'where', 'text', 'name', 'label', 'school', 'degree', 'place'] as const) count(i[f]);
      i.bullets?.forEach((b) => count(b.text));
      i.terms?.forEach(count);
    }
  }
  return n;
}

export const isBlank = (t: Text | undefined) => !pick(t, 'fr').trim() && !pick(t, 'en').trim();

export const rid = () => Math.random().toString(16).slice(2, 12).padEnd(10, '0');

export const clone = <T>(v: T): T => JSON.parse(JSON.stringify(v)) as T;

export const SECTION_LABELS: Record<SectionType, string> = {
  jobs: 'Expériences', projects: 'Projets', education: 'Formation', skills: 'Compétences', lines: 'Lignes',
  bullets: 'Liste', paragraph: 'Paragraphe',
};

/** A draft of the CV from the profile, before the AI writes it (S24): the profile's words, one language. */
export function draft(p: ProfileDoc, name: string, email: string, lang: Lang): CvTree {
  const t = (s: string): Text => (s ? { [lang]: s } : '');
  const freelance = (e: Entry) => e.type === 'freelance' || e.type === 'client';
  const items = (kind: EntryKind, which = (e: Entry) => e.kind === kind && !freelance(e)): CvItem[] => p.entries.filter(which).map((e) => kind === 'education'
    ? { id: e.id, degree: t(e.title), school: e.org, place: e.place, date: e.dates }
    : {
      id: e.id, [kind === 'job' ? 'title' : 'name']: t(e.title),
      where: kind === 'job' && e.org && e.place ? `${e.org} · ${e.place}` : e.org || e.place, date: e.dates,
      bullets: (e.bullets.length ? e.bullets : e.text ? [e.text] : []).map((b) => ({ id: rid(), text: t(b) })), terms: e.tools,
    });
  const sections: CvSection[] = [];
  const add = (id: string, type: SectionType, fr: string, en: string, list: CvItem[]) => {
    if (list.length) sections.push({ id, type, title: { fr, en }, items: list });
  };
  // As the server writes it: freelance work has its own title, first when the person has never been employed
  const employed = p.entries.some((e) => e.type === 'employment');
  if (!employed) add('freelance', 'jobs', 'Missions freelance', 'Freelance work', items('job', freelance));
  add('experience', 'jobs', 'Expériences', 'Experience', items('job'));
  if (employed) add('freelance', 'jobs', 'Missions freelance', 'Freelance work', items('job', freelance));
  add('projects', 'projects', 'Projets', 'Projects', items('project'));
  add('education', 'education', 'Formation', 'Education', items('education'));
  const groups = new Map<string, string[]>();
  p.skills.filter((s) => s.onCv).forEach((s) => groups.set(s.group, [...(groups.get(s.group) ?? []), s.name]));
  add('skills', 'skills', 'Compétences', 'Skills', [...groups].map(([g, names]) => ({
    id: rid(), label: g ? t(g) : { fr: 'Compétences', en: 'Skills' }, terms: names,
  })));
  add('languages', 'lines', 'Langues', 'Languages', p.languages.map((l) => ({
    id: rid(), text: l.level ? `${l.name} : ${levelLabel(l.level)}` : l.name,
  })));
  return {
    design: designOf({}),
    header: { name, title: t(p.target), email, phone: '', location: p.city, links: p.links.filter((l) => l.onCv).map((l) => ({ id: l.id, label: l.label, url: l.url })) },
    summary: '', footnote: '', sections, hidden: {},
  };
}
