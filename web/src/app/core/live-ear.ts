import { Events, Figures, Listener } from './ear';
import { connect, Door, Line, LiveMessage } from './live';
import { Mic, Sound } from './mic';
import { SpeechLang } from './speech';

/** The filler words counted in the figures: the same as the nextrole server's (whisper/server.py). */
const FILLERS: Record<SpeechLang, string[]> = {
  fr: ['euh', 'heu', 'hum', 'bah', 'en fait', 'du coup', 'genre'],
  en: ['um', 'uh', 'er', 'erm', 'you know', 'basically'],
  ar: ['يعني', 'أمم', 'أممم', 'ممم', 'إيه', 'هاكا', 'أه'],
};

/** The sound of one stretch of an answer, from a start to an end. */
interface Stretch {
  ear: LiveEar;
  /** Not sent yet: the connection opens, or the stretch before is being closed. */
  sound: Int16Array[];
  sent: boolean;
  /** The candidate has stopped; closing: Gemini knows it. */
  over: boolean;
  closing: boolean;
  done: () => void;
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
  private readonly off: () => void;

  /** @param failed Gemini does not answer any more */
  constructor(readonly mic: Mic, private readonly door: () => Promise<Door>, public failed: () => void) {
    this.off = mic.listen((s) => this.take(s));
  }

  /** Opens the connection in advance. */
  open(): void {
    void this.connect();
  }

  /** Starts to write down what is said; from: tenths of a second already heard that belong to it. */
  begin(ear: LiveEar, from = 0): void {
    if (this.closed) return;
    this.stretches.push({ ear, sound: from ? this.recent.slice(-from) : [], sent: false, over: false, closing: false, done: () => undefined });
    this.pump();
  }

  /** The end of what was said; resolves once its last words are there. */
  end(ear: LiveEar): Promise<void> {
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
    if (words) s.ear.write(words);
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
  private readonly spans: [number, number][] = [];
  /** When the candidate spoke over the AI: their first words are in the last second of sound. */
  private cutAt = 0;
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
    // Somebody speaks already (over the AI): the last second of sound holds their first words.
    const already = voice || performance.now() - this.cutAt < 1500;
    if (already) this.wake();
    this.line.begin(this, already ? 8 : 0);
  }

  hold(on: boolean): void {
    if (on === this.held || this.closed) return;
    if (on) {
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
  }

  async flush(): Promise<void> {
    if (!this.writing) return;
    this.writing = false;
    await this.line.end(this);
  }

  close(): void {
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
      // While the AI speaks: 0.4 s of a clear voice cuts in.
      this.run = Math.max(0, this.run + (level > limit * 2 ? 1 : -1));
      if (this.run >= 4) {
        this.cutAt = performance.now();
        this.setGuard(false);
        this.on.voice?.();
      }
      return;
    }
    if (!this.writing) return;
    this.on.level?.(level);
    if (level < limit) return;
    this.lastVoice = this.now();
    if (this.lastVoice - this.lastWord < 2500) this.mark(this.lastVoice - 100, this.lastVoice);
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
