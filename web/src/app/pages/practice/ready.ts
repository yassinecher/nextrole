import { Component, computed, DestroyRef, inject, input, output, signal } from '@angular/core';
import { Api } from '../../core/api';
import { holdAudio } from '../../core/audio';
import { Ear, Events, Listener } from '../../core/ear';
import { Icon } from '../../core/icons';
import { Door } from '../../core/live';
import { EarLine, LiveEar } from '../../core/live-ear';
import { Mic } from '../../core/mic';
import { SpeechLang, speechLang } from '../../core/speech';
import { SessionLang } from './common';

/**
 * Who hears the call: Gemini Live by default (user decision 2026-12-05); nextrole's own server when Gemini is off, does
 * not answer, or may not be used. The candidate is not asked and not told.
 */
type VoiceChoice = 'google' | 'nextrole';

/** What the call starts with. line: the connection to Gemini's speech recognition, when it is used. */
export interface Ready { mic: Mic; line: EarLine | null; google: boolean }

/** Google's free offer is not for people in the European Economic Area, Switzerland and the United Kingdom. */
const EUROPE = /^(?:Europe\/(?!Istanbul|Moscow|Kiev|Kyiv|Minsk|Belgrade|Sarajevo|Skopje|Podgorica|Tirane|Chisinau)|Arctic\/|Atlantic\/(?:Azores|Canary|Madeira|Reykjavik|Faroe)|Asia\/(?:Nicosia|Famagusta)|Africa\/Ceuta)/;

const SENTENCE: Record<SessionLang, string> = {
  fr: 'Bonjour, je vais commencer mon entretien.',
  en: 'Hello, I am going to start my interview.',
  it: 'Buongiorno, sto per iniziare il mio colloquio.',
  es: 'Hola, voy a empezar mi entrevista.',
  de: 'Guten Tag, ich beginne jetzt mein Vorstellungsgespräch.',
  ar: 'مرحبًا، سأبدأ المقابلة الآن.',
  tn: 'مرحبا، باش نبدا المقابلة توّا.',
};

const words = (text: string) => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);

type Verdict = 'wait' | 'good' | 'weak' | 'unclear' | 'silent';

const SAYS: Record<Verdict, string> = {
  wait: '',
  good: 'C’est bon, je vous entends bien.',
  weak: 'Je vous entends, mais le son est faible. Rapprochez-vous du micro.',
  unclear: 'Je vous comprends mal. Rapprochez-vous du micro, ou choisissez-en un autre.',
  silent: 'Je n’entends rien. Vérifiez votre micro, ou choisissez-en un autre.',
};

/**
 * Before the call: the microphone is tested for real (the candidate reads a sentence and sees what is understood), with
 * the ear the call will use. Nothing is kept; « Réécouter » plays the sound from this page only.
 */
