import { Events, Figures, Listener } from './ear';
import { connect, Door, Line, LiveMessage } from './live';
import { Mic, Sound } from './mic';
import { SpeechLang } from './speech';

/** The filler words counted in the figures: the same as the nextrole server's (whisper/server.py). */
const FILLERS: Record<SpeechLang, string[]> = {
  fr: ['euh', 'heu', 'hum', 'bah', 'en fait', 'du coup', 'genre'],
  en: ['um', 'uh', 'er', 'erm', 'you know', 'basically'],
  it: ['ehm', 'ehmm', 'cioè', 'tipo', 'allora', 'insomma'],
  es: ['eh', 'em', 'este', 'o sea', 'pues', 'bueno'],
  de: ['äh', 'ähm', 'hm', 'halt', 'sozusagen', 'also'],
  ar: ['يعني', 'أمم', 'أممم', 'ممم', 'إيه', 'هاكا', 'أه'],
};

/**
 * A pause this long after some voice closes the stretch, and a new one starts at once: in one long stretch with pauses,
 * Google lost the end of answers, in French and in Arabic; cut at the pauses, it wrote them whole (tried on 2026-12-05).
 */
const SPLIT = 1000;

/** Words that say nothing yet, as {@link tokens} writes them: « oui », « d'accord », a hesitation. */
const NODS = new Set(['oui', 'ouais', 'ok', 'okay', 'accord', 'hum', 'hmm', 'mmh', 'mm', 'mhm', 'euh', 'heu', 'ah', 'oh', 'eh', 'bon', 'bien',
  'tres', 'merci', 'yes', 'yeah', 'yep', 'right', 'uh', 'um', 'thanks', 'thank', 'نعم', 'اه', 'ايه', 'اي', 'باهي', 'يعيشك', 'مم', 'اوكي', 'واه']);

/** The words of a text, to compare them: small letters without accents, nor Arabic vowels and hamza; « d'accord » is « d », « accord ». */
const tokens = (text: string): string[] =>
  text.toLowerCase().normalize('NFD').replace(/[\p{M}ـ]/gu, '').replace(/ة/g, 'ه').replace(/ى/g, 'ي').match(/[\p{L}\p{N}]+/gu) ?? [];

/** The same word, or nearly: another ending (« projets »), or one letter more, less or other in a long word (« parlez »). */
const near = (a: string, b: string): boolean => {
  if (a === b) return true;
  if (a.length < 4 || b.length < 4) return false;
  if (Math.abs(a.length - b.length) <= 3 && (a.startsWith(b) || b.startsWith(a))) return true;
  if (a.length < 5 || b.length < 5 || Math.abs(a.length - b.length) > 1) return false;
  let i = 0;
  while (i < a.length && a[i] === b[i]) i++;
  return a.slice(i + 1) === b.slice(i + 1) || a.slice(i) === b.slice(i + 1) || a.slice(i + 1) === b.slice(i);
};

/**
 * Whether a word written is one of the AI's: the same word or nearly, or a piece of its words written together
 * (« micro-service » for its « microservices », heard back on 2026-12-05).
 */
const aiWords = (ai: string): ((w: string) => boolean) => {
  const mine = tokens(ai);
  const joined = mine.join('');
  return (w) => (w.length >= 4 && joined.includes(w)) || mine.some((m) => near(w, m));
};

/**
 * Somebody else than the AI speaks: among the last words written, two at least, and half, are neither words the AI is
 * saying (its voice heard back from a loudspeaker) nor « oui », « d'accord ».
 */
export function overAi(heard: string, ai: string): boolean {
  const isAi = aiWords(ai);
  const said = tokens(heard).filter((w) => w.length > 1 && !NODS.has(w)).slice(-6);
  const other = said.filter((w) => !isAi(w)).length;
  return other >= 2 && other * 2 >= said.length;
}

/** A word at least that is neither the AI's nor « oui », « d'accord »: somebody may be starting to speak. */
const someone = (heard: string, ai: string): boolean => {
  const isAi = aiWords(ai);
  return tokens(heard).some((w) => w.length > 1 && !NODS.has(w) && !isAi(w));
};

