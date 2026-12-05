import { Component, DestroyRef, inject, input, output, signal } from '@angular/core';
import { Api, messageOf } from './api';
import { Icon } from './icons';
import { holdRecorder, holdStream } from './audio';
import { micSettings } from './mic';
import { onSilence, whisperLang } from './speech';

const MAX_SECONDS = 180;

/**
 * « Répondre à l’oral »: records with the browser, sends the sound to /api/ai/voice (Whisper on the
 * nextrole server), and hands back the text to add to the answer box, for the user to read and
 * correct before sending. The sound is not kept, here or on the server.
 */
@Component({
  selector: 'nr-voice',
  imports: [Icon],
  template: `
    @switch (state()) {
      @case ('recording') {
        <button class="btn btn-danger btn-sm" type="button" (click)="stop()" [attr.aria-label]="'Arrêter l’enregistrement, ' + clock()">
          <svg nrIcon="stop"></svg>Arrêter · {{ clock() }}</button>
        <span class="c11 c-sec rec" aria-live="polite"><span class="dot" aria-hidden="true"></span>Enregistrement… 3 min au plus</span>
      }
      @case ('sending') {
        <button class="btn btn-secondary btn-sm" type="button" disabled><span class="spin"></span>Transcription…</button>
      }
      @default {
        <button class="btn btn-secondary btn-sm" type="button" [disabled]="disabled()" (click)="start()"><svg nrIcon="mic"></svg>{{ label() }}</button>
      }
    }
    @if (error()) { <span class="hint err" role="alert">{{ error() }}</span> }
  `,
  styles: `
    :host { display: inline-flex; align-items: center; gap: 8px; flex-wrap: wrap; }
    .rec { display: inline-flex; align-items: center; gap: 6px; }
    .dot { width: 8px; height: 8px; border-radius: 50%; background: #c62828; animation: blink 1s infinite; }
    @keyframes blink { 50% { opacity: .3; } }
    @media (prefers-reduced-motion: reduce) { .dot { animation: none; } }
  `,
})
export class Voice {
  private readonly api = inject(Api);
  /** fr, en, ar or auto. */
  readonly lang = input<string>('auto');
  /** Mode appel: stops by itself after a silence. */
  readonly auto = input(false);
  readonly label = input('Répondre à l’oral');
  readonly disabled = input(false);
  readonly text = output<string>();

  protected readonly state = signal<'idle' | 'recording' | 'sending'>('idle');
  protected readonly error = signal('');
  protected readonly seconds = signal(0);
  private recorder: MediaRecorder | null = null;
  private stream: MediaStream | null = null;
  private chunks: Blob[] = [];
  private timer: ReturnType<typeof setInterval> | null = null;
  private unlisten: (() => void) | null = null;
  /** Lets the page's audio manager stop this microphone when the page is left. */
  private forget: (() => void)[] = [];

  /** Starts recording from the page (mode appel). */
  async begin(): Promise<void> {
    if (this.state() === 'idle') await this.start();
  }

  constructor() {
    inject(DestroyRef).onDestroy(() => this.release(true));
  }

  protected clock(): string {
    const s = this.seconds();
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
  }

  protected async start(): Promise<void> {
    this.error.set('');
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      this.error.set('Ce navigateur ne permet pas d’enregistrer. Écrivez votre réponse.');
      return;
    }
    try {
      this.stream = await navigator.mediaDevices.getUserMedia({ audio: micSettings() });
      this.forget.push(holdStream(this.stream));
    } catch {
      this.error.set('Le micro est refusé ou absent. Autorisez-le dans le navigateur, ou écrivez votre réponse.');
      return;
    }
    const type = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg'].find((t) => MediaRecorder.isTypeSupported(t));
    this.recorder = new MediaRecorder(this.stream, type ? { mimeType: type, audioBitsPerSecond: 48000 } : undefined);
    this.chunks = [];
    this.recorder.ondataavailable = (e) => { if (e.data.size) this.chunks.push(e.data); };
    this.recorder.onstop = () => void this.send();
    this.recorder.start(1000);
    this.forget.push(holdRecorder(this.recorder));
    if (this.auto()) this.unlisten = onSilence(this.stream, () => this.stop());
    this.seconds.set(0);
    this.state.set('recording');
    this.timer = setInterval(() => {
      this.seconds.update((s) => s + 1);
      if (this.seconds() >= MAX_SECONDS) this.stop();
    }, 1000);
  }

  protected stop(): void {
    if (this.recorder?.state === 'recording') this.recorder.stop();
    this.release(false);
  }

  private release(drop: boolean): void {
    this.unlisten?.();
    this.unlisten = null;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.forget.forEach((f) => f());
    this.forget = [];
    this.stream?.getTracks().forEach((t) => t.stop());
    this.stream = null;
    if (drop && this.recorder?.state === 'recording') {
      this.recorder.onstop = null;
      this.recorder.stop();
    }
  }

  private async send(): Promise<void> {
    const type = this.recorder?.mimeType || 'audio/webm';
    const blob = new Blob(this.chunks, { type });
    this.chunks = [];
    this.recorder = null;
    if (this.seconds() < 1 || blob.size < 1000) {
      this.state.set('idle');
      this.error.set('Trop court : parlez au moins une seconde.');
      return;
    }
    this.state.set('sending');
    const form = new FormData();
    form.append('audio', blob, type.includes('mp4') ? 'reponse.mp4' : type.includes('ogg') ? 'reponse.ogg' : 'reponse.webm');
    try {
      const r = await this.api.post<{ text: string }>(`/api/ai/voice?lang=${whisperLang(this.lang())}`, form);
      if (r.text.trim()) this.text.emit(r.text.trim());
      else this.error.set('Rien n’a été entendu. Rapprochez-vous du micro.');
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.state.set('idle');
    }
  }
}
