/**
 * The AI's voice in the voice agent and « mode appel ». First choice: the server's voice (ai →
 * Azure AI Speech, a natural voice, the Tunisian « Reem » for Arabic), when the admin configured it.
 * Otherwise, or when it fails: the browser's own speech synthesis, the best voice of the device.
 */
export type SpeechLang = 'fr' | 'en' | 'ar';

const SERVER_NAMES: Record<SpeechLang, string> = { fr: 'Denise', en: 'Jenny', ar: 'Reem' };
let serverState: Promise<boolean> | null = null;
let player: HTMLAudioElement | null = null;
let stopPlayer: (() => void) | null = null;
const SILENT = 'data:audio/wav;base64,UklGRiQAAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YQAAAAA=';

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

/** Plays the server's voice; false when it could not (the browser's voice takes over). */
async function speakOnServer(text: string, lang: SpeechLang): Promise<boolean> {
  let blob: Blob;
  try {
    const r = await fetch('/api/ai/speak', {
      method: 'POST', credentials: 'include',
      headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf() },
      body: JSON.stringify({ text, lang }),
    });
    if (!r.ok) return false;
    blob = await r.blob();
  } catch {
    return false;
  }
  const url = URL.createObjectURL(blob);
  const a = audio();
  try {
    return await new Promise<boolean>((resolve) => {
      const done = (ok: boolean) => {
        a.onended = a.onerror = null;
        stopPlayer = null;
        resolve(ok);
      };
      a.onended = () => done(true);
      a.onerror = () => done(false);
      stopPlayer = () => done(true);
      a.src = url;
      a.play().catch(() => done(false));
    });
  } finally {
    URL.revokeObjectURL(url);
  }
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
  const prefs = lang === 'ar' ? ['ar-TN', 'ar-SA', 'ar-EG', 'ar'] : lang === 'en' ? ['en-GB', 'en-US', 'en'] : ['fr-FR', 'fr-CA', 'fr'];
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

/** Says the text and resolves when it is over (or at once when the browser cannot speak). */
export async function speak(text: string, lang: SpeechLang): Promise<void> {
  if (!text.trim()) return;
  hush();
  if (await serverVoice() && await speakOnServer(text, lang)) return;
  if (!canSpeak()) return;
  speechSynthesis.cancel();
  const { voice, tag } = await pick(lang);
  await new Promise<void>((resolve) => {
    const u = new SpeechSynthesisUtterance(text);
    u.lang = tag;
    if (voice) u.voice = voice;
    u.rate = lang === 'ar' ? 0.95 : 1;
    u.onend = () => resolve();
    u.onerror = () => resolve();
    // Some browsers drop long utterances silently: give up after a generous time.
    setTimeout(resolve, Math.max(4000, text.length * 120));
    speechSynthesis.speak(u);
  });
}

export function hush(): void {
  if (player && !player.paused) player.pause();
  stopPlayer?.();
  if (canSpeak()) speechSynthesis.cancel();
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
export function whisperLang(lang: string | null | undefined): 'fr' | 'en' | 'ar' | 'auto' {
  return lang === 'ar' || lang === 'tn' ? 'ar' : lang === 'en' ? 'en' : lang === 'fr' ? 'fr' : 'auto';
}

/**
 * Stops a recording after a silence, once the person has spoken: listens to the level of the
 * microphone only (no sound is kept or sent by this). Returns a function that stops listening.
 */
export function onSilence(stream: MediaStream, after: () => void, silenceMs = 3500, minSpeechMs = 1500,
                          onLevel?: (level: number) => void): () => void {
  const AudioCtx = window.AudioContext ?? (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext;
  if (!AudioCtx) return () => undefined;
  const ctx = new AudioCtx();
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
    analyser.getByteTimeDomainData(data);
    let sum = 0;
    for (const v of data) sum += ((v - 128) / 128) ** 2;
    const level = Math.sqrt(sum / data.length);
    onLevel?.(level);
    const now = performance.now();
    if (level > 0.035) {
      spoken += now - last;
      quietSince = 0;
    } else if (spoken >= minSpeechMs) {
      quietSince = quietSince || now;
      if (now - quietSince >= silenceMs) {
        stop();
        after();
        return;
      }
    }
    last = now;
    setTimeout(tick, 120);
  };
  const stop = () => {
    stopped = true;
    source.disconnect();
    void ctx.close();
  };
  tick();
  return stop;
}