/**
 * What was written after the AI's own words at the start (its voice heard back): two of them at least, or all, are left
 * out. Words of two letters decide nothing: Google cuts the AI's words its own way (« لي » of its « احكيلي »).
 */
export function afterAi(heard: string, ai: string): string {
  const isAi = aiWords(ai);
  let cut = 0;
  let count = 0;
  for (const m of heard.matchAll(/[\p{L}\p{N}\p{M}]+/gu)) {
    const w = tokens(m[0]).join('');
    if (w.length < 2 || (w.length < 3 && !isAi(w))) continue;
    if (!isAi(w)) return count >= 2 ? heard.slice(cut).replace(/^[^\p{L}\p{N}]+/u, '') : heard;
    count++;
    cut = m.index + m[0].length;
  }
  return count ? '' : heard;
}

/** Where the words of a stretch go: an answer ({@link LiveEar}), or a sound over the AI ({@link Watch}). */
interface Sink {
  write(words: string): void;
  settle(): void;
}

/** The sound of one stretch of an answer, from a start to an end. */
interface Stretch {
  ear: Sink;
  /** Not sent yet: the connection opens, or the stretch before is being closed. */
  sound: Int16Array[];
  sent: boolean;
  /** The candidate has stopped; closing: Gemini knows it. */
  over: boolean;
  closing: boolean;
  done: () => void;
  /** It started while the AI spoke: these words of the AI, heard back at its start, are not the answer. */
  skip?: string;
}

/**
 * A sound while the AI speaks, written down by Google. It stops the AI only once it holds words that the AI is not
 * saying: the AI's own voice from a loudspeaker, a door or a fan say nothing else (user, 2026-12-05: the AI stopped
 * talking while nobody spoke). « Oui » or « d'accord » alone do not stop it either.
 */
class Watch implements Sink {
  words = '';
  /** The AI's words while it was written: all of them, one turn after the other. */
  seen = '';
  private readonly texts: string[] = [];
  heard = false;
  /** An answer took it over, or it was nothing. */
  done = false;

  /**
   * @param since when the sound started
   * @param cut it starts again in the middle of a sound: its first word may be a piece of the AI's word, and says nothing
   */
  constructor(private readonly found: () => void, private readonly ai: () => string, readonly since = performance.now(), private readonly cut = false) {
    this.look();
  }

  write(words: string): void {
    this.words = words.trim();
    this.look();
    const heard = this.cut ? this.words.replace(/^[^\p{L}\p{N}]*[\p{L}\p{N}\p{M}]+/u, '') : this.words;
    if (this.heard || this.done || !overAi(heard, this.seen)) return;
    this.heard = true;
    this.found();
  }

  /** The AI's words grow while it speaks; a new turn of the AI comes after the words before. */
  private look(): void {
    const a = this.ai();
    const last = this.texts.at(-1) ?? '';
    if (!a || last.startsWith(a)) return;
    if (a.startsWith(last)) this.texts[Math.max(0, this.texts.length - 1)] = a;
    else this.texts.push(a);
    this.seen = this.texts.join(' ');
  }

  settle(): void {
    // Its words are only read while it is written.
  }
}

const base64 = (pcm: Int16Array): string => {
  const bytes = new Uint8Array(pcm.buffer, pcm.byteOffset, pcm.byteLength);
  let out = '';
  for (const b of bytes) out += String.fromCharCode(b);
  return btoa(out);
};

/**
 * The connection of a call to Gemini's speech recognition. The answers follow each other on it; the sound waits here
 * while it opens, or while the answer before is being closed, so that no word is lost.
 */
export class EarLine {
  private line: Line | null = null;
  private opening = false;
  private tries = 0;
  private closed = false;
  private stretches: Stretch[] = [];
  /** The last second: the first words of somebody who speaks over the AI. */
  private recent: Int16Array[] = [];
  /** The sound over the AI being written down: one at a time for the call. */
  private watcher: Watch | null = null;
  private readonly off: () => void;

  /** @param failed Gemini does not answer any more */
  constructor(readonly mic: Mic, private readonly door: () => Promise<Door>, public failed: () => void) {
    this.off = mic.listen((s) => this.take(s));
  }

