import { audioEpoch, holdAudio, holdRequest } from './audio';

/**
 * The AI's voice in the voice agent and the practice call. First choice: the server's voice (ai →
 * Azure AI Speech, a natural voice, the Tunisian « Reem » for Arabic), when the admin configured it.
 * Otherwise, or when it fails: the browser's own speech synthesis, the best voice of the device.
 *
 * Speed: the text is read sentence by sentence, the first one as soon as its sound is there while the
 * next ones are fetched; the sound of a text already said (or prepared with {@link preloadSpeech})
 * is kept in memory, so a question prepared in advance starts at once.
 * Every sound belongs to the page's one audio manager ({@link stopAllAudio} in ./audio): leaving the
 * page stops it, and a sound asked for before the stop never plays after it.
 */
export type SpeechLang = 'fr' | 'en' | 'it' | 'es' | 'de' | 'ar';

const SERVER_NAMES: Record<SpeechLang, string> = { fr: 'Denise', en: 'Jenny', it: 'Elsa', es: 'Elvira', de: 'Katja', ar: 'Reem' };
const SILENT = 'data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YQAAAAA=';
const CACHE = 40;

let serverState: Promise<boolean> | null = null;
let player: HTMLAudioElement | null = null;
/** Ends the sentence being played (or waited for). */
let endCurrent: (() => void) | null = null;
/** Grows at each new speech and each hush: an older speech stops at its next step. */
let run = 0;
let paused = false;
/** The last speech could not start: the browser waits for a tap before it plays sound. */
let refused = false;
const sounds = new Map<string, Promise<Blob | null>>();

/** Whether ai has a server voice (asked once per page load). */
function serverVoice(): Promise<boolean> {
  serverState ??= fetch('/api/ai/speak', { credentials: 'include' })
    .then((r) => (r.ok ? r.json() : { enabled: false }))
    .then((b: { enabled?: boolean }) => !!b.enabled)
    .catch(() => false);
  return serverState;
}

function audio(): HTMLAudioElement {
  player ??= new Audio();
  return player;
}

function xsrf(): string {
  return decodeURIComponent(/(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1] ?? '');
}

/** Sentences of at most ~220 characters: the first one is short to start soon. */
export function sentences(text: string): string[] {
  const parts = text.replace(/\s+/g, ' ').trim().split(/(?<=[.!?؟…])\s+/).filter(Boolean);
  const out: string[] = [];
  for (const p of parts) {
    const last = out.at(-1);
    // Very short pieces (« Merci. ») go with the next one: one request instead of two.
    if (last && last.length < 25 && last.length + p.length < 220) out[out.length - 1] = `${last} ${p}`;
    else out.push(p);
  }
  return out;
}

/** The server's sound of one sentence, kept in memory; null when the server voice cannot say it. */
function sound(text: string, lang: SpeechLang): Promise<Blob | null> {
  const key = `${lang}|${text}`;
  const known = sounds.get(key);
  if (known) {
    sounds.delete(key);
    sounds.set(key, known);
    return known;
  }
  const request = holdRequest();
  const p = fetch('/api/ai/speak', {
    method: 'POST', credentials: 'include', signal: request.signal,
    headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf() },
    body: JSON.stringify({ text, lang }),
  })
    .then((r) => (r.ok ? r.blob() : null))
    .catch(() => null)
    .then((b) => {
      request.abort();
      if (!b) sounds.delete(key);
      return b;
    });
  sounds.set(key, p);
  while (sounds.size > CACHE) sounds.delete(sounds.keys().next().value as string);
  return p;
}

/** Prepares the sound of a text (a question that comes next) so that it starts at once when said. */
export async function preloadSpeech(text: string, lang: SpeechLang): Promise<void> {
  if (!text.trim() || !(await serverVoice())) return;
  for (const s of sentences(text)) void sound(s, lang);
}

/** Plays one sound; resolves at its end, on hush, or at once on an error. */
function play(blob: Blob, onStart?: () => void): Promise<boolean> {
  const url = URL.createObjectURL(blob);
  const a = audio();
  const forget = holdAudio({ stop: () => hush() });
  return new Promise<boolean>((resolve) => {
    let over = false;
    const done = (ok: boolean) => {
      // A late refusal of a sound already cut must not touch the next one.
      if (over) return;
      over = true;
      a.onended = a.onerror = a.onplaying = null;
      endCurrent = null;
      forget();
      URL.revokeObjectURL(url);
      resolve(ok);
    };
    a.onended = () => done(true);
    a.onerror = () => done(false);
    endCurrent = () => {
      a.pause();
      done(true);
    };
    a.onplaying = () => onStart?.();
    a.src = url;
    // Paused between two sentences: the sound waits for resumeSpeech.
    if (paused) return;
    a.play().catch((e) => {
      if (paused) return;
      refused ||= e instanceof DOMException && e.name === 'NotAllowedError';
      done(false);
    });
  });
}

