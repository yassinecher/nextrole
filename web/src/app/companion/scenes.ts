// What Mino wants to do: short scenes made of steps. The engine (mino.ts) scores them by mood,
// by the part of the page and by what he just did, then draws one at random. From the approved canvas (version 2).

export type Mood = 'energie' | 'curiosite' | 'malice' | 'fatigue';

export interface Step {
  /** Walk to (px from his rock, out: off the screen, anchor: where his scene stands); run, fly or roll to go faster. */
  go?: number | 'out' | 'anchor';
  at?: number;
  from?: 'right';
  run?: 1;
  fly?: 1;
  roll?: 1;
  pose?: string;
  face?: string;
  prop?: string;
  /** -1 to 1, or c: he follows the cursor. */
  look?: number | 'c';
  lookY?: number;
  /** How long, in ms: [min, max]. */
  d?: number | [number, number];
  /** A step that can be interrupted, then taken up again. */
  hold?: 1;
  rest?: 1;
  lift?: number | [number, number];
  gag?: string;
  bubble?: string;
  amt?: 1 | -1 | 2;
  flip?: 1;
  dir?: 1 | -1;
  /** His corner: draw (env) or erase (-env) its object, set or ramp its state (lantern lit, letter in the box, door open). */
  env?: string;
  envSet?: number;
  envTo?: number;
  envBy?: number;
  growBy?: number;
  hide?: 1;
}

export interface Beh {
  id: string;
  steps: Step[];
  w?: number;
  small?: 1;
  big?: 1;
  /** Pause before it can come again, in s. */
  cd?: number;
  mood?: Partial<Record<Mood, number>>;
  /** Parts of the page where he wants it more (x3.2) and elsewhere less (x0.3). */
  ctx?: string[];
  only?: string[];
  /** The object of his corner it needs (or the cursor), and its state. */
  need?: string;
  envMin?: number;
  envMax?: number;
  trig?: string;
  rest?: 1;
  redraw?: string;
}

export const MOODS: Mood[] = ['energie', 'curiosite', 'malice', 'fatigue'];
/** Off the screen, on the right (px from his rock). */
export const OUT = 140;
// his corner, in page pixels from his rock: the object stands on the page side, he uses it from USEX
export const ITEMX = -68;
export const USEX = -48;
const WATERX = 1;
/** Which object his corner shows for each part of the page (null: keep the one he has). */
export const CORNER: Record<string, string | null> = {
  hero: 'lanterne', profil: 'chevalet-portrait', offres: 'boite', candidature: 'boite', salle: 'pied', entretien: 'porte',
  demo: 'chevalet-play', promesses: null, coach: 'chevalet-lignes', fin: 'lanterne',
  coachpage: 'chevalet-lignes', aide: 'livres', apropos: 'chevalet-portrait', confid: 'livres', connexion: 'lanterne', perdu: 'panneau',
  progres: 'chevalet-lignes', etranger: 'panneau',
};
// state of a freshly drawn object: unlit lantern, a letter waiting in the box, closed door
export const START: Record<string, number> = { lanterne: 0, boite: 1, porte: 0, panneau: 0 };
// the sprout by his rock grows as the visitor reads down the home page (0 to 4), and never shrinks
export const GROW: Record<string, number> = { hero: 0.6, profil: 1, offres: 1.5, candidature: 2, salle: 2.5, entretien: 3, demo: 3, promesses: 4, coach: 4, fin: 4 };
/** The parts of the home page, in reading order, by the element that starts them. Before the first one: hero. */
export const ZONES: [string, string][] = [
  ['#parcours', 'profil'], ['[aria-labelledby="h-c2"]', 'offres'], ['[aria-labelledby="h-c3"]', 'candidature'], ['[aria-labelledby="h-c4"]', 'salle'],
  ['[aria-labelledby="h-c5"]', 'entretien'], ['#demo', 'demo'], ['.prm', 'promesses'], ['[aria-label="Pour les coachs"]', 'coach'], ['.epi', 'fin'],
];
/** The other public pages, by address. */
export const PAGE_CTX: Record<string, string> = {
  '/devenir-coach': 'coachpage', '/aide': 'aide', '/a-propos': 'apropos', '/confidentialite': 'confid',
};
/** The pages of the three spaces, by section: the word after /app, /pro or /admin. Their home and the others: hero. */
export const SECTION_CTX: Record<string, string> = {
  offres: 'offres', entreprises: 'offres', recherche: 'offres',
  candidatures: 'candidature', messages: 'candidature', notifications: 'candidature', support: 'candidature',
  'premiers-pas': 'profil', profil: 'profil', 'mes-cv': 'profil', cv: 'profil', clients: 'profil', comptes: 'profil',
  'entretien-de-depart': 'entretien', entrainement: 'salle', seances: 'salle',
  progresser: 'progres', metiers: 'progres', revenus: 'progres', consommation: 'progres', visiteurs: 'progres', forfaits: 'progres',
  coachs: 'coach', reservations: 'coach', agenda: 'coach', programmes: 'coach', exercices: 'coach', avis: 'coach',
  assistant: 'aide', aide: 'aide', journal: 'aide', parametres: 'confid', etranger: 'etranger',
};
// props he holds in big scenes, placed where he stands
export const SCENE: Record<string, number> = { ladder: 1, door: 1, hammock: 1, mirror: 1, rope: 1 };