  /** Opens the connection in advance. */
  open(): void {
    void this.connect();
  }

  /**
   * Starts to write down what is said; from: tenths of a second already heard that belong to it; skip: the AI's words,
   * heard back at its start.
   */
  begin(ear: Sink, from = 0, skip?: string): void {
    if (this.closed) return;
    this.stretches.push({ ear, sound: from ? this.recent.slice(-from) : [], sent: false, over: false, closing: false, done: () => undefined, skip });
    this.pump();
  }

  /**
   * Writes down a sound over the AI, from its last tenths of a second (see {@link Watch}); null while another one is.
   * @param from tenths of a second already heard that belong to it
   * @param since when the sound started
   */
  watch(found: () => void, ai: () => string, from = 8, since = performance.now() - 400, cut = false): Watch | null {
    if (this.watcher || this.closed) return null;
    const w: Watch = new Watch(() => {
      // No answer took it over (the call did not stop the AI): it is forgotten.
      setTimeout(() => this.unwatch(w), 2000);
      found();
    }, ai, since, cut);
    this.watcher = w;
    this.begin(w, from);
    return w;
  }

  /** The sound over the AI was nothing, or the AI stopped: it is forgotten, unless an answer took it over. */
  unwatch(w: Watch): void {
    if (this.watcher !== w) return;
    this.watcher = null;
    w.done = true;
    const i = this.stretches.findIndex((s) => s.ear === w);
    if (i < 0 || this.stretches[i].sent) return void this.end(w);
    this.stretches.splice(i, 1);
    this.pump();
  }

  /**
   * An answer starts during a sound over the AI: that sound is its start, without the AI's own words ('taken'). A sound
   * that only gave the AI's words is forgotten, but the answer starts with its last tenths of a second, without the AI's
   * words ('echo'): somebody may have started under the AI's voice. null: no sound over the AI.
   */
  adopt(ear: Sink): 'taken' | 'echo' | null {
    const w = this.watcher;
    const s = w && this.stretches.find((x) => x.ear === w);
    if (!w || !s) return null;
    if (!w.heard && w.words && !afterAi(w.words, w.seen)) {
      this.unwatch(w);
      this.begin(ear, 10, w.seen);
      return 'echo';
    }
    this.watcher = null;
    w.done = true;
    s.ear = ear;
    s.skip = w.seen;
    if (s === this.stretches[0] && w.words) ear.write(afterAi(w.words, w.seen));
    return 'taken';
  }

  /** The end of what was said; resolves once its last words are there. */
  end(ear: Sink): Promise<void> {
    const s = this.stretches.find((x) => x.ear === ear && !x.over);
    if (!s) return Promise.resolve();
    s.over = true;
    return new Promise((resolve) => {
      s.done = resolve;
      this.pump();
    });
  }

  close(): void {
    this.closed = true;
    this.watcher = null;
    this.off();
    this.line?.close();
    this.line = null;
    this.stretches.splice(0).forEach((s) => s.done());
  }

  private take(sound: Sound): void {
    this.recent.push(sound.pcm);
    if (this.recent.length > 10) this.recent.shift();
    const s = this.stretches.at(-1);
    if (!s || s.over) return;
    s.sound.push(sound.pcm);
    this.pump();
  }

  private pump(): void {
    const s = this.stretches[0];
    if (!s) return;
    if (!this.line || (this.line.old() && !s.sent)) return void this.connect();
    if (!s.sound.length && !(s.over && s.sent)) {
      if (s.over) this.finish(s);
      return;
    }
    if (!s.sent) this.line.send({ realtimeInput: { activityStart: {} } });
    s.sent = true;
    for (const pcm of s.sound.splice(0)) this.line.send({ realtimeInput: { audio: { data: base64(pcm), mimeType: 'audio/pcm;rate=16000' } } });
    if (!s.over || s.closing) return;
    s.closing = true;
    this.line.send({ realtimeInput: { activityEnd: {} } });
    // Gemini always says when it has finished; otherwise the words so far are the answer.
    setTimeout(() => this.finish(s), 4000);
  }

  private finish(s: Stretch): void {
    if (this.stretches[0] !== s) return;
    this.stretches.shift();
    s.ear.settle();
    s.done();
    this.pump();
  }

