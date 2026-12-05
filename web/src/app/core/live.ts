import { holdAudio } from './audio';

/** Where the browser connects, given by the nextrole server: the address holds a token that works once. */
export interface Door { url: string; model: string }

/** What Gemini Live sends (the fields used here). */
export interface LiveMessage {
  setupComplete?: object;
  /** The connection closes soon: 10 minutes at most. */
  goAway?: object;
  voiceActivity?: { type?: 'ACTIVITY_START' | 'ACTIVITY_END' };
  serverContent?: {
    modelTurn?: { parts?: { inlineData?: { data: string } }[] };
    interimInputTranscription?: { text?: string };
    inputTranscription?: { text?: string };
    outputTranscription?: { text?: string };
    turnComplete?: boolean;
  };
}

/** One connection to Gemini Live. */
export interface Line { send: (message: object) => void; close: () => void; old: () => boolean }

/** Gemini closes after 10 minutes: a new connection is opened before, between two sentences. */
const LIFE = 7 * 60_000;

/** Connects; resolves when Gemini is ready. closed: the connection was lost (never after a close() from here). */
export function connect(door: Door, message: (m: LiveMessage) => void, closed: () => void): Promise<Line> {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(door.url);
    const until = performance.now() + LIFE;
    const read = new TextDecoder();
    let leaving = false;
    let ready = false;
    ws.binaryType = 'arraybuffer';
    const end = () => {
      clearTimeout(late);
      ws.onclose = null;
      ws.close();
    };
    const late = setTimeout(() => {
      end();
      reject(new Error('Gemini Live: no answer'));
    }, 5000);
    ws.onopen = () => ws.send(JSON.stringify({ setup: { model: door.model } }));
    ws.onmessage = (e: MessageEvent<string | ArrayBuffer>) => {
      const m = JSON.parse(typeof e.data === 'string' ? e.data : read.decode(e.data)) as LiveMessage;
      if (m.goAway) leaving = true;
      if (!m.setupComplete) return message(m);
      ready = true;
      clearTimeout(late);
      resolve({
        send: (o) => { if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(o)); },
        close: end,
        old: () => leaving || performance.now() > until,
      });
    };
    ws.onclose = (e) => {
      clearTimeout(late);
      console.info('[appel] Gemini fermé', e.code, e.reason.slice(0, 120));
      if (ready) closed();
      else reject(new Error(`Gemini Live: ${e.code}`));
    };
  });
}

/** One sentence (or two) of the voice. */
interface Turn {
  words: string;
  /** Cut, or given up: what still comes of it is not played. */
  dropped: boolean;
  /** Everything was received. */
  whole: boolean;
  /** The end of its words was waited for once. */
  waited: boolean;
  started: boolean;
  on: { start?: () => void; words?: (text: string) => void };
  over: (words: string | null) => void;
}

const RATE = 24000;

/**
 * The recruiter's voice (Gemini Live). It gets text only: what the candidate answered, then what to do, between
 * brackets. The first sound comes after about half a second, the words are known a second before they are heard.
 */
export class LiveVoice {
  private readonly forget = holdAudio({ stop: () => this.close() });
  private ctx: AudioContext | null = null;
  private line: Line | null = null;
  private opening: Promise<void> | null = null;
  /** In the order they were asked: Gemini ends one before it starts the next. */
  private turns: Turn[] = [];
  /** The turn that ended last. */
  private ended: Turn | null = null;
  /** The one being said. */
  private now: Turn | null = null;
  private readonly playing = new Set<AudioBufferSourceNode>();
  private until = 0;
  private closed = false;
  /** Grows at each new sentence and each stop: an older one gives up. */
  private run = 0;

  constructor(private readonly door: () => Promise<Door>) {}

  /** Opens the connection, so that the first words come at once. */
  open(): Promise<void> {
    if (this.line && !this.line.old()) return Promise.resolve();
    this.opening ??= (async () => {
      this.line?.close();
      this.line = null;
      this.lost();
      const line = await connect(await this.door(), (m) => this.hear(m), () => {
        this.line = null;
        this.lost();
      });
      if (this.closed) line.close();
      else this.line = line;
    })().finally(() => (this.opening = null));
    return this.opening;
  }

