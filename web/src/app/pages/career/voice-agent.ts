import { Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { Api, messageOf } from '../../core/api';
import { langTag } from '../../core/bidi';
import { Icon, IconName } from '../../core/icons';
import { Router } from '@angular/router';
import { guardAudio, holdRecorder, holdStream } from '../../core/audio';
import { micSettings } from '../../core/mic';
import { hush, onSilence, pauseSpeech, resumeSpeech, speak, SpeechLang, whisperLang } from '../../core/speech';

type Phase = 'speaking' | 'listening' | 'transcribing' | 'thinking' | 'paused' | 'done';

const MAX_SECONDS = 180;

const WORDS: Record<SpeechLang, { ok: string; again: string; end: string }> = {
  fr: { ok: 'D’accord.', again: 'Je n’ai pas bien entendu. Vous pouvez répéter ?', end: 'Merci, l’entretien est terminé. Regardez ce que j’ai retenu, puis créez votre CV.' },
  en: { ok: 'Okay.', again: 'Sorry, I did not catch that. Could you say it again?', end: 'Thank you, the interview is over. Check what I kept, then create your CV.' },
  ar: { ok: 'حسنًا.', again: 'لم أسمعك جيدًا. هل يمكنك أن تعيد؟', end: 'شكرًا لك، انتهت المقابلة. راجع ما احتفظت به، ثم أنشئ سيرتك الذاتية.' },
  it: { ok: 'D’accordo.', again: 'Non ho sentito bene. Può ripetere?', end: 'Grazie, il colloquio è finito.' },
  es: { ok: 'De acuerdo.', again: 'No le he oído bien. ¿Puede repetir?', end: 'Gracias, la entrevista ha terminado.' },
  de: { ok: 'In Ordnung.', again: 'Ich habe Sie nicht gut verstanden. Können Sie das wiederholen?', end: 'Danke, das Gespräch ist beendet.' },
};

/**
 * The onboarding interview as a voice agent, like a phone call: the AI says each question with the
 * browser's voice, the microphone opens by itself, a silence of 3.5 s ends the answer, Whisper (on the
 * nextrole server) turns it into text and the page sends it. The sound is never kept.
 */
@Component({
  selector: 'nr-voice-agent',
  imports: [Icon],
  template: `
    <div class="va" role="dialog" aria-modal="true" aria-label="Entretien à la voix">
      <header class="va-top">
        <div class="va-step"><span class="va-ov">{{ step() }}</span><b>{{ theme() }}</b></div>
        <button class="va-x" type="button" (click)="leave('text')" aria-label="Fermer et passer à l’écrit"><svg nrIcon="x"></svg></button>
      </header>
      <div class="va-prog" role="img" [attr.aria-label]="progress() + ' % de l’entretien'"><span [style.width.%]="progress()"></span></div>

      <div class="va-mid">
        <button type="button" [class]="'orb ' + phase()" [style.--lv]="level()" (click)="tapOrb()" [attr.aria-label]="orbLabel()">
          <span class="ring r1"></span><span class="ring r2"></span><span class="core"><svg [nrIcon]="icon()"></svg></span>
        </button>
        <p class="va-state" aria-live="polite">{{ stateText() }}</p>
        <p class="va-q" [attr.lang]="tag(lang())" dir="auto">{{ done() ? words().end : question() }}</p>
        @if (heard() && !done()) { <p class="va-heard">« {{ heard() }} »</p> }
        @if (error()) { <p class="va-err" role="alert">{{ error() }}</p> }
      </div>

      <footer class="va-bar">
        @if (done()) {
          <button class="va-main" type="button" (click)="leave('review')"><svg nrIcon="check"></svg>Voir ce que l’IA a retenu</button>
        } @else {
          <button class="va-btn" type="button" [disabled]="phase() === 'thinking' || phase() === 'transcribing'" (click)="skipTheme()">
            <span class="va-ic"><svg nrIcon="arrow-right"></svg></span>Passer</button>
          <button class="va-btn big" type="button" (click)="phase() === 'paused' ? resume() : pause()" [disabled]="phase() === 'thinking' || phase() === 'transcribing'">
            <span class="va-ic"><svg [nrIcon]="phase() === 'paused' ? 'play' : 'pause'"></svg></span>{{ phase() === 'paused' ? 'Reprendre' : 'Pause' }}</button>
          <button class="va-btn" type="button" (click)="leave('text')"><span class="va-ic"><svg nrIcon="pen"></svg></span>Écrire</button>
        }
      </footer>
    </div>
  `,
  styles: `
    .va { position: fixed; inset: 0; z-index: 80; display: flex; flex-direction: column; color: #fff;
      background: radial-gradient(120% 80% at 50% 35%, #1f4a39 0%, #12291f 60%, #0c1d16 100%);
      padding: max(16px, env(safe-area-inset-top)) 20px max(20px, env(safe-area-inset-bottom)); box-sizing: border-box; }
    .va-top { display: flex; align-items: center; justify-content: space-between; gap: 12px; max-width: 720px; width: 100%; margin: 0 auto; }
    .va-step { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
    .va-step b { font-size: 15px; }
    .va-ov { font-size: 11px; letter-spacing: .08em; text-transform: uppercase; color: #d7f968; font-weight: 700; }
    .va-x { width: 40px; height: 40px; border-radius: 50%; border: 1px solid rgba(255,255,255,.25); background: transparent; color: #fff;
      display: inline-flex; align-items: center; justify-content: center; cursor: pointer; flex: none; }
    .va-x svg { width: 18px; height: 18px; }
    .va-prog { max-width: 720px; width: 100%; margin: 12px auto 0; height: 4px; border-radius: 4px; background: rgba(255,255,255,.15); overflow: hidden; }
    .va-prog span { display: block; height: 100%; background: #d7f968; transition: width .4s ease; }
    .va-mid { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 18px; text-align: center;
      max-width: 640px; width: 100%; margin: 0 auto; min-height: 0; overflow-y: auto; padding: 12px 0; }
    .orb { --lv: 0; position: relative; width: 168px; height: 168px; border: 0; padding: 0; background: none; cursor: pointer; flex: none; }
    .orb .core { position: absolute; inset: 24px; border-radius: 50%; display: flex; align-items: center; justify-content: center;
      background: radial-gradient(circle at 35% 30%, #effcb4 0%, #d7f968 38%, #8fbf4a 100%); color: #12291f;
      box-shadow: 0 0 40px rgba(215,249,104,.35); transition: transform .12s ease; transform: scale(calc(1 + var(--lv) * 2.2)); }
    .orb .core svg { width: 40px; height: 40px; }
    .orb .ring { position: absolute; inset: 24px; border-radius: 50%; border: 2px solid rgba(215,249,104,.5); opacity: 0; }
    .orb.speaking .r1, .orb.speaking .r2 { animation: wave 1.8s ease-out infinite; }
    .orb.speaking .r2 { animation-delay: .9s; }
    .orb.listening .core { box-shadow: 0 0 60px rgba(215,249,104,.55); }
    .orb.listening .r1 { opacity: .6; transform: scale(calc(1.1 + var(--lv) * 3)); transition: transform .12s ease; }
    .orb.transcribing .core, .orb.thinking .core { animation: breathe 1.4s ease-in-out infinite; }
    .orb.paused .core { filter: grayscale(.8) brightness(.8); }
    .orb.done .core { background: radial-gradient(circle at 35% 30%, #effcb4, #d7f968); }
    @keyframes wave { from { transform: scale(1); opacity: .7; } to { transform: scale(1.55); opacity: 0; } }
    @keyframes breathe { 50% { transform: scale(.92); opacity: .8; } }
    .va-state { margin: 0; font-size: 13px; color: #b9cdbf; min-height: 18px; }
    .va-q { margin: 0; font-size: clamp(20px, 5.2vw, 26px); line-height: 1.35; font-weight: 600; }
    .va-heard { margin: 0; font-size: 14px; color: #b9cdbf; font-style: italic; max-height: 6.5em; overflow-y: auto; }
    .va-err { margin: 0; font-size: 13px; color: #ffb4a8; }
    .va-bar { display: flex; align-items: flex-end; justify-content: center; gap: 28px; padding-top: 8px; }
    .va-btn { display: flex; flex-direction: column; align-items: center; gap: 6px; border: 0; background: none; color: #dfe9e2; font: inherit;
      font-size: 12px; font-weight: 600; cursor: pointer; }
    .va-btn:disabled { opacity: .4; cursor: default; }
    .va-ic { width: 52px; height: 52px; border-radius: 50%; background: rgba(255,255,255,.1); display: flex; align-items: center; justify-content: center; }
    .va-btn.big .va-ic { width: 64px; height: 64px; background: #fff; color: #12291f; }
    .va-ic svg { width: 20px; height: 20px; }
    .va-main { display: inline-flex; align-items: center; gap: 8px; border: 0; border-radius: 999px; padding: 14px 24px; background: #d7f968;
      color: #12291f; font: inherit; font-weight: 700; font-size: 15px; cursor: pointer; }
    .va-main svg { width: 18px; height: 18px; }
    @media (prefers-reduced-motion: reduce) { .orb .ring, .orb .core { animation: none !important; transition: none; } }
  `,
})
export class VoiceAgent {
  private readonly api = inject(Api);

  /** The question to ask; null when the interview is over. */
  readonly question = input<string | null>(null);
  readonly theme = input('');
  readonly step = input('');
  readonly progress = input(0);
  protected readonly tag = langTag;
  readonly lang = input<SpeechLang>('fr');
  /** True while the page sends the answer and the AI reads it. */
  readonly thinking = input(false);
  readonly answered = output<string>();
  readonly skip = output<void>();
  readonly closed = output<'text' | 'review'>();

  protected readonly phase = signal<Phase>('speaking');
  protected readonly level = signal(0);
  protected readonly heard = signal('');
  protected readonly error = signal('');
  protected readonly done = computed(() => !this.question() && !this.thinking());
  protected readonly words = computed(() => WORDS[this.lang()]);

  private stream: MediaStream | null = null;
  private recorder: MediaRecorder | null = null;
  private chunks: Blob[] = [];
  private unlisten: ReturnType<typeof onSilence> | null = null;
  /** What the pause interrupted: « Reprendre » goes on from there. */
  private pausedFrom: Phase | null = null;
  private forget: (() => void)[] = [];
  private timer: ReturnType<typeof setTimeout> | null = null;
  private started = 0;
  private run = 0;
  private asked = 0;
  private misses = 0;

  constructor() {
    guardAudio(inject(Router));
    inject(DestroyRef).onDestroy(() => this.shutdown());
    // A new question (or the end): say it, then listen.
    effect(() => {
      const q = this.question();
      const thinking = this.thinking();
      untracked(() => {
        if (thinking) {
          this.phase.set('thinking');
          return;
        }
        if (this.phase() === 'paused') return;
        if (!q) void this.finish();
        else void this.ask(q);
      });
    });
  }

  protected icon(): IconName {
    const p = this.phase();
    return p === 'listening' ? 'mic' : p === 'paused' ? 'pause' : p === 'done' ? 'check' : 'sparkle';
  }

  protected stateText(): string {
    switch (this.phase()) {
      case 'speaking': return 'L’IA vous parle… touchez le cercle pour passer';
      case 'listening': return 'À vous, je vous écoute… touchez le cercle quand vous avez fini';
      case 'transcribing': return 'Je mets vos mots par écrit…';
      case 'thinking': return 'L’IA lit votre réponse…';
      case 'paused': return 'En pause';
      default: return 'Entretien terminé';
    }
  }

  protected orbLabel(): string {
    const p = this.phase();
    return p === 'speaking' ? 'Passer la lecture de la question' : p === 'listening' ? 'J’ai fini de répondre' : p === 'paused' ? 'Reprendre' : 'Entretien à la voix';
  }

  protected tapOrb(): void {
    const p = this.phase();
    if (p === 'speaking') hush();
    else if (p === 'listening') this.stopRecording(true);
    else if (p === 'paused') this.resume();
  }

  /** Pauses where it is: the AI's voice stops mid-sentence, the microphone is cut (what was said is kept). */
  protected pause(): void {
    const p = this.phase();
    if (p === 'speaking') {
      pauseSpeech();
      this.pausedFrom = 'speaking';
    } else if (p === 'listening' && this.recorder?.state === 'recording') {
      this.recorder.pause();
      this.unlisten?.hold(true);
      this.stream?.getAudioTracks().forEach((t) => (t.enabled = false));
      this.pausedFrom = 'listening';
    } else {
      this.run++;
      hush();
      this.stopRecording(false);
      this.pausedFrom = null;
    }
    this.phase.set('paused');
  }

  protected resume(): void {
    const from = this.pausedFrom;
    this.pausedFrom = null;
    if (from === 'speaking') {
      this.phase.set('speaking');
      resumeSpeech();
      return;
    }
    if (from === 'listening' && this.recorder?.state === 'paused') {
      this.stream?.getAudioTracks().forEach((t) => (t.enabled = true));
      this.recorder.resume();
      this.unlisten?.hold(false);
      this.phase.set('listening');
      return;
    }
    const q = this.question();
    if (q) void this.ask(q, true);
    else void this.finish();
  }

  protected skipTheme(): void {
    this.run++;
    hush();
    this.stopRecording(false);
    this.heard.set('');
    this.skip.emit();
  }

  protected leave(to: 'text' | 'review'): void {
    this.shutdown();
    this.closed.emit(to);
  }

  /** Says the question, then opens the microphone. */
  private async ask(question: string, again = false): Promise<void> {
    const run = ++this.run;
    this.error.set('');
    this.phase.set('speaking');
    const first = this.asked++ === 0;
    await speak(first || again ? question : `${this.words().ok} ${question}`, this.lang());
    if (run !== this.run) return;
    await this.listen(run);
  }

  private async finish(): Promise<void> {
    const run = ++this.run;
    this.stopRecording(false);
    this.release();
    this.phase.set('done');
    await speak(this.words().end, this.lang());
    if (run !== this.run) return;
  }

  private async listen(run: number): Promise<void> {
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      this.error.set('Ce navigateur ne permet pas d’enregistrer. Passez à l’écrit.');
      this.phase.set('paused');
      return;
    }
    try {
      if (!this.stream) {
        this.stream = await navigator.mediaDevices.getUserMedia({ audio: micSettings() });
        this.forget.push(holdStream(this.stream));
      }
    } catch {
      this.error.set('Le micro est refusé ou absent. Autorisez-le dans le navigateur, ou passez à l’écrit.');
      this.phase.set('paused');
      return;
    }
    if (run !== this.run) return;
    const type = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4', 'audio/ogg'].find((t) => MediaRecorder.isTypeSupported(t));
    this.recorder = new MediaRecorder(this.stream, type ? { mimeType: type, audioBitsPerSecond: 48000 } : undefined);
    this.chunks = [];
    this.recorder.ondataavailable = (e) => { if (e.data.size) this.chunks.push(e.data); };
    this.recorder.onstop = () => void this.transcribe(run);
    this.recorder.start(1000);
    this.forget.push(holdRecorder(this.recorder));
    this.started = Date.now();
    this.unlisten = onSilence(this.stream, () => this.stopRecording(true), 3500, 1500, (l) => this.level.set(Math.min(0.12, l)));
    this.timer = setTimeout(() => this.stopRecording(true), MAX_SECONDS * 1000);
    this.phase.set('listening');
  }

  /** keep: send what was said; otherwise drop it. */
  private stopRecording(keep: boolean): void {
    this.unlisten?.();
    this.unlisten = null;
    if (this.timer) clearTimeout(this.timer);
    this.timer = null;
    this.level.set(0);
    if (this.recorder && this.recorder.state !== 'inactive') {
      if (!keep) this.recorder.onstop = null;
      this.recorder.stop();
    }
    if (!keep) this.recorder = null;
  }

  private async transcribe(run: number): Promise<void> {
    const type = this.recorder?.mimeType || 'audio/webm';
    const blob = new Blob(this.chunks, { type });
    this.chunks = [];
    this.recorder = null;
    if (run !== this.run) return;
    if (Date.now() - this.started < 1000 || blob.size < 1000) return this.missed(run);
    this.phase.set('transcribing');
    const form = new FormData();
    form.append('audio', blob, type.includes('mp4') ? 'reponse.mp4' : type.includes('ogg') ? 'reponse.ogg' : 'reponse.webm');
    try {
      const r = await this.api.post<{ text: string }>(`/api/ai/voice?lang=${whisperLang(this.lang())}`, form);
      if (run !== this.run) return;
      const text = r.text.trim();
      if (!text) return this.missed(run);
      this.misses = 0;
      this.heard.set(text);
      this.phase.set('thinking');
      this.answered.emit(text);
    } catch (e) {
      if (run !== this.run) return;
      this.error.set(messageOf(e));
      this.phase.set('paused');
    }
  }

  /** Nothing heard: ask to repeat, twice at most, then pause. */
  private async missed(run: number): Promise<void> {
    if (++this.misses > 2) {
      this.misses = 0;
      this.error.set('Je n’entends rien. Vérifiez le micro, puis touchez « Reprendre ».');
      this.phase.set('paused');
      return;
    }
    this.phase.set('speaking');
    await speak(this.words().again, this.lang());
    if (run !== this.run) return;
    await this.listen(run);
  }

  private release(): void {
    this.stream?.getTracks().forEach((t) => t.stop());
    this.stream = null;
    this.forget.forEach((f) => f());
    this.forget = [];
  }

  private shutdown(): void {
    this.run++;
    hush();
    this.stopRecording(false);
    this.release();
  }
}