export function canSpeak(): boolean {
  return typeof window !== 'undefined' && 'speechSynthesis' in window;
}

function voices(): Promise<SpeechSynthesisVoice[]> {
  const now = speechSynthesis.getVoices();
  if (now.length) return Promise.resolve(now);
  return new Promise((resolve) => {
    const done = () => resolve(speechSynthesis.getVoices());
    speechSynthesis.addEventListener('voiceschanged', done, { once: true });
    setTimeout(done, 1500);
  });
}

/** Neural voices sound human; the old system voices sound like robots. */
const NATURAL = /natural|neural|online|google|premium|enhanced|siri/i;

async function pick(lang: SpeechLang): Promise<{ voice: SpeechSynthesisVoice | null; tag: string }> {
  const all = await voices();
  const prefs = lang === 'ar' ? ['ar-TN', 'ar-SA', 'ar-EG', 'ar'] : lang === 'en' ? ['en-GB', 'en-US', 'en']
    : lang === 'it' ? ['it-IT', 'it'] : lang === 'es' ? ['es-ES', 'es-MX', 'es'] : lang === 'de' ? ['de-DE', 'de-AT', 'de'] : ['fr-FR', 'fr-CA', 'fr'];
  // Best first: a natural voice of the closest accent (Edge has « Hedi » and « Reem », Tunisian).
  let best: SpeechSynthesisVoice | null = null;
  let score = -1;
  for (const v of all) {
    const tag = v.lang.toLowerCase().replace('_', '-');
    const at = prefs.findIndex((p) => tag.startsWith(p.toLowerCase()));
    if (at < 0) continue;
    const s = (NATURAL.test(v.name) ? 100 : 0) + (prefs.length - at) * 10 + (v.localService ? 0 : 1);
    if (s > score) {
      best = v;
      score = s;
    }
  }
  return best ? { voice: best, tag: best.lang } : { voice: null, tag: prefs[0] };
}

/** The voice that will speak, for the page to show (« Reem, tunisienne »). */
export async function voiceName(lang: SpeechLang): Promise<string> {
  if (await serverVoice()) return SERVER_NAMES[lang];
  if (!canSpeak()) return '';
  const { voice } = await pick(lang);
  return voice ? voice.name.replace(/^Microsoft\s+/i, '').replace(/\s*-\s*.*$/, '').replace(/\s*\(.*\)$/, '') : '';
}

/** Whether the device has a voice for this language (Arabic needs an Arabic one). */
export async function hasVoice(lang: SpeechLang): Promise<boolean> {
  if (!canSpeak()) return false;
  return (await pick(lang)).voice !== null;
}

/** The browser's voice, the fallback: resolves at the end, on hush, or after a generous time. */
async function speakInBrowser(text: string, lang: SpeechLang, mine: number, onStart?: () => void): Promise<void> {
  if (!canSpeak()) return;
  speechSynthesis.cancel();
  const { voice, tag } = await pick(lang);
  if (mine !== run) return;
  await new Promise<void>((resolve) => {
    const u = new SpeechSynthesisUtterance(text);
    u.lang = tag;
    if (voice) u.voice = voice;
    u.rate = 0.8;
    const done = () => {
      endCurrent = null;
      resolve();
    };
    u.onstart = () => onStart?.();
    u.onend = done;
    u.onerror = (e) => {
      refused ||= e.error === 'not-allowed';
      done();
    };
    endCurrent = () => {
      speechSynthesis.cancel();
      done();
    };
    speechSynthesis.speak(u);
    if (paused) speechSynthesis.pause();
  });
}

/** Whether the last speech was refused by the browser (no tap on the page yet). */
export function speechRefused(): boolean {
  return refused;
}

/**
 * Says the text and resolves when it is over, cut (hush, stop of the page) or impossible.
 * onStart: called when the first sound actually starts (to measure the wait).
 */
export async function speak(text: string, lang: SpeechLang, onStart?: () => void): Promise<void> {
  if (!text.trim()) return;
  hush();
  refused = false;
  const mine = ++run;
  const epoch = audioEpoch();
  const still = () => mine === run && epoch === audioEpoch();
  if (await serverVoice()) {
    const parts = sentences(text);
    let started = false;
    for (let i = 0; i < parts.length; i++) {
      const blob = await sound(parts[i], lang);
      if (i + 1 < parts.length) void sound(parts[i + 1], lang);
      if (!still()) return;
      if (!blob) {
        await speakInBrowser(parts.slice(i).join(' '), lang, mine, started ? undefined : onStart);
        return;
      }
      await play(blob, started ? undefined : onStart);
      started = true;
      if (!still() || refused) return;
    }
    return;
  }
  if (still()) await speakInBrowser(text, lang, mine, onStart);
}