@Component({
  selector: 'nr-call-ready',
  imports: [Icon],
  template: `
    <h2>Testez votre micro</h2>
    @if (error()) {
      <p class="err" role="alert">{{ error() }}</p>
      <div class="row"><button class="act lead" type="button" (click)="open()">Réessayer</button>
        <button class="act" type="button" (click)="closed.emit()">Passer à l’écrit</button></div>
    } @else {
      @if (choice()) {
        <div class="test">
          <div class="line">
            <div class="meter" role="img" [attr.aria-label]="'Niveau du micro'"><span [style.width.%]="level()" [class.low]="level() < 12"></span></div>
            @if (mics().length > 1) {
              <label class="pick"><span>Micro</span>
                <select (change)="change($any($event.target).value)">
                  @for (m of mics(); track m.id) { <option [value]="m.id" [selected]="m.id === micId()">{{ m.name }}</option> }
                </select></label>
            }
          </div>
          <p class="say">Lisez à voix haute : <bdi [attr.dir]="rtl() ? 'rtl' : 'auto'"><b>{{ sentence() }}</b></bdi></p>
          <p class="heard" aria-live="polite" dir="auto">{{ text() || '…' }}</p>
          @if (verdict() !== 'wait') {
            <p class="res" [class.ok]="verdict() === 'good'" role="status">@if (verdict() === 'good') {<svg nrIcon="check"></svg>}{{ says[verdict()] }}</p>
            @if (verdict() !== 'good' && tip()) { <p class="tip">{{ tip() }}</p> }
          }
          @if (text()) {
            <div class="row"><button class="link" type="button" [disabled]="playing()" (click)="replay()">{{ playing() ? 'Écoute en cours…' : 'Réécouter ma voix' }}</button>
              <button class="link" type="button" (click)="again()">Refaire le test</button></div>
          }
        </div>
      }
      <button class="act lead big" type="button" [disabled]="!choice() || !opened()" (click)="go()"><svg nrIcon="mic"></svg>Commencer l’appel</button>
    }
  `,
  styles: `
    :host { display: flex; flex-direction: column; align-items: center; gap: 16px; width: 100%; max-width: 620px; margin: auto; text-align: center; }
    h2 { margin: 0; font-size: 22px; line-height: 1.3; }
    p { margin: 0; }
    .link { border: 0; background: none; padding: 6px; color: var(--bg-accent); font: 600 13px/1.2 var(--font); text-decoration: underline; text-underline-offset: 3px; cursor: pointer; }
    .link:disabled { opacity: .6; cursor: default; }
    .test { width: 100%; box-sizing: border-box; display: flex; flex-direction: column; align-items: center; gap: 12px; padding: 16px; border-radius: var(--r-lg); background: rgba(255,255,255,.07); }
    .line { width: 100%; display: flex; flex-wrap: wrap; align-items: center; gap: 10px 16px; }
    .meter { flex: 1 1 200px; height: 8px; border-radius: 8px; background: rgba(255,255,255,.14); overflow: hidden; }
    .meter span { display: block; height: 100%; border-radius: 8px; background: var(--bg-accent); transition: width .1s linear; }
    .meter span.low { background: rgba(255,255,255,.4); }
    .pick { flex: 1 1 240px; display: flex; align-items: center; gap: 10px; font-size: 13px; color: var(--text-on-brand-muted); }
    .pick select { flex: 1; min-width: 0; height: 38px; padding: 0 10px; border-radius: var(--r-md); border: 1px solid rgba(255,255,255,.25); background: var(--bg-brand-strong); color: inherit; font: 500 13px/1 var(--font); }
    .say { font-size: 14px; line-height: 1.5; color: var(--text-on-brand-muted); }
    .say b { display: block; font-size: 17px; color: var(--text-on-brand); }
    .heard { min-height: 24px; font-size: 15px; line-height: 1.5; color: var(--bg-accent); }
    .res { display: flex; align-items: center; gap: 8px; font-size: 14px; font-weight: 600; color: #ffd2c9; }
    .res.ok { color: var(--bg-accent); }
    .res svg { width: 18px; height: 18px; flex: none; }
    .tip { font-size: 13px; color: var(--text-on-brand-muted); }
    .err { font-size: 14px; line-height: 1.5; color: #ffd2c9; }
    .row { display: flex; gap: 10px; flex-wrap: wrap; justify-content: center; }
    .act { display: inline-flex; align-items: center; justify-content: center; gap: 8px; border: 1px solid rgba(255,255,255,.3); border-radius: var(--r-full); padding: 12px 20px;
      background: transparent; color: inherit; font: 600 14px/1 var(--font); cursor: pointer; }
    .act.lead { background: var(--bg-accent); color: var(--bg-brand-strong); border-color: transparent; }
    .act.big { padding: 15px 28px; font-size: 16px; }
    .act:disabled { opacity: .45; cursor: default; }
    .act svg { width: 18px; height: 18px; }
    :is(.act, .link, select):focus-visible { outline: 3px solid var(--bg-accent); outline-offset: 3px; }
  `,
})
export class CallReady {
  private readonly api = inject(Api);
  /** The session's language: Derja (tn) is heard as Arabic, with its own test sentence. */
  readonly lang = input.required<SessionLang>();
  /** Where Gemini's speech recognition is. */
  readonly door = input.required<() => Promise<Door>>();
  /** Who listens is known: the call can get its voice ready. */
  readonly chosen = output<boolean>();
  readonly ready = output<Ready>();
  readonly closed = output<void>();

  protected readonly says = SAYS;
  protected readonly choice = signal<VoiceChoice | ''>('');
  protected readonly opened = signal(false);
  protected readonly error = signal('');
  protected readonly level = signal(0);
  protected readonly text = signal('');
  protected readonly verdict = signal<Verdict>('wait');
  protected readonly mics = signal<{ id: string; name: string }[]>([]);
  protected readonly micId = signal('');
  protected readonly playing = signal(false);
  protected readonly sentence = computed(() => SENTENCE[this.lang()]);
  private readonly speech = computed<SpeechLang>(() => speechLang(this.lang()));
  protected readonly rtl = computed(() => this.speech() === 'ar');

  private mic: Mic | null = null;
  private line: EarLine | null = null;
  private ear: Listener | null = null;
  private timer: ReturnType<typeof setInterval> | null = null;
  private off: (() => void) | null = null;
  private sound: Int16Array[] = [];
  private since = 0;
  private peak = 0;
  private gone = false;

  constructor() {
    const wake = () => this.mic?.wake();
    document.addEventListener('pointerdown', wake);
    inject(DestroyRef).onDestroy(() => {
      document.removeEventListener('pointerdown', wake);
      this.gone = true;
      this.stopTest();
      // The call has taken them, or nobody needs them.
      this.line?.close();
      this.mic?.close();
    });
    queueMicrotask(() => void this.open());
  }

  /** A hint for the kind of microphone in use. */
  protected tip(): string {
    const name = this.mics().find((m) => m.id === this.micId())?.name ?? '';
    return /bluetooth|airpods|buds|hands-?free|mains libres/i.test(name) ? 'Avec un casque Bluetooth, le son est souvent moins bon : essayez le micro de l’ordinateur.' : '';
  }

