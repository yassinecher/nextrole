import { holdAudio, holdRecorder, holdRequest } from './audio';
import { SpeechLang, whisperLang } from './speech';
import { unfinished } from './turn';

/** The figures of a spoken answer: words, seconds and silences only. */
export interface Figures {
  seconds: number; speechSeconds?: number; wpm?: number; pauses?: number; longestPause?: number; fillers: Record<string, number>;
}

/** One stretch of sound, from a pause to the next one. */
interface Piece {
  recorder: MediaRecorder; chunks: Blob[]; at: number;
  /** Milliseconds of voice, the loudest moment, and the level at each step ([milliseconds from the start, level]). */
  voice: number; peak: number; levels: [number, number][];
  forget: () => void;
}

/** What the server understood of a piece; spans in seconds from its start. */
interface Heard { at: number; text: string; spans: [number, number][]; fillers: Record<string, number> }

export interface Events {
  level?: (level: number) => void;
  /** More words were understood. */
  heard?: (text: string) => void;
  /** Somebody speaks while the AI does (once, only while guard is on); since: when they started, if known. */
  voice?: (since?: number) => void;
  /** What the AI is saying: heard back from a loudspeaker, it is nobody speaking (Gemini's speech recognition only). */
  ai?: () => string;
  /** A piece could not be sent, even after several tries. */
  failed?: () => void;
}

/** What the call needs from an ear: {@link Ear} (the nextrole server) or LiveEar (Gemini). */
export interface Listener {
  text(): string;
  quiet(): number;
  busy(): boolean;
  seconds(): number;
  hold(on: boolean): void;
  wake(): void;
  guard(on: boolean): void;
  flush(last?: boolean): Promise<void>;
  close(): void;
  figures(): Figures;
  /** The AI has just stopped: is somebody still speaking over its last words? (Gemini's speech recognition only.) */
  speaking?(): Promise<boolean>;
}

const TICK = 50;
/**
 * A pause between two ideas, once there are a few seconds of voice: the sound so far is sent. Whisper reads longer
 * pieces better (measured: fewer wrong words), so a short piece waits for a longer pause.
 */
const PAUSE = 800;
const ENOUGH = 4000;
const BREAK = 1000;