  /** Browsers play sound only after a tap: call this inside the click that starts the call. */
  unlock(): void {
    this.ctx ??= new AudioContext({ sampleRate: RATE });
    void this.ctx.resume();
  }

  /** Says something new. Resolves at the end of the sound with its words; null when it was cut or when Gemini failed. */
  async say(text: string, on: Turn['on'] = {}): Promise<string | null> {
    this.stop();
    const mine = this.run;
    try {
      await this.open();
    } catch {
      return null;
    }
    if (mine !== this.run || !this.line) return null;
    this.unlock();
    const line = this.line;
    return new Promise((resolve) => {
      const turn: Turn = {
        words: '', dropped: false, whole: false, waited: false, started: false, on,
        over: (words) => {
          clearTimeout(late);
          turn.dropped = true;
          resolve(words);
        },
      };
      // No sound after 4 s: Gemini is too busy (it starts in under a second), the call goes on without it.
      const late = setTimeout(() => { if (!turn.started) turn.over(null); }, 4000);
      this.turns.push(turn);
      this.now = turn;
      line.send({ clientContent: { turns: [{ role: 'user', parts: [{ text }] }], turnComplete: true } });
    });
  }

  /** Something is being said. */
  speaks(): boolean {
    return this.playing.size > 0 && this.ctx?.state === 'running';
  }

  /** Cuts the voice now. */
  stop(): void {
    this.run++;
    this.silence();
    this.now?.over(null);
    this.now = null;
  }

  pause(): void {
    void this.ctx?.suspend();
  }

  resume(): void {
    void this.ctx?.resume();
  }

  close(): void {
    if (this.closed) return;
    this.closed = true;
    this.forget();
    this.stop();
    this.line?.close();
    this.line = null;
    void this.ctx?.close();
  }

  private silence(): void {
    for (const node of this.playing) {
      node.onended = null;
      node.stop();
    }
    this.playing.clear();
    this.until = 0;
  }

  /** The rest will not come; what was received whole is still heard to its end. */
  private lost(): void {
    this.turns = [];
    if (this.now && !this.now.whole) this.now.over(null);
  }

  private hear(m: LiveMessage): void {
    const c = m.serverContent;
    // The last words of a turn may come after its end (seen once in nine questions, 2026-12-05).
    const turn = this.turns[0] ?? (c?.outputTranscription?.text && this.ended && !this.ended.dropped ? this.ended : undefined);
    if (!c || !turn) return;
    if (!turn.dropped) {
      for (const p of c.modelTurn?.parts ?? []) if (p.inlineData) this.play(turn, p.inlineData.data);
      if (c.outputTranscription?.text) {
        turn.words += c.outputTranscription.text;
        turn.on.words?.(turn.words.trim());
      }
    }
    if (c.turnComplete && !turn.whole) {
      this.turns.shift();
      turn.whole = true;
      this.ended = turn;
      this.settle(turn);
    }
  }

  private play(turn: Turn, data: string): void {
    const ctx = this.ctx!;
    const bytes = Uint8Array.from(atob(data), (ch) => ch.charCodeAt(0));
    const pcm = new Int16Array(bytes.buffer, 0, bytes.length >> 1);
    if (!pcm.length) return;
    const sound = ctx.createBuffer(1, pcm.length, RATE);
    const out = sound.getChannelData(0);
    for (let i = 0; i < pcm.length; i++) out[i] = pcm[i] / 32768;
    const node = ctx.createBufferSource();
    node.buffer = sound;
    node.connect(ctx.destination);
    // A short reserve at the start (or after a gap of the network), then each piece right after the one before.
    if (this.until < ctx.currentTime + 0.01) this.until = ctx.currentTime + 0.15;
    node.start(this.until);
    this.until += sound.duration;
    this.playing.add(node);
    node.onended = () => {
      this.playing.delete(node);
      this.settle(turn);
    };
    if (turn.started) return;
    turn.started = true;
    turn.on.start?.();
  }

  /** The end: everything was received and heard. Words that stop in the middle of a sentence wait a moment for the rest. */
  private settle(turn: Turn): void {
    if (!turn.whole || turn.dropped || this.playing.size) return;
    const words = turn.words.trim();
    if (!words || turn.waited || /[.!?…؟]["»”]?$/.test(words)) return turn.over(words || null);
    turn.waited = true;
    setTimeout(() => this.settle(turn), 700);
  }
}