  protected async open(): Promise<void> {
    this.error.set('');
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      this.error.set('Ce navigateur ne permet pas d’enregistrer. Passez à l’écrit, ou essayez Chrome, Edge ou Firefox.');
      return;
    }
    const status = this.api.get<{ enabled: boolean }>('/api/ai/live').catch(() => ({ enabled: false }));
    if (!(await this.listenWith())) return;
    const here = Intl.DateTimeFormat().resolvedOptions().timeZone ?? '';
    const google = (await status).enabled && !!this.mic?.pieces && !EUROPE.test(here);
    if (this.gone) return;
    this.use(google ? 'google' : 'nextrole');
  }

  /** Opens the microphone; false: refused or absent. */
  private async listenWith(id?: string): Promise<boolean> {
    try {
      const mic = await Mic.open(id);
      if (this.gone) {
        mic.close();
        return false;
      }
      this.mic = mic;
      this.micId.set(mic.id);
      this.mics.set(await Mic.list());
      this.opened.set(true);
      return true;
    } catch (e) {
      const denied = e instanceof DOMException && (e.name === 'NotAllowedError' || e.name === 'SecurityError');
      this.error.set(denied
        ? 'Le micro est refusé. Autorisez-le (icône à côté de l’adresse du site), puis « Réessayer ». Ou continuez à l’écrit.'
        : 'Aucun micro trouvé. Branchez un micro puis « Réessayer », ou continuez à l’écrit.');
      return false;
    }
  }

  private use(choice: VoiceChoice): void {
    this.choice.set(choice);
    this.chosen.emit(choice === 'google');
    this.again();
  }

  protected async change(id: string): Promise<void> {
    this.stopTest();
    this.line?.close();
    this.line = null;
    this.mic?.close();
    this.opened.set(false);
    if (await this.listenWith(id)) this.again();
  }

  /** Starts the test: the next words are written as they are understood. */
  protected again(): void {
    this.stopTest();
    const mic = this.mic;
    if (!mic || !this.choice()) return;
    this.text.set('');
    this.verdict.set('wait');
    this.sound = [];
    this.peak = 0;
    this.since = performance.now();
    const on: Events = { heard: (t) => this.text.set(t) };
    if (this.choice() === 'google') {
      this.line ??= new EarLine(mic, this.door(), () => {
        // Gemini does not answer: the nextrole server listens, and the candidate is not told.
        this.line = null;
        this.use('nextrole');
      });
      this.ear = new LiveEar(this.line, this.speech(), on);
      this.ear.guard(false);
    } else {
      this.line?.close();
      this.line = null;
      this.ear = new Ear(mic.stream, this.speech(), (t) => t.slice(-160), on);
    }
    this.ear.wake();
    this.off = mic.listen((s) => {
      this.peak = Math.max(this.peak, s.level);
      // A voice at arm's length fills about half of the bar.
      this.level.set(Math.min(100, Math.sqrt(s.level) * 220));
      if (this.sound.length < 200) this.sound.push(s.pcm);
    });
    this.timer = setInterval(() => this.judge(), 300);
  }

  private judge(): void {
    const ear = this.ear;
    if (!ear || this.playing()) return;
    const said = words(this.text());
    const want = words(this.sentence());
    const found = want.filter((w) => said.includes(w)).length / want.length;
    if (found >= 0.6) this.verdict.set(this.peak < 0.02 ? 'weak' : 'good');
    else if (said.length && ear.quiet() > 2500 && !ear.busy()) this.verdict.set(said.length >= 12 ? 'good' : 'unclear');
    else if (!said.length && this.peak < 0.008 && performance.now() - this.since > 7000) this.verdict.set('silent');
    else if (!said.length && this.peak > 0.02 && performance.now() - this.since > 12000) this.verdict.set('unclear');
  }

  /** Plays what the microphone took: from this page, it is sent nowhere. */
  protected replay(): void {
    if (!this.sound.length) return;
    const length = this.sound.reduce((n, p) => n + p.length, 0);
    const ctx = new AudioContext();
    const buffer = ctx.createBuffer(1, length, 16000);
    const out = buffer.getChannelData(0);
    let at = 0;
    for (const p of this.sound) for (const v of p) out[at++] = v / 32768;
    const node = ctx.createBufferSource();
    node.buffer = buffer;
    node.connect(ctx.destination);
    this.ear?.hold(true);
    this.playing.set(true);
    const forget = holdAudio({ stop: () => void ctx.close() });
    node.onended = () => {
      forget();
      void ctx.close();
      this.playing.set(false);
    };
    node.start();
  }

  protected go(): void {
    const mic = this.mic;
    if (!mic) return;
    this.stopTest();
    const line = this.line;
    this.mic = this.line = null;
    this.ready.emit({ mic, line, google: this.choice() === 'google' });
  }

  private stopTest(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.off?.();
    this.off = null;
    this.ear?.close();
    this.ear = null;
    this.level.set(0);
  }
}
