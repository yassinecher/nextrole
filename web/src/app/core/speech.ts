/**
 * The AI's voice in « mode appel »: the browser's own speech synthesis. Free, nothing installed,
 * nothing sent anywhere. Derja (tn) is read by an Arabic voice of the device, ar-TN when it has one.
 */
export type SpeechLang = 'fr' | 'en' | 'tn';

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

async function pick(lang: SpeechLang): Promise<{ voice: SpeechSynthesisVoice | null; tag: string }> {
  const all = await voices();
  const prefs = lang === 'tn' ? ['ar-TN', 'ar-DZ', 'ar-MA', 'ar'] : lang === 'en' ? ['en-GB', 'en-US', 'en'] : ['fr-FR', 'fr'];
  for (const p of prefs) {
    const v = all.find((x) => x.lang.toLowerCase().replace('_', '-').startsWith(p.toLowerCase()));
    if (v) return { voice: v, tag: v.lang };
  }
  return { voice: null, tag: prefs[0] };
}

/** Whether the device has a voice for this language (Derja needs an Arabic one). */
export async function hasVoice(lang: SpeechLang): Promise<boolean> {
  if (!canSpeak()) return false;
  return (await pick(lang)).voice !== null;
}

/** Says the text and resolves when it is over (or at once when the browser cannot speak). */
export async function speak(text: string, lang: SpeechLang): Promise<void> {
  if (!canSpeak() || !text.trim()) return;
  speechSynthesis.cancel();
  const { voice, tag } = await pick(lang);
  await new Promise<void>((resolve) => {
    const u = new SpeechSynthesisUtterance(text);
    u.lang = tag;
    if (voice) u.voice = voice;
    u.rate = lang === 'tn' ? 0.95 : 1;
    u.onend = () => resolve();
    u.onerror = () => resolve();
    // Some browsers drop long utterances silently: give up after a generous time.
    setTimeout(resolve, Math.max(4000, text.length * 120));
    speechSynthesis.speak(u);
  });
}

export function hush(): void {
  if (canSpeak()) speechSynthesis.cancel();
}

/** The language Whisper is told for a nextrole language: Derja is transcribed as Arabic. */
export function whisperLang(lang: string | null | undefined): 'fr' | 'en' | 'ar' | 'auto' {
  return lang === 'tn' || lang === 'ar' ? 'ar' : lang === 'en' ? 'en' : lang === 'fr' ? 'fr' : 'auto';
}

/**
 * Stops a recording after a silence, once the person has spoken: listens to the level of the
 * microphone only (no sound is kept or sent by this). Returns a function that stops listening.
 */
export function onSilence(stream: MediaStream, after: () => void, silenceMs = 3500, minSpeechMs = 1500): () => void {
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