/**
 * The page itself plays the voice: the browser takes it out of what the microphone hears. It cannot do that
 * for the device's own voice (the fallback), which would then be taken for somebody speaking.
 */
export function pageSpeaks(): boolean {
  return !!player && !player.paused;
}

/** Cuts the voice now (the next step of the speech sees it and stops). */
export function hush(): void {
  run++;
  paused = false;
  endCurrent?.();
  if (player && !player.paused) player.pause();
  if (canSpeak()) speechSynthesis.cancel();
}

/** Pauses the voice where it is; {@link resumeSpeech} goes on from the same place. */
export function pauseSpeech(): void {
  paused = true;
  if (player && !player.paused) player.pause();
  if (canSpeak() && speechSynthesis.speaking) speechSynthesis.pause();
}

export function resumeSpeech(): void {
  if (!paused) return;
  paused = false;
  if (player && player.src && player.paused && endCurrent) void player.play().catch(() => endCurrent?.());
  if (canSpeak() && speechSynthesis.paused) speechSynthesis.resume();
}

/** iOS and Safari only speak after a tap: call this inside the click that starts a voice mode. */
export function unlockSpeech(): void {
  // The audio element too: iOS lets a page play sound only after a tap.
  const a = audio();
  a.src = SILENT;
  a.play().catch(() => undefined);
  void serverVoice();
  if (!canSpeak()) return;
  const u = new SpeechSynthesisUtterance(' ');
  u.volume = 0;
  speechSynthesis.speak(u);
}

/** The language Whisper is told for a nextrole language: Arabic (and the Derja of the answers) is transcribed as Arabic. */
export function whisperLang(lang: string | null | undefined): 'fr' | 'en' | 'it' | 'es' | 'de' | 'ar' | 'auto' {
  return lang === 'ar' || lang === 'tn' ? 'ar' : lang === 'en' || lang === 'it' || lang === 'es' || lang === 'de' || lang === 'fr' ? lang : 'auto';
}

/** The language of the voices and of the ears: Tunisian Derja (tn) is said and heard as Arabic. */
export function speechLang(lang: string | null | undefined): SpeechLang {
  return lang === 'en' || lang === 'it' || lang === 'es' || lang === 'de' ? lang : lang === 'ar' || lang === 'tn' ? 'ar' : 'fr';
}

/**
 * Stops a recording after a silence, once the person has spoken: listens to the level of the
 * microphone only (no sound is kept or sent by this). Returns a function that stops listening.
 * The returned function also has hold(true/false): while held (pause, micro coupé), the silence
 * does not count.
 */
export function onSilence(stream: MediaStream, after: () => void, silenceMs: number | ((spokenMs: number) => number) = 3500, minSpeechMs = 1500,
                          onLevel?: (level: number) => void): (() => void) & { hold: (on: boolean) => void } {
  const AudioCtx = window.AudioContext ?? (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  let held = false;
  const none = Object.assign(() => undefined, { hold: (on: boolean) => void (held = on) });
  if (!AudioCtx) return none;
  const ctx = new AudioCtx();
  if (ctx.state === 'suspended') void ctx.resume();
  const source = ctx.createMediaStreamSource(stream);
  const analyser = ctx.createAnalyser();
  analyser.fftSize = 1024;
  source.connect(analyser);
  const data = new Uint8Array(analyser.fftSize);
  let spoken = 0;
  let quietSince = 0;
  let last = performance.now();
  let stopped = false;
  const tick = () => {
    if (stopped) return;
    const now = performance.now();
    if (held) {
      quietSince = 0;
      last = now;
      onLevel?.(0);
      setTimeout(tick, 120);
      return;
    }
    analyser.getByteTimeDomainData(data);
    let sum = 0;
    for (const v of data) sum += ((v - 128) / 128) ** 2;
    const level = Math.sqrt(sum / data.length);
    onLevel?.(level);
    if (level > 0.035) {
      spoken += now - last;
      quietSince = 0;
    } else if (spoken >= minSpeechMs) {
      quietSince = quietSince || now;
      if (now - quietSince >= (typeof silenceMs === 'number' ? silenceMs : silenceMs(spoken))) {
        stop();
        after();
        return;
      }
    }
    last = now;
    setTimeout(tick, 100);
  };
  const forget = holdAudio({ stop: () => stop() });
  const stop = () => {
    if (stopped) return;
    stopped = true;
    forget();
    source.disconnect();
    void ctx.close();
  };
  tick();
  return Object.assign(stop, { hold: (on: boolean) => void (held = on) });
}
