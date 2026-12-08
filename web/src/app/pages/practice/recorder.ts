import { Component, DestroyRef, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { holdRecorder, holdStream } from '../../core/audio';
import { micSettings } from '../../core/mic';
import { onSilence, whisperLang } from '../../core/speech';
import { Icon } from '../../core/icons';

export interface Metrics {
  seconds?: number; speechSeconds?: number; wpm?: number; pauses?: number; longestPause?: number;
  fillers?: Record<string, number>; light?: 'ok' | 'dark' | 'bright';
}
export interface Recorded { text: string; metrics: Metrics; replay: string; kind: 'audio' | 'video' }

/**
 * S03, S34, M3: records one spoken answer (2 minutes at most), with the camera in video mode. The
 * sound goes to /api/ai/voice (Whisper on the nextrole server) and comes back as text with its
 * figures: words and silences only. The recording stays in this browser for the replay; nothing
 * is kept on the server. In video, the light of the image is checked here, nothing else.
 */
@Component({
  selector: 'nr-recorder',
  imports: [Icon],
  template: `
    @if (mode() === 'video') {
      <div class="cam" [class.on]="state() !== 'idle'">
        <video #live muted playsinline autoplay aria-label="Votre caméra"></video>
        @if (state() === 'idle') { <span class="ph"><svg nrIcon="video" class="ic-20"></svg>La caméra s’allume quand vous commencez.</span> }
        @if (state() === 'recording') { <span class="badge bd-d tag"><span class="dot"></span>Enregistrement · {{ clock() }}</span> }
        @if (state() === 'preview') { <span class="tag c11">Aperçu · vous seul le voyez</span> }
        <span class="max c11">{{ max() / 60 }}:00 au plus</span>
      </div>
      @if (light() === 'dark' && state() !== 'idle') { <div class="callout warn" role="status">L’image est sombre : mettez une lumière devant vous, pas derrière.</div> }
    }
    <div class="row wrap" style="gap: 8px; align-items: center">
      @switch (state()) {
        @case ('idle') {
          <button class="btn btn-primary" type="button" [disabled]="disabled()" (click)="open()"><svg [nrIcon]="mode() === 'video' ? 'video' : 'mic'"></svg>{{ mode() === 'video' ? 'Allumer la caméra' : 'Commencer l’enregistrement' }}</button>
        }
        @case ('preview') {
          <button class="btn btn-primary" type="button" (click)="record()"><svg nrIcon="mic"></svg>Commencer l’enregistrement</button>
          <button class="btn btn-ghost" type="button" (click)="close()">Annuler</button>
        }
        @case ('recording') {
          <button class="btn btn-danger" type="button" (click)="stop()"><svg nrIcon="stop"></svg>Arrêter · {{ clock() }}</button>
          <span class="c11 c-sec">L’enregistrement s’arrête seul à {{ max() / 60 }} minutes.</span>
        }
        @case ('sending') {
          <button class="btn btn-secondary" type="button" disabled><span class="spin"></span>Transcription…</button>
          <span class="c11 c-sec">Quelques secondes, sur le serveur de nextrole.</span>
        }
      }
    </div>
    @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
  `,
  styles: `
    :host { display: flex; flex-direction: column; gap: 12px; }
    .cam { position: relative; aspect-ratio: 16 / 10; max-width: 560px; border-radius: 12px; overflow: hidden; background: linear-gradient(160deg, #24453a, #0f1f19); }
    .cam video { width: 100%; height: 100%; object-fit: cover; transform: scaleX(-1); display: none; }
    .cam.on video { display: block; }
    .cam .ph { position: absolute; inset: 0; display: flex; flex-direction: column; gap: 8px; align-items: center; justify-content: center; color: #c4d1ca; font: 500 13px/18px var(--font); }
    .cam .tag { position: absolute; top: 10px; inset-inline-start: 10px; color: #fff; background: rgba(0, 0, 0, .35); padding: 3px 8px; border-radius: 999px; }
    .cam .max { position: absolute; inset-inline-end: 10px; bottom: 8px; color: #d7f968; }
  `,
})
export class Recorder {
  private readonly api = inject(Api);
  readonly mode = input<'audio' | 'video'>('audio');
  readonly lang = input<string>('fr');
  /** Mode appel: starts straight away and stops by itself after a silence. */
  readonly auto = input(false);
  readonly max = input(120);
  readonly disabled = input(false);
  readonly recorded = output<Recorded>();

  private readonly live = viewChild<ElementRef<HTMLVideoElement>>('live');
  protected readonly state = signal<'idle' | 'preview' | 'recording' | 'sending'>('idle');
  protected readonly error = signal('');
  protected readonly seconds = signal(0);
  protected readonly light = signal<'ok' | 'dark' | 'bright' | null>(null);
  private stream: MediaStream | null = null;
  private sound: MediaRecorder | null = null;
  private film: MediaRecorder | null = null;
  private soundChunks: Blob[] = [];
  private filmChunks: Blob[] = [];
  private timer: ReturnType<typeof setInterval> | null = null;
  private lightSamples: number[] = [];
  private unlisten: (() => void) | null = null;
  /** Lets the page's audio manager stop this camera and microphone when the page is left. */
  private forget: (() => void)[] = [];
  private release(): void {
    this.forget.forEach((f) => f());
    this.forget = [];
  }

  constructor() {
    inject(DestroyRef).onDestroy(() => this.close());
  }

  protected clock(): string {
    const s = this.seconds();
    return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
  }

  /** Opens the microphone (and the camera) and records: what the call mode calls. */
  async begin(): Promise<void> {
    if (this.state() === 'idle') await this.open();
  }

  protected async open(): Promise<void> {
    this.error.set('');
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      this.error.set('Ce navigateur ne permet pas d’enregistrer. Passez en mode écrit, ou essayez Chrome, Edge ou Firefox.');
      return;
    }
    const video = this.mode() === 'video';
    try {
      this.stream = await navigator.mediaDevices.getUserMedia({
        audio: micSettings(),
        video: video ? { width: { ideal: 1280 }, height: { ideal: 720 }, facingMode: 'user' } : false,
      });
    } catch {
      this.error.set(video ? 'La caméra ou le micro est refusé. Autorisez-les dans le navigateur, ou passez en mode audio.'
        : 'Le micro est refusé ou absent. Autorisez-le dans le navigateur, ou passez en mode écrit.');
      return;
    }
    this.forget.push(holdStream(this.stream));
    if (video && !this.auto()) {
      this.state.set('preview');
      queueMicrotask(() => {
        const el = this.live()?.nativeElement;
        if (el) el.srcObject = this.stream;
      });
    } else {
      if (video) queueMicrotask(() => { const el = this.live()?.nativeElement; if (el) el.srcObject = this.stream; });
      this.record();
    }
  }

  protected record(): void {
    if (!this.stream) return;
    const audioType = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg'].find((t) => MediaRecorder.isTypeSupported(t));
    this.sound = new MediaRecorder(new MediaStream(this.stream.getAudioTracks()), audioType ? { mimeType: audioType, audioBitsPerSecond: 48000 } : undefined);
    this.soundChunks = [];
    this.sound.ondataavailable = (e) => { if (e.data.size) this.soundChunks.push(e.data); };
    this.sound.onstop = () => void this.send();
    if (this.mode() === 'video') {
      const videoType = ['video/webm;codecs=vp9,opus', 'video/webm', 'video/mp4'].find((t) => MediaRecorder.isTypeSupported(t));
      this.film = new MediaRecorder(this.stream, videoType ? { mimeType: videoType, videoBitsPerSecond: 1_000_000 } : undefined);
      this.filmChunks = [];
      this.film.ondataavailable = (e) => { if (e.data.size) this.filmChunks.push(e.data); };
      this.film.start(1000);
    }
    this.sound.start(1000);
    this.forget.push(holdRecorder(this.sound));
    if (this.film) this.forget.push(holdRecorder(this.film));
    if (this.auto()) this.unlisten = onSilence(this.stream, () => this.stop());
    this.seconds.set(0);
    this.lightSamples = [];
    this.state.set('recording');
    this.timer = setInterval(() => {
      this.seconds.update((s) => s + 1);
      if (this.mode() === 'video' && this.seconds() % 2 === 0) this.sampleLight();
      if (this.seconds() >= this.max()) this.stop();
    }, 1000);
  }

  protected stop(): void {
    this.unlisten?.();
    this.unlisten = null;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    if (this.film?.state === 'recording') this.film.stop();
    if (this.sound?.state === 'recording') this.sound.stop();
  }

  protected close(): void {
    this.unlisten?.();
    this.unlisten = null;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    for (const r of [this.sound, this.film]) {
      if (r?.state === 'recording') {
        r.onstop = null;
        r.stop();
      }
    }
    this.release();
    this.stream?.getTracks().forEach((t) => t.stop());
    this.stream = null;
    if (this.state() !== 'sending') this.state.set('idle');
  }

  /** The mean brightness of a small copy of the image: too dark, too bright or fine. Nothing else is looked at. */
  private sampleLight(): void {
    const el = this.live()?.nativeElement;
    if (!el || !el.videoWidth) return;
    const canvas = document.createElement('canvas');
    canvas.width = 32;
    canvas.height = 18;
    const ctx = canvas.getContext('2d', { willReadFrequently: true });
    if (!ctx) return;
    ctx.drawImage(el, 0, 0, 32, 18);
    const px = ctx.getImageData(0, 0, 32, 18).data;
    let sum = 0;
    for (let i = 0; i < px.length; i += 4) sum += 0.2126 * px[i] + 0.7152 * px[i + 1] + 0.0722 * px[i + 2];
    const mean = sum / (px.length / 4);
    this.lightSamples.push(mean);
    this.light.set(mean < 55 ? 'dark' : mean > 220 ? 'bright' : 'ok');
  }

  private async send(): Promise<void> {
    const kind = this.mode();
    const type = this.sound?.mimeType || 'audio/webm';
    const blob = new Blob(this.soundChunks, { type });
    const film = kind === 'video' && this.filmChunks.length ? new Blob(this.filmChunks, { type: this.film?.mimeType || 'video/webm' }) : null;
    this.soundChunks = [];
    this.filmChunks = [];
    this.stream?.getTracks().forEach((t) => t.stop());
    this.release();
    this.stream = null;
    if (this.seconds() < 2 || blob.size < 1500) {
      this.state.set('idle');
      this.error.set('Trop court : parlez au moins quelques secondes.');
      return;
    }
    this.state.set('sending');
    const form = new FormData();
    form.append('audio', blob, type.includes('mp4') ? 'reponse.mp4' : type.includes('ogg') ? 'reponse.ogg' : 'reponse.webm');
    try {
      const r = await this.api.post<{ text: string; metrics: Metrics | null }>(`/api/ai/voice?lang=${whisperLang(this.lang())}`, form);
      if (!r.text.trim()) {
        this.error.set('Rien n’a été entendu. Rapprochez-vous du micro et réessayez.');
        return;
      }
      const metrics: Metrics = { ...(r.metrics ?? {}) };
      if (kind === 'video' && this.lightSamples.length) {
        const mean = this.lightSamples.reduce((a, b) => a + b, 0) / this.lightSamples.length;
        metrics.light = mean < 55 ? 'dark' : mean > 220 ? 'bright' : 'ok';
      }
      this.recorded.emit({ text: r.text.trim(), metrics, replay: URL.createObjectURL(film ?? blob), kind });
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.state.set('idle');
    }
  }
}