  private hear(m: LiveMessage): void {
    const s = this.stretches[0];
    if (!s) return;
    const words = m.serverContent?.inputTranscription?.text ?? m.serverContent?.interimInputTranscription?.text;
    if (words) s.ear.write(s.skip ? afterAi(words, s.skip) : words);
    if (m.voiceActivity?.type === 'ACTIVITY_END' && s.closing) this.finish(s);
  }

  private async connect(): Promise<void> {
    if (this.opening || this.closed) return;
    this.opening = true;
    this.line?.close();
    this.line = null;
    try {
      const line = await connect(await this.door(), (m) => this.hear(m), () => this.lost());
      if (this.closed) return line.close();
      this.line = line;
      this.tries = 0;
    } catch {
      if (this.closed) return;
      if (++this.tries >= 3) {
        this.close();
        return this.failed();
      }
      setTimeout(() => void this.connect(), 800 * this.tries);
    } finally {
      this.opening = false;
    }
    if (this.line) this.pump();
  }

  /** Cut in the middle of an answer: its words so far are kept, the rest goes on with a new connection. */
  private lost(): void {
    this.line = null;
    const s = this.stretches[0];
    if (!s?.sent) return;
    s.ear.settle();
    if (s.over) return this.finish(s);
    // The last words were not written yet.
    s.sound = this.recent.slice(-6);
    s.sent = false;
    this.pump();
  }
}

/**
 * Follows an answer with Gemini: its words are written while they are said (half a second later). Like {@link Ear},
 * it never ends the answer: the call decides, from the words and the silence.
 */
export class LiveEar implements Listener {
  private readonly parts: string[] = [];
  private saying = '';
  private closed = false;
  private held = false;
  private guarded = false;
  private writing = false;
  private since = performance.now();
  private spent = 0;
  private firstVoice = 0;
  private lastVoice = 0;
  private lastWord = 0;
  private run = 0;
  private floor = 0.004;
  /** Somebody spoke in the stretch now open: a pause after it closes it. */
  private voiced = false;
  private readonly spans: [number, number][] = [];
  /** When the candidate spoke over the AI: their first words are in the last second of sound. */
  private cutAt = 0;
  /** A sound while the AI speaks, being written down (see {@link Watch}), and the last sound above the room's noise. */
  private watch: Watch | null = null;
  private soundAt = 0;
  /** How loud the sound over the AI usually is (its last levels), and a much louder sound for how long (see {@link louder}). */
  private levels: number[] = [];
  private loud = 0;
  private relatchAt = 0;
  private relatches = 0;
  /** The AI spoke between two parts of the same answer: that time is no pause of the candidate. */
  private breakFrom = 0;
  private readonly breaks: [number, number][] = [];
  private readonly off: () => void;

  constructor(private readonly line: EarLine, private readonly lang: SpeechLang, private readonly on: Events) {
    this.off = line.mic.listen((s) => this.hear(s.level));
  }

  text(): string {
    return [...this.parts, this.saying].filter(Boolean).join(' ');
  }

  quiet(): number {
    // A sound that gives no word for two seconds and a half is the noise of the room.
    return Math.max(0, this.now() - Math.max(this.lastWord, Math.min(this.lastVoice, this.lastWord + 2500)));
  }

  busy(): boolean {
    return this.lastVoice > this.lastWord && this.now() - this.lastVoice < 900;
  }

  seconds(): number {
    return this.firstVoice ? (this.now() - this.firstVoice) / 1000 : 0;
  }

  /** Listens. voice: somebody is already speaking (over the AI): their first words belong to the answer. */
  start(voice = false): void {
    if (this.writing || this.closed) return;
    this.setGuard(false);
    this.held = false;
    this.writing = true;
    this.watch = null;
    // Somebody speaks already (over the AI): their first words are being written down (see Watch), or are in the last
    // second of sound.
    const taken = this.line.adopt(this);
    const already = taken === 'taken' || voice || performance.now() - this.cutAt < 1500;
    if (already) this.wake();
    if (!taken) this.line.begin(this, already ? 8 : 0);
    this.voiced = already;
  }