export const TOAST: Beh = { id: 'toast', trig: 'toast', steps: [{ go: 0, run: 1 }, { pose: 'peek', face: 'calm', lookY: -1, d: [4300, 4300] }, { pose: 'jump', face: 'smile', d: [380, 380] }, { pose: 'stand', d: [400, 600] }] };
export const RETOUR: Beh = { id: 'retour', steps: [{ pose: 'peek', d: [250, 250] }, { pose: 'jump', face: 'grin', d: [380, 380] }, { pose: 'wave', face: 'smile', d: [1200, 1500] }] };
export const DODO: Beh = { id: 'dodo', steps: [{ go: 0 }, { pose: 'sit', d: [500, 700] }] };

const HELLO: Beh = { id: 'salut', trig: 'hello', cd: 90, steps: [{ pose: 'wave', face: 'smile', look: 'c', d: [1500, 2200] }] };
const POKES: Beh[] = [
  { id: 'p-saute', trig: 'poke', steps: [{ pose: 'jump', face: 'o', bubble: '!', d: [450, 450] }, { pose: 'stand', face: 'side', look: 'c', d: [900, 1300] }] },
  { id: 'p-boude', trig: 'poke', steps: [{ pose: 'stand', face: 'flat', flip: 1, d: [1800, 2600] }, { pose: 'stand', face: 'side', flip: 1, look: 'c', d: [700, 900] }] },
  { id: 'p-fuite', trig: 'poke', steps: [{ pose: 'jump', face: 'panic', bubble: '!', d: [350, 350] }, { go: 'out', face: 'panic', run: 1 }, { hide: 1, d: [2500, 5000] }, { go: 0, from: 'right', face: 'side' }] },
];

