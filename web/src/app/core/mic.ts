import { audioEpoch, holdAudio } from './audio';

/** A tenth of a second of sound: 16 kHz, mono. level: how loud it is, from 0 to 1. */
export interface Sound { pcm: Int16Array; level: number }

const CHOSEN = 'nr-mic';

/** The microphone chosen in the test before a call; empty: the one of the device. */
export function chosenMic(): string {
  try {
    return localStorage.getItem(CHOSEN) ?? '';
  } catch {
    return '';
  }
}

/** The same microphone and the same settings for every page that listens. */
export function micSettings(id = chosenMic()): MediaTrackConstraints {
  return { echoCancellation: true, noiseSuppression: true, autoGainControl: true, ...(id ? { deviceId: { ideal: id } } : {}) };
}

/** An open microphone, with its sound in small pieces for the live speech recognition (public/pcm.js cuts them). */
export class Mic {
  /** Whether this browser can give the pieces; without them, the recordings of core/ear still work. */
  pieces = false;
  private ctx: AudioContext | null = null;
  private readonly listeners = new Set<(sound: Sound) => void>();
  private readonly forget = holdAudio({ stop: () => this.close() });

  private constructor(readonly stream: MediaStream) {}

  /** Asks for the microphone; id: the one to use from now on. */
  static async open(id?: string): Promise<Mic> {
    if (id !== undefined) {
      try {
        localStorage.setItem(CHOSEN, id);
      } catch {
        // Private mode: the choice lasts for this call.
      }
    }
    const epoch = audioEpoch();
    const mic = new Mic(await navigator.mediaDevices.getUserMedia({ audio: micSettings(id) }));
    await mic.cut();
    // The page was left while the browser asked for the microphone.
    if (epoch !== audioEpoch()) mic.close();
    return mic;
  }

  /** The other microphones of the device (their names come once one is allowed). */
  static async list(): Promise<{ id: string; name: string }[]> {
    const all = await navigator.mediaDevices.enumerateDevices().catch(() => []);
    return all.filter((d) => d.kind === 'audioinput' && d.label).map((d) => ({ id: d.deviceId, name: d.label }));
  }

  /** The one in use. */
  get id(): string {
    return this.stream.getAudioTracks()[0]?.getSettings().deviceId ?? '';
  }

  get live(): boolean {
    return this.stream.getAudioTracks().some((t) => t.readyState === 'live');
  }

  mute(on: boolean): void {
    this.stream.getAudioTracks().forEach((t) => (t.enabled = !on));
  }

  listen(listener: (sound: Sound) => void): () => void {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Browsers start the sound only after a tap. */
  wake(): void {
    if (this.ctx?.state === 'suspended') void this.ctx.resume();
  }

  close(): void {
    this.forget();
    this.listeners.clear();
    this.stream.getTracks().forEach((t) => t.stop());
    if (this.ctx?.state !== 'closed') void this.ctx?.close();
  }

  private async cut(): Promise<void> {
    try {
      this.ctx = new AudioContext();
      await this.ctx.audioWorklet.addModule('/pcm.js');
      const node = new AudioWorkletNode(this.ctx, 'nr-pcm', { channelCount: 1, channelCountMode: 'explicit' });
      node.port.onmessage = (e: MessageEvent<Sound>) => this.listeners.forEach((l) => l(e.data));
      // It writes nothing out: connected only so that the browser keeps it running.
      this.ctx.createMediaStreamSource(this.stream).connect(node).connect(this.ctx.destination);
      this.pieces = true;
      this.wake();
    } catch {
      // An old browser.
    }
  }
}