  hold(on: boolean): void {
    if (on === this.held || this.closed) return;
    if (on) {
      this.unwatch();
      this.spent = this.now();
      this.held = true;
      void this.flush();
      this.on.level?.(0);
    } else {
      this.since = performance.now();
      this.held = false;
      if (!this.guarded) this.start();
    }
  }

  wake(): void {
    this.lastVoice = this.lastWord = this.now();
  }

  guard(on: boolean): void {
    if (on) void this.flush();
    this.setGuard(on);
    this.run = 0;
    if (!on && !this.held) this.start();
    // A sound over the AI that no answer took over is forgotten.
    this.unwatch();
  }

  async flush(): Promise<void> {
    if (!this.writing) return;
    this.writing = false;
    await this.line.end(this);
  }

  close(): void {
    this.unwatch();
    this.closed = true;
    this.off();
    void this.flush();
  }

  figures(): Figures {
    const text = this.text();
    const lower = text.toLowerCase();
    const fillers: Record<string, number> = {};
    for (const f of FILLERS[this.lang]) {
      const n = lower.split(new RegExp(`(?<![\\p{L}\\p{N}'’])${f}(?![\\p{L}\\p{N}'’])`, 'u')).length - 1;
      if (n) fillers[f] = n;
    }
    if (!this.spans.length) return { seconds: 0, fillers };
    const lost = (a: number, b: number) => this.breaks.reduce((n, [x, y]) => n + Math.max(0, Math.min(b, y) - Math.max(a, x)), 0);
    const gaps = this.spans.slice(1).map((s, i) => (s[0] - this.spans[i][1] - lost(this.spans[i][1], s[0])) / 1000);
    const long = gaps.filter((g) => g >= 3);
    const seconds = (this.spans.at(-1)![1] - this.spans[0][0] - lost(this.spans[0][0], this.spans.at(-1)![1])) / 1000;
    const speech = Math.max(0.1, seconds - gaps.filter((g) => g >= 1).reduce((a, b) => a + b, 0));
    const round = (v: number) => Math.round(v * 10) / 10;
    return {
      seconds: round(seconds), speechSeconds: round(speech), wpm: Math.round((text.split(/\s+/).length / speech) * 60),
      pauses: long.length, longestPause: long.length ? round(Math.max(...long)) : 0, fillers,
    };
  }

  // ---------------------------------------------------------------- for the connection

  /** The words of this stretch, from its start. */
  write(words: string): void {
    const text = words.trim();
    if (this.closed || text === this.saying) return;
    // New words, not only a comma or a capital: they were said about half a second ago. Once the answer is closing, the
    // words only change their spelling (« 2 » becomes « deux »): that is no new time of speaking.
    if (this.writing && text.replace(/[^\p{L}\p{N}]/gu, '').length > this.saying.replace(/[^\p{L}\p{N}]/gu, '').length) {
      const said = this.now() - 450;
      this.lastWord = Math.max(this.lastWord, said);
      this.firstVoice ||= said - 400;
      this.mark(said - 300, said);
    }
    this.saying = text;
    this.on.heard?.(this.text());
  }

  /** The stretch is over: its words do not change any more. */
  settle(): void {
    if (this.saying) this.parts.push(this.saying);
    this.saying = '';
  }

  // ---------------------------------------------------------------- the level of the microphone

  private now(): number {
    return this.held ? this.spent : this.spent + performance.now() - this.since;
  }