/** A small word that starts a piece, in the middle of a sentence: the speech recognition gives it a capital. */
const SMALL = /^(?:A(?:lors|vec|u|ux)|À|C(?:ar|omme|['’]est|['’]était)|D(?:ans|e|es|u|onc)|E(?:n|t)|J(?:e|['’]ai)|L(?:a|e|es)|M(?:ais)|N(?:ous)|O(?:n|u|ù)|P(?:arce|our|uis)|Qu(?:e|i)|S(?:ur|ans)|U(?:n|ne)|And|But|Because|So|With|Then|The)(?=[\s,])/;

const at = (sorted: number[], part: number) => sorted[Math.floor((sorted.length - 1) * part)];

/**
 * Follows an answer while it is being said: at each small pause, the sound since the last one goes to the
 * nextrole server and comes back as text about a second later. The next piece starts before the previous
 * one ends, so nothing is lost, and nothing here ever ends the answer: the call decides, from the words.
 *
 * The level of the microphone only says when to send. Whether somebody spoke, and when, is the server's word
 * (a small neural model): each piece sets the threshold between the noise of the room and the voice.
 * Only the text is kept; the sound is dropped as soon as it is read.
 */
export class Ear implements Listener {
  private readonly ctx: AudioContext;
  private readonly source: MediaStreamAudioSourceNode;
  private readonly analyser: AnalyserNode;
  private readonly data: Float32Array<ArrayBuffer>;
  private readonly forget: () => void;
  private piece: Piece | null = null;
  private readonly parts: Heard[] = [];
  private queue: Promise<void> = Promise.resolve();
  private waiting = 0;
  private closed = false;
  private held = false;
  private guarded = false;

  // The clock of the answer: it stops during a pause.
  private since = performance.now();
  private spent = 0;
  private tickAt = 0;
  private firstVoice = 0;
  private lastVoice = 0;
  private realVoice = 0;
  private run = 0;
  /** The noise of the room, and the least level taken for a voice. */
  private floor = 0.004;
  private least = 0.01;

  /**
   * @param context what helps to read the next piece, from the words so far: the names that may come, the last sentence
   * @param before the words of this answer that another ear already wrote
   */
  constructor(private readonly stream: MediaStream, private readonly lang: SpeechLang, private readonly context: (text: string) => string,
              private readonly on: Events, private readonly before = '') {
    const Ctx = window.AudioContext ?? (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
    this.ctx = new Ctx();
    if (this.ctx.state === 'suspended') void this.ctx.resume();
    this.source = this.ctx.createMediaStreamSource(stream);
    this.analyser = this.ctx.createAnalyser();
    this.analyser.fftSize = 2048;
    this.source.connect(this.analyser);
    this.data = new Float32Array(this.analyser.fftSize);
    this.forget = holdAudio({ stop: () => this.close() });
    this.piece = this.open();
    this.tick();
  }

  /** Everything understood so far. */
  text(): string {
    return this.parts.reduce((all, p) => {
      // The speech recognition ends each piece with a full stop, even after « parce que ».
      const said = unfinished(all, this.lang) ? all.replace(/[\s.…]+$/, '') : all;
      return said ? `${said} ${/[.!?…]$/.test(said) ? p.text : p.text.replace(SMALL, (w) => w.toLowerCase())}` : p.text;
    }, this.before);
  }

  /** Milliseconds since the last word (0 while somebody speaks). */
  quiet(): number {
    return Math.max(0, this.now() - this.lastVoice);
  }

  /** Some words are still on their way. */
  busy(): boolean {
    return this.waiting > 0 || (this.piece?.voice ?? 0) >= 150;
  }

  /** Seconds since the first word. */
  seconds(): number {
    const first = this.parts[0];
    const from = first ? first.at + first.spans[0][0] * 1000 : this.firstVoice;
    return from ? Math.max(0, (this.now() - from) / 1000) : 0;
  }

  /** Pause and « micro coupé »: nothing is recorded, the clock stops. */
  hold(on: boolean): void {
    if (on === this.held || this.closed) return;
    if (on) {
      void this.cut((this.piece?.voice ?? 0) >= 100, true);
      this.spent = this.now();
      this.held = true;
      this.run = 0;
      this.on.level?.(0);
    } else {
      this.held = false;
      this.since = performance.now();
      this.tickAt = this.now();
      this.piece = this.open();
    }
  }

  /** The silence starts now (after a pause, or when the candidate takes the floor again). */
  wake(): void {
    this.lastVoice = this.realVoice = this.now();
  }

  /**
   * The AI speaks: only a clear voice counts (its own may come back through the loudspeaker). When the AI has
   * finished, what was heard meanwhile is dropped, unless somebody is speaking right now.
   */
  guard(on: boolean): void {
    if (this.guarded && !on && this.run < 2 && this.piece) void this.cut(false);
    this.guarded = on;
    this.run = 0;
  }

  /** Sends what was just said and waits for its words. last: the microphone is not needed after that. */
  async flush(last = false): Promise<void> {
    await this.cut((this.piece?.voice ?? 0) >= 60 || (this.piece?.peak ?? 0) > this.least, last);
    await this.queue;
  }

  /** Stops listening; the words not read yet are dropped. */
  close(): void {
    if (this.closed) return;
    this.closed = true;
    this.forget();
    void this.cut(false, true);
    this.source.disconnect();
    void this.ctx.close();
  }

  figures(): Figures {
    const spans = this.parts.flatMap((p) => p.spans.map(([a, b]) => [p.at / 1000 + a, p.at / 1000 + b]));
    const fillers: Record<string, number> = {};
    for (const p of this.parts) for (const [w, n] of Object.entries(p.fillers)) fillers[w] = (fillers[w] ?? 0) + n;
    if (!spans.length) return { seconds: 0, fillers };
    const gaps = spans.slice(1).map((s, i) => Math.max(0, s[0] - spans[i][1]));
    const long = gaps.filter((g) => g >= 3);
    const seconds = spans.at(-1)![1] - spans[0][0];
    const speech = Math.max(0.1, seconds - gaps.filter((g) => g >= 1).reduce((a, b) => a + b, 0));
    const round = (v: number) => Math.round(v * 10) / 10;
    return {
      seconds: round(seconds), speechSeconds: round(speech), wpm: Math.round((this.parts.map((p) => p.text).join(' ').split(/\s+/).length / speech) * 60),
      pauses: long.length, longestPause: long.length ? round(Math.max(...long)) : 0, fillers,
    };
  }

  // ---------------------------------------------------------------- when to send

  private now(): number {
    return this.held ? this.spent : this.spent + performance.now() - this.since;
  }

  private tick(): void {
    if (this.closed) return;
    setTimeout(() => this.tick(), TICK);
    const p = this.piece;
    if (this.held || !p) return;
    const now = this.now();
    const step = Math.min(250, now - this.tickAt);
    this.tickAt = now;
    // No sound analysis (the browser waits for a tap): the server tells what is in the piece.
    if (this.ctx.state !== 'running') {
      void this.ctx.resume();
      p.peak = 1;
      if (now - p.at >= 4000) void this.cut(true);
      return;
    }
    this.analyser.getFloatTimeDomainData(this.data);
    let sum = 0;
    for (const v of this.data) sum += v * v;
    const level = Math.sqrt(sum / this.data.length);
    if (!this.guarded) this.on.level?.(level);
    this.floor = level < this.floor ? this.floor * 0.7 + level * 0.3 : Math.min(0.02, this.floor + (level - this.floor) * 0.004);
    const limit = Math.max(this.least, Math.min(0.045, this.floor * 3));
    const age = now - p.at;
    p.peak = Math.max(p.peak, level);
    p.levels.push([age, level]);
    if (this.guarded) return this.watch(p, level > limit * 2, age);
    if (level > limit * (this.run ? 0.7 : 1)) {
      // Two steps in a row: a click of the keyboard is not a voice.
      if (++this.run >= 2) {
        p.voice += this.run === 2 ? 2 * step : step;
        this.lastVoice = now;
        this.firstVoice ||= now;
      }
    } else {
      this.run = 0;
    }
    const quiet = now - this.lastVoice;
    if (p.voice >= 150) {
      // A shorter pause may fall inside a word: only for somebody who speaks without a break.
      if ((quiet >= PAUSE && p.voice >= ENOUGH) || quiet >= BREAK || (age >= 9000 && quiet >= 300) || age >= 18000) void this.cut(true);
    } else if (age >= 5000 && !this.run) {
      // Nothing heard here: a true silence is dropped, a murmur is checked by the server.
      void this.cut(p.peak > 0.006);
    }
  }

  /** While the AI speaks: half a second of voice cuts in. Only the last moments are kept, for the first words. */
  private watch(p: Piece, loud: boolean, age: number): void {
    this.run = Math.max(0, this.run + (loud ? 1 : -0.5));
    if (this.run >= 8) {
      this.guarded = false;
      p.voice = this.run * TICK;
      this.lastVoice = this.now();
      this.firstVoice ||= this.lastVoice - p.voice;
      this.on.voice?.();
    } else if (!this.run && age >= 2000) {
      void this.cut(false);
    }
  }

  private open(): Piece {
    const type = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg'].find((t) => MediaRecorder.isTypeSupported(t));
    const recorder = new MediaRecorder(this.stream, type ? { mimeType: type, audioBitsPerSecond: 32000 } : undefined);
    const piece: Piece = { recorder, chunks: [], at: this.now(), voice: 0, peak: 0, levels: [], forget: holdRecorder(recorder) };
    recorder.ondataavailable = (e) => { if (e.data.size) piece.chunks.push(e.data); };
    recorder.start();
    return piece;
  }

  /** Ends the piece; resolves once its sound is in the queue. The next piece has already started (unless last). */
  private cut(send: boolean, last = false): Promise<void> {
    const old = this.piece;
    this.piece = null;
    if (!last && !this.held && !this.closed && this.stream.active) this.piece = this.open();
    if (!old) return Promise.resolve();
    if (send) this.waiting++;
    return new Promise((resolve) => {
      const done = () => {
        old.forget();
        if (send) this.send(old);
        resolve();
      };
      if (old.recorder.state === 'inactive') return done();
      old.recorder.onstop = done;
      old.recorder.stop();
    });
  }

  // ---------------------------------------------------------------- what was said

  private send(piece: Piece): void {
    const blob = new Blob(piece.chunks, { type: piece.recorder.mimeType || 'audio/webm' });
    this.queue = this.queue.then(() => (blob.size < 400 ? undefined : this.read(piece, blob))).finally(() => this.waiting--);
  }

  private async read(piece: Piece, blob: Blob): Promise<void> {
    for (let attempt = 0; attempt < 3 && !this.closed; attempt++) {
      if (attempt) await new Promise((r) => setTimeout(r, 700 * attempt));
      const body = await this.post(blob);
      if (this.closed) return;
      if (body) return this.learn(piece, body);
    }
    if (!this.closed) this.on.failed?.();
  }

  private async post(blob: Blob): Promise<{ text: string; seconds: number; spans: [number, number][] | null; metrics: { fillers?: Record<string, number> } | null } | null> {
    const form = new FormData();
    form.append('audio', blob, blob.type.includes('mp4') ? 'a.mp4' : blob.type.includes('ogg') ? 'a.ogg' : 'a.webm');
    form.append('context', this.context(this.text()));
    const request = holdRequest();
    const late = setTimeout(() => request.abort(), 25000);
    try {
      const xsrf = decodeURIComponent(/(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1] ?? '');
      const r = await fetch(`/api/ai/voice?live=true&lang=${whisperLang(this.lang)}`, {
        method: 'POST', body: form, credentials: 'include', signal: request.signal, headers: { 'X-XSRF-TOKEN': xsrf },
      });
      return r.ok ? await r.json() : null;
    } catch {
      return null;
    } finally {
      clearTimeout(late);
      request.abort();
    }
  }

  private learn(piece: Piece, body: { text: string; seconds: number; spans: [number, number][] | null; metrics: { fillers?: Record<string, number> } | null }): void {
    const text = body.text.trim();
    const spans: [number, number][] = !text ? [] : body.spans?.length ? body.spans : [[0, body.seconds]];
    this.tune(piece, spans);
    if (text) {
      this.parts.push({ at: piece.at, text, spans, fillers: body.metrics?.fillers ?? {} });
      this.realVoice = Math.max(this.realVoice, piece.at + spans.at(-1)![1] * 1000);
    }
    // Nothing said since: the silence started with the last real word, whatever noise came after it.
    if (this.waiting <= 1 && !this.run && !this.busyNow()) this.lastVoice = this.realVoice;
    if (text) this.on.heard?.(this.text());
    else if (!this.parts.length && !this.busyNow()) this.firstVoice = 0;
  }

  /** Somebody speaks in the piece being recorded. */
  private busyNow(): boolean {
    return (this.piece?.voice ?? 0) >= 150;
  }

  /** The server knows when there was a voice: the least level taken for one goes between the noise and the voice. */
  private tune(piece: Piece, spans: [number, number][]): void {
    const said: number[] = [];
    const rest: number[] = [];
    for (const [t, level] of piece.levels) (spans.some(([a, b]) => t >= a * 1000 && t <= b * 1000 + 150) ? said : rest).push(level);
    said.sort((a, b) => a - b);
    rest.sort((a, b) => a - b);
    if (rest.length < 6) return;
    const noise = at(rest, 0.85) * 1.4;
    if (said.length < 6) {
      this.least = Math.max(this.least, Math.min(0.03, noise));
      return;
    }
    const voice = at(said, 0.3);
    this.least = Math.max(0.004, Math.min(0.03, voice * 0.6, Math.max(0.008, Math.sqrt(noise * voice))));
  }
}

/** Two soft notes, for « pensez à conclure »: heard, never in the way. */
export function softSignal(): void {
  const Ctx = window.AudioContext ?? (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  if (!Ctx) return;
  const ctx = new Ctx();
  const forget = holdAudio({ stop: () => void ctx.close() });
  [659, 880].forEach((hz, i) => {
    const at = ctx.currentTime + i * 0.18;
    const note = ctx.createOscillator();
    const volume = ctx.createGain();
    note.frequency.value = hz;
    volume.gain.setValueAtTime(0, at);
    volume.gain.linearRampToValueAtTime(0.05, at + 0.03);
    volume.gain.exponentialRampToValueAtTime(0.0005, at + 0.35);
    note.connect(volume).connect(ctx.destination);
    note.start(at);
    note.stop(at + 0.36);
  });
  setTimeout(() => {
    forget();
    void ctx.close();
  }, 900);
}