export const BEHAVIORS: Beh[] = [
  // little things at his rock
  { id: 'regarde', w: 2, small: 1, mood: { curiosite: 1 }, steps: [{ pose: 'stand', look: 1, d: [800, 1300] }, { pose: 'stand', look: -0.7, d: [700, 1200] }, { pose: 'look', face: 'side', look: 1, d: [1300, 2100] }] },
  { id: 'guetteur', w: 1.6, small: 1, mood: { curiosite: 1, energie: 0.5 }, steps: [{ go: 0 }, { pose: 'jump', lift: [0, 14.5], d: [420, 420] }, { pose: 'look', face: 'side', look: 1, lift: 14.5, d: [1800, 3000] }, { pose: 'stand', look: 'c', lift: 14.5, d: [1200, 2200], hold: 1 }, { pose: 'jump', lift: [14.5, 0], d: [420, 420] }, { pose: 'stand', d: [300, 500] }] },
  { id: 'baille', w: 1.2, small: 1, mood: { fatigue: 1.2 }, steps: [{ pose: 'stretch', face: 'yawn', d: [1500, 2100] }, { pose: 'stand', d: [400, 700] }] },
  { id: 'gratte', w: 0.9, small: 1, steps: [{ pose: 'scratch', face: 'confused', bubble: '?', d: [1300, 1900] }] },
  { id: 'jambes', w: 1.2, small: 1, mood: { fatigue: 0.8, energie: -0.4 }, steps: [{ go: 0 }, { pose: 'swing', look: 'c', d: [3000, 6000], hold: 1 }] },
  { id: 'cafe', w: 1.3, small: 1, mood: { energie: -0.5 }, steps: [{ go: 0 }, { pose: 'draw', prop: 'cup', d: [800, 1000] }, { pose: 'drink', prop: 'cup', d: [1800, 2600], hold: 1 }, { pose: 'stand', prop: 'cup', face: 'smile', d: [700, 1100] }, { pose: 'erase', prop: '-cup', d: [600, 800] }] },
  { id: 'oiseau', w: 1.1, cd: 120, mood: { curiosite: 0.6 }, steps: [{ go: 0 }, { pose: 'sit', d: [400, 600] }, { pose: 'sit', prop: 'oiseau-arrive', amt: 1, face: 'o', lookY: -1, d: [1400, 1400] }, { pose: 'sit', prop: 'oiseau', face: 'smile', lookY: -0.8, d: [2500, 5000], hold: 1 }, { pose: 'sit', prop: 'oiseau-part', amt: 1, face: 'o', lookY: -1, d: [1100, 1100] }, { pose: 'wave', face: 'smile', d: [900, 1200] }] },
  { id: 'arrose', w: 1.4, ctx: ['profil', 'offres', 'candidature', 'promesses', 'progres'], cd: 60, steps: [{ go: WATERX }, { pose: 'draw', prop: 'arrosoir', d: [800, 1000] }, { pose: 'water', prop: 'arrosoir', face: 'smile', growBy: 0.3, d: [2200, 3200], hold: 1 }, { pose: 'stand', prop: 'arrosoir', face: 'proud', d: [600, 900] }, { pose: 'erase', prop: '-arrosoir', d: [600, 800] }] },
  { id: 'livre', w: 1.2, ctx: ['profil', 'aide', 'apropos', 'promesses', 'coachpage', 'confid'], mood: { energie: -0.6, curiosite: 0.4 }, steps: [{ go: 0 }, { pose: 'sit', d: [400, 600] }, { pose: 'draw', prop: 'book', face: 'focus', d: [1100, 1300] }, { pose: 'read', prop: 'book', lookY: 1, d: [4000, 7000], hold: 1 }, { pose: 'read', prop: 'book', face: 'smile', lookY: 1, d: [800, 1200] }, { pose: 'erase', prop: '-book', d: [800, 1000] }] },
  { id: 'sieste', w: 0.7, mood: { fatigue: 1.6, energie: -1 }, steps: [{ go: 0 }, { pose: 'sit', d: [600, 900] }, { pose: 'sleep', face: 'sleep', bubble: 'Zzz', d: [6000, 10000], hold: 1 }, { pose: 'stretch', face: 'yawn', d: [1300, 1700] }] },
  // his corner: one scene for each object, so each part of the page has its own
  { id: 'allume', w: 4, ctx: ['hero', 'fin'], need: 'lanterne', envMax: 0.5, cd: 30, steps: [{ go: USEX }, { pose: 'reachup', face: 'focus', envTo: 1, d: [1000, 1300] }, { pose: 'stand', face: 'smile', lookY: -0.6, d: [700, 1000] }, { go: 0 }] },
  { id: 'ciel', w: 1.6, ctx: ['hero', 'fin'], cd: 60, mood: { energie: -0.4 }, steps: [{ go: 0 }, { pose: 'lookup', face: 'smile', lookY: -1, d: [2500, 4500], hold: 1 }, { pose: 'sit', lookY: -0.8, d: [1500, 2500] }] },
  { id: 'peint', w: 3, ctx: ['profil', 'apropos'], need: 'chevalet-portrait', cd: 50, steps: [{ go: USEX }, { pose: 'draw', face: 'focus', d: [2200, 3200], hold: 1 }, { pose: 'stand', face: 'side', look: -0.6, d: [700, 1000] }, { pose: 'draw', face: 'focus', d: [900, 1300] }, { pose: 'stand', face: 'proud', d: [800, 1200] }, { go: 0 }] },
  { id: 'courrier', w: 3, ctx: ['offres', 'candidature'], need: 'boite', envMin: 0.5, cd: 40, mood: { curiosite: 0.8 }, steps: [{ go: USEX }, { pose: 'reach', face: 'o', envTo: 0, d: [700, 900] }, { pose: 'map', prop: 'lettre', face: 'calm', lookY: 0.6, d: [2000, 3200], hold: 1 }, { pose: 'map', prop: 'lettre', face: 'o', bubble: '!', lookY: 0.4, d: [600, 800] }, { pose: 'jump', prop: 'lettre', face: 'grin', d: [450, 450] }, { pose: 'stand', prop: 'lettre', face: 'smile', d: [600, 900] }, { pose: 'erase', prop: '-lettre', d: [500, 700] }, { go: 0 }] },
  { id: 'poste', w: 2.4, ctx: ['candidature', 'offres'], need: 'boite', envMax: 0.5, cd: 50, steps: [{ go: USEX }, { pose: 'draw', prop: 'enveloppe', face: 'focus', d: [900, 1100] }, { pose: 'reach', prop: 'enveloppe', d: [600, 800] }, { pose: 'reach', face: 'smile', envTo: 1, d: [600, 800] }, { pose: 'stand', face: 'proud', d: [800, 1200] }, { go: 0 }] },
  { id: 'repete', w: 3, ctx: ['salle'], need: 'pied', cd: 45, steps: [{ go: USEX }, { pose: 'stand', face: 'focus', d: [500, 700] }, { pose: 'speak', face: 'talk', d: [3500, 6000], hold: 1 }, { pose: 'bow', face: 'proud', d: [900, 1200] }, { go: 0 }] },
  { id: 'toque', w: 3, ctx: ['entretien'], need: 'porte', envMax: 0.5, cd: 60, steps: [{ go: USEX }, { pose: 'tie', gag: 'tie', face: 'focus', d: [1500, 2200] }, { pose: 'stand', gag: 'tie', face: 'proud', d: [500, 700] }, { pose: 'knock', gag: 'tie', d: [900, 1100] }, { pose: 'stand', gag: 'tie', face: 'o', envTo: 1, d: [700, 900] }, { go: ITEMX, gag: 'tie' }, { hide: 1, d: [2500, 4500] }, { pose: 'jump', gag: 'tie', face: 'grin', bubble: '!', d: [450, 450] }, { go: USEX, gag: 'tie', face: 'smile' }, { pose: 'reach', gag: 'tie', face: 'smile', dir: -1, envTo: 0, d: [700, 900] }, { pose: 'stand', gag: 'tie', face: 'proud', d: [800, 1200] }, { go: 0, gag: 'tie' }] },
  { id: 'cinema', w: 3, ctx: ['demo'], need: 'chevalet-play', cd: 40, steps: [{ go: 0 }, { pose: 'sit', d: [500, 700] }, { pose: 'sit', prop: 'cup', face: 'smile', look: 1, d: [5000, 9000], hold: 1 }] },
  { id: 'tableau', w: 3, ctx: ['coach', 'coachpage', 'progres'], need: 'chevalet-lignes', cd: 50, steps: [{ go: USEX }, { pose: 'point', face: 'talk', d: [1800, 2600] }, { pose: 'speak', face: 'talk', d: [1800, 2800], hold: 1 }, { pose: 'draw', face: 'focus', d: [900, 1200] }, { pose: 'point', face: 'smile', d: [900, 1300] }, { go: 0 }] },
  { id: 'pile', w: 3, ctx: ['aide', 'confid'], need: 'livres', cd: 40, steps: [{ go: USEX }, { pose: 'crouch', face: 'focus', d: [900, 1300] }, { pose: 'map', prop: 'book', face: 'focus', lookY: 0.8, d: [2500, 4000], hold: 1 }, { pose: 'map', prop: 'book', face: 'o', bubble: '!', d: [600, 900] }, { pose: 'erase', prop: '-book', d: [600, 800] }, { go: 0 }] },
  { id: 'notes', w: 1.6, ctx: ['coachpage', 'aide', 'confid', 'progres'], steps: [{ go: 0 }, { pose: 'draw', prop: 'notepad', d: [800, 1000] }, { pose: 'write', prop: 'notepad', face: 'focus', lookY: 1, d: [4000, 8000], hold: 1 }] },
  { id: 'telescope', w: 1.2, ctx: ['hero', 'fin', 'apropos', 'etranger'], cd: 60, mood: { curiosite: 1.2 }, steps: [{ pose: 'draw', prop: 'telescope', d: [1000, 1300] }, { pose: 'telescope', prop: 'telescope', face: 'squint', d: [2600, 4200], hold: 1 }, { pose: 'telescope', prop: 'telescope', face: 'o', bubble: '!', d: [900, 1300] }, { pose: 'erase', prop: '-telescope', d: [700, 900] }] },
  { id: 'avion', w: 1.2, ctx: ['candidature', 'offres', 'etranger'], cd: 60, steps: [{ pose: 'draw', prop: 'plane', d: [1000, 1300] }, { pose: 'stand', prop: 'plane', face: 'focus', d: [600, 800] }, { pose: 'throw', prop: 'plane-fly', face: 'grin', amt: 1, d: [1800, 1800] }, { pose: 'look', face: 'smile', look: 1, d: [1000, 1400] }] },
  { id: 'cravate', w: 0.8, ctx: ['entretien'], cd: 90, steps: [{ pose: 'draw', prop: 'mirror', d: [1100, 1300] }, { pose: 'tie', prop: 'mirror', gag: 'tie', face: 'focus', d: [2000, 3000], hold: 1 }, { pose: 'stand', prop: 'mirror', gag: 'tie', face: 'proud', d: [1000, 1400] }, { pose: 'erase', prop: '-mirror', gag: 'tie', d: [700, 900] }, { pose: 'stand', gag: 'tie', face: 'smile', d: [1500, 3000] }] },
  { id: 'panneau', w: 4, only: ['perdu', 'etranger'], need: 'panneau', cd: 20, steps: [{ go: USEX }, { pose: 'reach', face: 'confused', d: [500, 700] }, { pose: 'reach', face: 'o', envBy: 1, d: [1400, 1700] }, { pose: 'look', face: 'confused', bubble: '?', look: 1, d: [1500, 2200] }, { go: 0 }] },
  { id: 'carte', w: 2, only: ['perdu', 'etranger'], steps: [{ pose: 'map', prop: 'map', face: 'confused', bubble: '?', d: [2500, 3500] }, { go: -40, prop: 'map' }, { pose: 'map', prop: 'map', face: 'flat', d: [1500, 2500] }, { go: 10, prop: 'map' }, { pose: 'scratch', face: 'confused', bubble: '?', d: [1200, 1600] }] },
  { id: 'dort', w: 5, only: ['connexion'], steps: [{ go: 0 }, { pose: 'sleep', face: 'sleep', bubble: 'Zzz', d: [30000, 60000] }] },
  // rare big scenes
  { id: 'hamac', w: 0.4, big: 1, cd: 120, mood: { fatigue: 1, malice: 0.4 }, steps: [{ pose: 'draw', prop: 'hammock', face: 'focus', d: [1800, 2200] }, { go: 'anchor', prop: 'hammock' }, { pose: 'hammock', prop: 'hammock', face: 'sleep', bubble: 'Zzz', d: [4000, 7000] }, { pose: 'lying', prop: 'hammock-broken', face: 'panic', bubble: '!', d: [900, 1100] }, { pose: 'lying', prop: 'hammock-broken', face: 'flat', d: [700, 900] }, { pose: 'crouch', prop: 'hammock-broken', face: 'side', look: 'c', d: [700, 1000] }, { pose: 'erase', prop: '-hammock-broken', face: 'side', d: [1000, 1300] }, { pose: 'stand', face: 'proud', d: [700, 1000] }] },
  { id: 'echelle', w: 0.5, big: 1, cd: 120, mood: { energie: 1, curiosite: 0.5 }, steps: [{ pose: 'draw', prop: 'ladder', d: [1400, 1700] }, { go: 'anchor', prop: 'ladder' }, { pose: 'climb', prop: 'ladder', lift: [0, 62], d: [2400, 2900] }, { pose: 'perch', prop: 'ladder', lift: 62, face: 'smile', look: 'c', d: [3000, 6000], hold: 1 }, { pose: 'perch', prop: '-ladder', lift: 62, face: 'o', d: [900, 1100] }, { pose: 'perch', lift: 62, face: 'panic', bubble: '!', d: [700, 900] }, { pose: 'jump', lift: [62, 0], face: 'panic', d: [420, 420] }, { pose: 'crouch', face: 'flat', d: [500, 700] }, { pose: 'stand', face: 'proud', d: [700, 1000] }] },
  { id: 'porte', w: 0.4, big: 1, cd: 150, mood: { malice: 0.6, energie: 0.4 }, steps: [{ pose: 'draw', prop: 'door', d: [1500, 1800] }, { pose: 'knock', prop: 'door', d: [900, 1100] }, { pose: 'stand', prop: 'dooropen', face: 'smile', d: [600, 800] }, { go: 'anchor', prop: 'dooropen' }, { hide: 1, prop: 'dooropen', d: [400, 600] }, { hide: 1, prop: '-door', d: [800, 1000] }, { hide: 1, d: [5000, 11000] }, { go: 0, from: 'right', prop: 'cup', face: 'side', bubble: '♪' }, { pose: 'drink', prop: 'cup', d: [1500, 2200] }, { pose: 'stand', d: [600, 900] }] },
  { id: 'vol', w: 0.5, big: 1, cd: 150, need: 'cursor', mood: { malice: 1.6 }, steps: [{ pose: 'draw', prop: 'cursor', face: 'grin', look: 'c', d: [1200, 1500] }, { pose: 'carry', prop: 'cursor', face: 'grin', d: [500, 700] }, { go: 'out', run: 1, prop: 'cursor', face: 'grin' }, { hide: 1, d: [4000, 9000] }, { go: 0, from: 'right', face: 'side', bubble: '♪' }, { pose: 'stand', face: 'side', look: 'c', d: [900, 1300] }] },
  { id: 'gomme', w: 0.5, big: 1, cd: 180, mood: { malice: 0.6 }, steps: [{ pose: 'erasefoot', face: 'focus', d: [1200, 1500] }, { pose: 'stand', gag: 'nofoot', face: 'o', bubble: '!', d: [800, 1100] }, { pose: 'drawfoot', gag: 'nofoot', face: 'panic', d: [1000, 1300] }, { pose: 'stand', gag: 'bigfoot', face: 'proud', d: [1400, 1900] }] },
  { id: 'chute', w: 0.4, big: 1, cd: 150, mood: { energie: 1 }, steps: [{ go: -26 }, { pose: 'trip', face: 'panic', bubble: '!', d: [350, 350] }, { pose: 'lying', face: 'o', d: [900, 1300] }, { pose: 'crouch', face: 'flat', d: [500, 700] }, { pose: 'stand', face: 'side', look: 'c', d: [800, 1100] }, { go: 0 }] },
  // what the visitor does
  { id: 'lasso', trig: 'still', big: 1, cd: 80, steps: [{ pose: 'draw', prop: 'rope', look: 'c', d: [900, 1100] }, { pose: 'lasso', prop: 'rope', face: 'grin', look: 'c', d: [1800, 2600] }, { pose: 'throw', prop: 'rope-thrown', face: 'focus', look: 'c', d: [700, 900] }, { pose: 'stand', prop: 'rope-thrown', face: 'flat', d: [800, 1100] }, { pose: 'stand', prop: '-rope-thrown', face: 'side', bubble: '♪', d: [1000, 1400] }] },
  { id: 'faux', trig: 'fast', cd: 40, steps: [{ pose: 'write', prop: 'notepad', face: 'focus', d: [1800, 2600] }, { pose: 'write', prop: 'notepad', face: 'side', look: 'c', d: [900, 1200] }, { pose: 'write', prop: 'notepad', face: 'focus', d: [1400, 2200] }] },
  { id: 'parapluie', trig: 'scroll', cd: 30, steps: [{ pose: 'draw', prop: 'umbrella', d: [700, 900] }, { pose: 'umbrella', prop: 'umbrella', face: 'flat', lookY: -1, d: [2500, 3800] }, { pose: 'umbrella', prop: '-umbrella', d: [600, 800] }] },
  HELLO,
  ...POKES,
];