  private hear(level: number): void {
    if (this.held || this.closed) return;
    this.floor = level < this.floor ? this.floor * 0.5 + level * 0.5 : Math.min(0.02, this.floor + (level - this.floor) * 0.008);
    const limit = Math.max(0.01, Math.min(0.045, this.floor * 3));
    if (this.guarded) {
      // While the AI speaks: 0.4 s of a clear sound is written down; it stops the AI only once words come that the AI is
      // not saying (see Watch). 0.8 s without sound, or 8 s without such words, and it is forgotten.
      const t = performance.now();
      if (level > limit) this.soundAt = t;
      this.run = Math.max(0, this.run + (level > limit * 2 ? 1 : -1));
      if (this.watch?.done) this.watch = null;
      if (this.watch && (t - this.soundAt > 800 || t - this.watch.since > 8000)) {
        this.unwatch();
        this.run = 0;
      } else if (!this.watch && this.run >= 4) {
        this.watch = this.line.watch(() => this.spoken(), () => this.on.ai?.() ?? '');
        this.levels = [level];
        this.loud = this.relatches = 0;
      } else if (this.watch && !this.watch.heard) {
        this.louder(level, limit, t);
      }
      return;
    }
    if (!this.writing) return;
    this.on.level?.(level);
    if (level < limit) {
      if (this.voiced && this.now() - this.lastVoice >= SPLIT) this.split();
      return;
    }
    this.lastVoice = this.now();
    this.voiced = true;
    if (this.lastVoice - this.lastWord < 2500) this.mark(this.lastVoice - 100, this.lastVoice);
  }

  /**
   * The AI has just stopped: is somebody still speaking over its last words? Yes once a word comes that is not the AI's
   * (half a second to a second and a half: Google writes that late), no when the sound stops or only gives the AI's words.
   */
  speaking(): Promise<boolean> {
    if (!this.watch || this.watch.done) return Promise.resolve(false);
    const from = performance.now();
    return new Promise((resolve) => {
      const check = setInterval(() => {
        // The sound being written may start again from a louder voice (see louder).
        const w = this.watch;
        const yes = !!w && (w.heard || someone(w.words, w.seen));
        if (!yes && w && !w.done && performance.now() - from < 1500) return;
        clearInterval(check);
        resolve(yes);
      }, 100);
    });
  }

  /**
   * Google writes the first voice of a stretch and keeps to it (tests of 2026-12-05): the AI's voice from a loudspeaker,
   * then somebody over it, gives the AI's words only. So once the sound being written gives only the AI's words, a sound
   * 1.6 times as loud as usual for 0.3 s (somebody near the microphone) starts a new stretch, from them.
   */
  private louder(level: number, limit: number, t: number): void {
    const w = this.watch!;
    const usual = [...this.levels].sort((a, b) => a - b)[this.levels.length >> 1];
    const loud = level > usual * 1.6 && level > limit * 2;
    this.loud = loud ? this.loud + 1 : Math.max(0, this.loud - 1);
    if (!loud && level > limit) {
      this.levels.push(level);
      if (this.levels.length > 15) this.levels.shift();
    }
    if (this.loud < 3 || !w.words || someone(w.words, w.seen) || t - this.relatchAt < 1500 || this.relatches >= 3) return;
    this.relatchAt = t;
    this.relatches++;
    this.loud = 0;
    this.line.unwatch(w);
    this.watch = this.line.watch(() => this.spoken(), () => this.on.ai?.() ?? '', 6, t - 300, true);
  }

  /** Somebody speaks over the AI: the call decides what to do (it stops the AI, or not), from when they started. */
  private spoken(): void {
    if (!this.guarded || this.closed) return;
    this.cutAt = performance.now();
    this.setGuard(false);
    this.run = 0;
    this.on.voice?.(this.watch?.since);
  }

  /** Forgets the sound over the AI; once it held somebody's words, another ear may still take it over (the line forgets it later). */
  private unwatch(): void {
    if (this.watch && !this.watch.heard) this.line.unwatch(this.watch);
    this.watch = null;
  }

  /** A pause: what was said so far is closed, so that Google writes it for good; the next words go to a new stretch. */
  private split(): void {
    this.voiced = false;
    void this.line.end(this);
    this.line.begin(this);
  }

  private setGuard(on: boolean): void {
    if (on === this.guarded) return;
    if (on && this.firstVoice) this.breakFrom = this.now();
    if (!on && this.breakFrom) {
      this.breaks.push([this.breakFrom, this.now()]);
      this.breakFrom = 0;
    }
    this.guarded = on;
  }

  /** Somebody was speaking: pauses shorter than half a second are part of speaking. */
  private mark(from: number, to: number): void {
    const last = this.spans.at(-1);
    if (last && from - last[1] < 500) last[1] = Math.max(last[1], to);
    else this.spans.push([Math.max(0, from), to]);
  }
}
