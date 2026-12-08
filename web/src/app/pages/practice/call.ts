import { Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { Router } from '@angular/router';
import { Api, ApiError } from '../../core/api';
import { VoiceMeter, voiceTime } from '../../core/voice-meter';
import { langTag } from '../../core/bidi';
import { guardAudio, holdRequest } from '../../core/audio';
import { Ear, Events, Listener, softSignal } from '../../core/ear';
import { Icon } from '../../core/icons';
import { Door, LiveVoice } from '../../core/live';
import { EarLine, LiveEar } from '../../core/live-ear';
import { Mic } from '../../core/mic';
import { hush, pageSpeaks, pauseSpeech, preloadSpeech, resumeSpeech, speak, speechLang, speechRefused, SpeechLang, unlockSpeech } from '../../core/speech';
import { asksAgain, patience } from '../../core/turn';
import { KIND_LABEL, Question, Session, SpokenMetrics } from './common';
import { CallReady, Ready } from './ready';

type State = 'ready' | 'starting' | 'speaking' | 'listening' | 'thinking' | 'paused' | 'blocked' | 'ending';

/**
 * What the call hands to the page for one answer. more: the same answer, longer (the candidate had something to add).
 * next: the next question is to be written from it (Gemini's voice finds its own).
 */
export interface SpokenAnswer { question: Question; text: string; metrics: SpokenMetrics | null; more: boolean; next: boolean }

/** The times of one answer, in milliseconds, for the speed checks (console and window.__nrCallTimes). */
interface Times { question: number; toVoice: number | null }

const WORDS: Record<SpeechLang | 'tn', { thanks: string[]; again: string; wait: string; end: string }> = {
  fr: { thanks: ['Merci.', 'D’accord.', 'Très bien.'], again: 'Je n’ai pas bien entendu. Vous pouvez répéter ?',
    wait: 'Un instant, je prépare la question suivante.', end: 'Merci, voici votre rapport.' },
  en: { thanks: ['Thank you.', 'Okay.', 'Very good.'], again: 'Sorry, I did not catch that. Could you say it again?',
    wait: 'One moment, I am preparing the next question.', end: 'Thank you, here is your report.' },
  it: { thanks: ['Grazie.', 'D’accordo.', 'Molto bene.'], again: 'Non ho sentito bene. Può ripetere?',
    wait: 'Un momento, preparo la prossima domanda.', end: 'Grazie, ecco il suo rapporto.' },
  es: { thanks: ['Gracias.', 'De acuerdo.', 'Muy bien.'], again: 'No le he oído bien. ¿Puede repetir?',
    wait: 'Un momento, preparo la siguiente pregunta.', end: 'Gracias, aquí tiene su informe.' },
  de: { thanks: ['Danke.', 'In Ordnung.', 'Sehr gut.'], again: 'Ich habe Sie nicht gut verstanden. Können Sie das wiederholen?',
    wait: 'Einen Moment, ich bereite die nächste Frage vor.', end: 'Danke, hier ist Ihr Bericht.' },
  ar: { thanks: ['شكرًا.', 'حسنًا.', 'جيّد جدًّا.'], again: 'لم أسمعك جيدًا. هل يمكنك أن تعيد؟',
    wait: 'لحظة من فضلك، أُحضّر السؤال التالي.', end: 'شكرًا، هذا تقريرك.' },
  tn: { thanks: ['يعيشك.', 'باهي.', 'مريقل.'], again: 'ما سمعتكش مليح. تنجم تعاود؟',
    wait: 'لحظة، نحضّر في السؤال الجاي.', end: 'يعيشك، هاو التقرير متاعك.' },
};

/** A sound or a word that is no answer: said over the question, it only stopped the AI. */
const NOTHING = /^(?:oui|ok|okay|d['’]accord|hum+|euh+|merci|très bien|yes|thank you|thanks|نعم|أه|إيه|باهي|يعيشك|[\s.,!…])*$/i;

/** The same answer, but for the spelling of a few words (« 2 minutes », « deux minutes »): the AI does not read it again. */
const alike = (a: string, b: string): boolean => {
  const count = (t: string) => t.split(/\s+/).filter(Boolean).length;
  return a === b || (!!a && !!b && count(a) === count(b));
};

/** The question alone, without the few words said before it (« D’accord, six microservices. »). */
const questionOf = (said: string): string => {
  const parts = said.trim().split(/(?<=[.!?؟…])\s+/);
  return (parts.length > 1 && !/[?؟]/.test(parts[0]) ? parts.slice(1).join(' ') : said.trim()).slice(0, 600);
};

/**
 * The practice session as a phone call (S03, voice by default). The AI says the question, then listens: the
 * answer becomes text while it is being said, and at each pause the AI reads what was said so far to know
 * whether it is complete (core/turn). It never cuts: a person who looks for their words is left in peace, a
 * long answer gets a soft signal only, and if they speak while the AI does, the AI stops and listens.
 * When the answer is over, the AI says in a few words what it understood, then asks the next question, which
 * comes from that answer. The corrections wait for the end, in the report. Only the text is kept, never the sound.
 *
 * Two voices: Gemini Live (core/live, core/live-ear), quick, by default; nextrole's own (core/speech, core/ear) when Gemini
 * may not be used (Europe) or does not answer. The candidate is not asked, and not told who listens.
 */
@Component({
  selector: 'nr-practice-call',
  imports: [Icon, CallReady],
  template: `
    <div class="call" role="dialog" aria-modal="true" aria-label="Appel d’entraînement">
      <header class="top">
        <button class="ghost" type="button" (click)="toText()" aria-label="Passer à l’écrit"><svg nrIcon="pen"></svg><span>Écrit</span></button>
        <div class="title"><b>{{ session().title }}</b><span>{{ step() }} · <span class="clock" aria-label="Durée de l’appel">{{ mmss(seconds()) }}</span>
          @if (voiceLeft() !== null && state() !== 'ready') { · <span class="clock" [class.low]="voiceLeft()! <= 60" aria-label="Temps de voix restant">reste {{ mmss(voiceLeft()!) }}</span> }</span></div>
        <span class="lang">{{ lang() === 'ar' ? 'ع' : lang().toUpperCase() }}</span>
      </header>
      <div class="bar" role="progressbar" [attr.aria-valuenow]="answered()" aria-valuemin="0" [attr.aria-valuemax]="session().planned">
        <span [style.width.%]="(answered() / session().planned) * 100"></span></div>

      <main class="mid">
        @if (state() === 'ready') {
          @if (meterState() === 'ok') {
            <p class="vt" role="status">Temps de voix pour cet appel : {{ time(voiceLeft() ?? 0) }}. Le compteur tourne seulement quand l’appel est connecté.</p>
            <nr-call-ready [lang]="session().language" [door]="earDoor" (chosen)="prepare($event)" (ready)="begin($event)" (closed)="toText()" />
          } @else if (meterState() === 'refused') {
            <p class="err" role="alert">{{ meterText() }}</p>
            <div class="row">
              <button class="act lead" type="button" (click)="toText()">Continuer à l’écrit</button>
              <button class="act" type="button" (click)="openMeter()">Réessayer</button>
            </div>
          } @else {
            <p class="vt" role="status">Connexion…</p>
          }
        } @else {
        <button type="button" class="avatar" [class]="'avatar ' + state()" [style.--lv]="level()" (click)="tapAvatar()" [attr.aria-label]="avatarLabel()">
          <span class="ring r1"></span><span class="ring r2"></span><span class="face">IA</span>
        </button>
        <div class="state"><p aria-live="polite">{{ stateText() }}</p>
          <span class="wait" aria-hidden="true"><span [style.width.%]="(left() ?? 0) * 100"></span></span></div>
        @if (state() === 'blocked') {
          <p class="err" role="alert">{{ blocked() }}</p>
          <div class="row">
            <button class="act lead" type="button" (click)="retry()">Réessayer</button>
            <button class="act" type="button" (click)="toText()">Passer à l’écrit</button>
          </div>
        } @else {
          @if (saying()) {
            <p class="q" [attr.lang]="tag(lang())" dir="auto">{{ saying() }}</p>
          } @else if (current(); as q) {
            <span class="kind">{{ kindLabel[q.kind] }}</span>
            <p class="q" [attr.lang]="tag(lang())" dir="auto">{{ q.text }}</p>
          }
          @if (state() === 'speaking' && aiTalk()) { <p class="mine">IA <span class="clock">{{ mmss(aiTalk()) }}</span></p> }
          @if (state() === 'listening' && !muted()) {
            @if (talk()) {
              <p class="mine">Vous <span class="clock">{{ mmss(talk()) }}</span>
                @if (long()) { <span class="soft" role="status">{{ long() }}</span> }</p>
            }
            @if (live()) { <p class="live" [attr.lang]="tag(lang())" dir="auto">{{ live() }}</p> }
            <button class="act lead" type="button" (click)="endAnswer(true)"><svg nrIcon="check"></svg>J’ai fini de répondre</button>
          }
          @if (canAdd()) { <button class="act" type="button" (click)="more()">J’ai encore quelque chose à dire</button> }
          @if (notice()) { <p class="err" role="status">{{ notice() }}</p> }
        }

        @if (heard().length) {
          <details class="tr">
            <summary>Transcription ({{ heard().length }})</summary>
            @for (h of heard(); track $index) {
              <p><b>{{ h.n }}.</b> {{ h.text }}</p>
            }
          </details>
        }
        }
      </main>

      @if (state() !== 'ready') {
      <footer class="keys">
        <button class="key" type="button" [class.off]="muted()" [disabled]="state() !== 'listening' && !muted()" (click)="toggleMute()"
                [attr.aria-pressed]="muted()" [attr.aria-label]="muted() ? 'Rallumer le micro' : 'Couper le micro'">
          <span class="disc">@if (muted()) {<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M2 2l20 20M9 9v3a3 3 0 0 0 5.1 2.1M15 9.3V5a3 3 0 0 0-5.9-.6M19 10v2a7 7 0 0 1-.6 2.8M5 10v2a7 7 0 0 0 11.5 5.4M12 19v3"/></svg>} @else {<svg nrIcon="mic"></svg>}</span>
          <span>{{ muted() ? 'Micro coupé' : 'Micro' }}</span></button>
        <button class="key" type="button" [disabled]="!canPause()" (click)="state() === 'paused' ? resume() : pause()">
          <span class="disc"><svg [nrIcon]="state() === 'paused' ? 'play' : 'pause'"></svg></span><span>{{ state() === 'paused' ? 'Reprendre' : 'Pause' }}</span></button>
        <button class="key" type="button" [disabled]="!canSkip()" (click)="skip()">
          <span class="disc"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 5l9 7-9 7V5zM19 5v14"/></svg></span><span>{{ state() === 'listening' ? 'Question suivante' : 'Passer' }}</span></button>
        <button class="key stop" type="button" [disabled]="state() === 'ending'" (click)="stop()">
          <span class="disc"><svg nrIcon="stop"></svg></span><span>Arrêter</span></button>
      </footer>
      }
    </div>
  `,
  styles: `
    .call button:focus-visible, .call summary:focus-visible { outline: 3px solid var(--bg-accent); outline-offset: 3px; }
    .call { position: fixed; inset: 0; z-index: 80; display: flex; flex-direction: column; color: var(--text-on-brand);
      background: radial-gradient(120% 80% at 50% 30%, var(--bg-brand-raised) 0%, var(--bg-brand) 55%, var(--bg-brand-strong) 100%);
      padding: max(12px, env(safe-area-inset-top)) 16px max(16px, env(safe-area-inset-bottom)); box-sizing: border-box; font-family: var(--font); }
    .top { display: flex; align-items: center; gap: 12px; max-width: 720px; width: 100%; margin: 0 auto; }
    .title { flex: 1; min-width: 0; display: flex; flex-direction: column; align-items: center; text-align: center; gap: 2px; }
    .title b { font-size: 15px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 100%; }
    .title > span { font-size: 12px; color: var(--text-on-brand-muted); }
    .clock { font-variant-numeric: tabular-nums; }
    .lang { width: 40px; text-align: center; font-size: 12px; font-weight: 700; color: var(--bg-accent); }
    .ghost { display: inline-flex; align-items: center; gap: 6px; border: 1px solid rgba(255,255,255,.25); background: transparent; color: inherit;
      border-radius: var(--r-full); padding: 8px 12px; font: 600 12px/1 var(--font); cursor: pointer; }
    .ghost svg { width: 14px; height: 14px; }
    .bar { max-width: 720px; width: 100%; margin: 10px auto 0; height: 4px; border-radius: 4px; background: rgba(255,255,255,.15); overflow: hidden; }
    .bar span { display: block; height: 100%; background: var(--bg-accent); transition: width .4s ease; }
    .mid { flex: 1; min-height: 0; overflow-y: auto; scrollbar-width: thin; scrollbar-color: rgba(255,255,255,.3) transparent; display: flex; flex-direction: column; align-items: center; gap: 12px; text-align: center;
      max-width: 640px; width: 100%; margin: 0 auto; padding: 20px 0 12px; }
    .avatar { --lv: 0; position: relative; width: 148px; height: 148px; flex: none; border: 0; padding: 0; background: none; cursor: pointer; margin-top: 8px; }
    .avatar .face { position: absolute; inset: 20px; border-radius: 50%; display: flex; align-items: center; justify-content: center;
      background: radial-gradient(circle at 35% 30%, #effcb4 0%, var(--bg-accent) 40%, #8fbf4a 100%); color: var(--bg-brand-strong);
      font: 700 30px/1 var(--font); box-shadow: 0 0 40px rgba(215,249,104,.3); transition: transform .12s ease;
      transform: scale(calc(1 + var(--lv) * 2)); }
    .avatar .ring { position: absolute; inset: 20px; border-radius: 50%; border: 2px solid rgba(215,249,104,.5); opacity: 0; }
    .avatar.speaking .r1, .avatar.speaking .r2 { animation: wave 1.8s ease-out infinite; }
    .avatar.speaking .r2 { animation-delay: .9s; }
    .avatar.listening .r1 { opacity: .6; transform: scale(calc(1.08 + var(--lv) * 3)); transition: transform .12s ease; }
    .avatar.thinking .face, .avatar.starting .face { animation: breathe 1.4s ease-in-out infinite; }
    .avatar.paused .face, .avatar.blocked .face { filter: grayscale(.8) brightness(.8); }
    @keyframes wave { from { transform: scale(1); opacity: .7; } to { transform: scale(1.5); opacity: 0; } }
    @keyframes breathe { 50% { transform: scale(.93); opacity: .85; } }
    .state { font-size: 14px; font-weight: 600; color: var(--bg-accent); min-height: 30px; display: flex; flex-direction: column; align-items: center; gap: 6px; }
    .state p { margin: 0; }
    .wait { width: 120px; height: 3px; border-radius: 3px; overflow: hidden; }
    .wait span { display: block; height: 100%; margin: 0 auto; border-radius: 3px; background: var(--bg-accent); transition: width .12s linear; }
    .mine { margin: 0; display: flex; gap: 10px; align-items: center; font-size: 15px; font-weight: 700; }
    .soft { padding: 5px 10px; border-radius: var(--r-full); background: rgba(215,249,104,.16); color: var(--bg-accent); font-size: 13px; font-weight: 600; }
    .live { margin: 0; max-width: 560px; font-size: 14px; line-height: 1.5; color: var(--text-on-brand-subtle); }
    .kind { font-size: 11px; letter-spacing: .08em; text-transform: uppercase; color: var(--text-on-brand-muted); font-weight: 700; }
    .q { margin: 0; font-size: clamp(19px, 5vw, 24px); line-height: 1.35; font-weight: 600; }
    .err { margin: 0; font-size: 14px; color: #ffd2c9; max-width: 460px; }
    .row { display: flex; gap: 10px; flex-wrap: wrap; justify-content: center; }
    .act { display: inline-flex; align-items: center; gap: 8px; border: 1px solid rgba(255,255,255,.3); border-radius: var(--r-full); padding: 11px 18px;
      background: transparent; color: inherit; font: 600 14px/1 var(--font); cursor: pointer; }
    .act.lead { background: var(--bg-accent); color: var(--bg-brand-strong); border-color: transparent; }
    .act svg { width: 16px; height: 16px; }
    .tr { width: 100%; box-sizing: border-box; text-align: start; background: rgba(255,255,255,.08); border-radius: var(--r-lg); padding: 12px 14px; }
    .tr summary { cursor: pointer; font-size: 13px; font-weight: 600; }
    .tr p { margin: 8px 0 0; font-size: 13px; line-height: 1.45; color: var(--text-on-brand-subtle); }
    .keys { display: flex; justify-content: center; gap: clamp(12px, 5vw, 28px); padding-top: 10px; }
    .key { display: flex; flex-direction: column; align-items: center; gap: 6px; border: 0; background: none; color: var(--text-on-brand-subtle);
      font: 600 11px/1.2 var(--font); cursor: pointer; width: 68px; }
    .key:disabled { opacity: .4; cursor: default; }
    .key .disc { width: 56px; height: 56px; border-radius: 50%; background: rgba(255,255,255,.12); display: flex; align-items: center; justify-content: center; }
    .key.off .disc { background: #fff; color: var(--bg-brand-strong); }
    .key.stop .disc { background: #d9342b; color: #fff; }
    .key svg { width: 22px; height: 22px; fill: none; stroke: currentColor; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }
    @media (max-height: 760px) { .avatar { width: 108px; height: 108px; margin-top: 0; } .avatar .face, .avatar .ring { inset: 14px; } .avatar .face { font-size: 24px; }
      .mid { padding: 12px 0 8px; gap: 10px; } .key .disc { width: 48px; height: 48px; } }
    .vt { margin: 0 0 6px; max-width: 520px; font-size: 13px; line-height: 1.5; color: var(--text-on-brand-subtle); text-align: center; }
    .clock.low { color: #ffd7a8; font-weight: 600; }
    @media (prefers-reduced-motion: reduce) { .avatar .ring, .avatar .face { animation: none !important; transition: none; } }
  `,
})
export class PracticeCall {
  private readonly api = inject(Api);
  readonly session = input.required<Session>();
  /** The minutes of voice of the plan, counted by the server (ai.voice_sessions). */
  private readonly meter = new VoiceMeter(this.api, () => this.session().id, () => (this.voice ? 'live' : 'own'), (r) => this.timeUp(r));
  protected readonly meterState = signal<'wait' | 'ok' | 'refused'>('wait');
  protected readonly meterText = signal('');
  /** Seconds of voice left in this call. */
  protected readonly voiceLeft = signal<number | null>(null);
  protected readonly time = voiceTime;
  /** The call stopped at the plan's limit: « Réessayer » asks the server again. */
  private outOfTime = false;
  /** The question to start from (the first one without an answer from there). */
  readonly start0 = input(0);
  /** Saves an answer; a function, not an event: the last answer is saved even if the call just closed. */
  readonly save = input.required<(a: SpokenAnswer) => Promise<void>>();
  /** The question Gemini's voice has just asked joins the session. */
  readonly asked = input.required<(text: string) => Promise<void>>();
  /** No question left to ask, and no answer to write one from (a question left aside). */
  readonly needNext = output<void>();
  /** The question on screen changed: the page shows the same one. */
  readonly moved = output<number>();
  /** The candidate goes on in writing. */
  readonly closed = output<void>();
  /** « Arrêter »: every answer sent; the page opens the report. */
  readonly stopped = output<void>();

  protected readonly kindLabel = KIND_LABEL;
  protected readonly state = signal<State>('ready');
  protected readonly index = signal(0);
  protected readonly muted = signal(false);
  protected readonly level = signal(0);
  protected readonly seconds = signal(0);
  protected readonly blocked = signal('');
  /** The call can go on from where it is; otherwise the microphone is tested again. */
  private canGoOn = false;
  /** The last words understood, the length of the answer, and the soft signal of a long one. */
  protected readonly live = signal('');
  protected readonly talk = signal(0);
  protected readonly long = signal('');
  /** Seconds of the AI's voice since the last answer. */
  protected readonly aiTalk = signal(0);
  /** What is left of the silence before the AI speaks (1 to 0); null while there is plenty of time. */
  protected readonly left = signal<number | null>(null);
  protected readonly calm = signal(false);
  protected readonly hearing = signal(false);
  protected readonly notice = signal('');
  /** What was heard, answer by answer (this call only). */
  protected readonly heard = signal<{ n: number; text: string }[]>([]);
  /** Gemini's voice runs the interview, and what it is saying. */
  protected readonly google = signal(false);
  protected readonly saying = signal('');
  /** The last words of the nextrole voice. */
  private spoken = '';
  /**
   * The words Gemini's voice was told to say as they are (the question): known before they are heard, while what it says
   * may come late (2026-12-05: its voice was 4 s ahead of its words, and stopped itself).
   */
  private quoted = '';
  /** Its question is known to the end, about a second before it is heard; and since when, in this turn. */
  private readonly whole = computed(() => /[?؟]/.test(this.saying()));
  private wholeAt = 0;

  protected readonly lang = computed<SpeechLang>(() => speechLang(this.session().language));
  protected readonly tag = langTag;
  /** The few fixed words of the call (« Merci. »), in Derja for a Derja session. */
  private readonly phrases = computed(() => WORDS[this.session().language === 'tn' ? 'tn' : this.lang()]);
  protected readonly current = computed(() => this.session().questions[this.index()] ?? null);
  protected readonly answered = computed(() => this.session().questions.filter((q) => !!q.answer).length);
  protected readonly step = computed(() => `Question ${Math.min(this.index() + 1, this.session().planned)} sur ${this.session().planned}`);
  protected readonly canAdd = computed(() => !!this.last() && (this.state() === 'speaking' || this.state() === 'thinking'));
  protected readonly canPause = computed(() => ['speaking', 'listening', 'paused'].includes(this.state()));
  protected readonly canSkip = computed(() => this.state() === 'listening' || (this.state() === 'speaking' && (!this.google() || this.whole())));

  private mic: Mic | null = null;
  /** Gemini's speech recognition and Gemini's voice, unless nextrole's own took over. */
  private line: EarLine | null = null;
  private voice: LiveVoice | null = null;
  /** The answer being said. */
  private ear: Listener | null = null;
  /** The answer just given, until the next one starts: the candidate may have something to add. */
  private readonly last = signal<{ index: number; ear: Listener } | null>(null);
  /** The last answer's ear, while the AI reacts: a pause stops it too. */
  private watching: Listener | null = null;
  /** Open while the AI asks its question: an answer may start before the end of it. */
  private next: Listener | null = null;
  /** The question Gemini's voice is asking. */
  private target = 0;
  /** The answer cut the question: maybe for nothing, see {@link NOTHING}. */
  private early = false;
  private falseStarts = 0;
  /** The names of the CV (« Spring Boot »): the speech recognition knows them in advance. */
  private readonly names: Promise<string[]> = this.api.get<{ words?: string[] }>('/api/career/context').then((c) => c.words ?? []).catch(() => []);
  private hint = '';
  /** What the AI understood at the last pause. */
  private understood: { text: string; done: boolean | null; say: string; reading: boolean } | null = null;
  private asks = 0;
  private request: AbortController | null = null;
  /** The answer the AI already reacted to, and the silence that gives it the floor again. */
  private replied = '';
  private backAfter = 6000;
  private cutIns = 0;
  private signals = 0;
  private loop: ReturnType<typeof setInterval> | null = null;
  private clockTimer: ReturnType<typeof setInterval> | null = null;
  private pausedFrom: State | null = null;
  /** Grows at each step change: an older step that ends late does nothing. */
  private turn = 0;
  private thanks = 0;
  /** The time of the AI before an answer: how long it spoke, and how long it took to start. */
  private aiMs = 0;
  private aiFrom = 0;
  private aiDelay = 0;
  private readonly aiTimes = new Map<string, { aiSeconds: number; aiDelay?: number }>();
  /** The answers saved in this call: a longer one is not a new take. */
  private readonly kept = new Map<string, string>();
  /** Saves on the way: « Arrêter » waits for them. */
  private readonly saving = new Set<Promise<void>>();
  private readonly times: Times[] = [];

  constructor() {
    guardAudio(inject(Router));
    // The page behind does not scroll during the call.
    const page = document.documentElement.style;
    const overflow = page.overflow;
    page.overflow = 'hidden';
    inject(DestroyRef).onDestroy(() => {
      page.overflow = overflow;
      this.shutdown();
    });
    // The page closes or reloads: the call ends on the server too (the time stays counted).
    const gone = () => void this.meter.end('left');
    addEventListener('pagehide', gone);
    inject(DestroyRef).onDestroy(() => removeEventListener('pagehide', gone));
    void this.names.then((all) => {
      for (const w of all) if (this.hint.length + w.length < 210) this.hint += `${this.hint ? ', ' : ''}${w}`;
    });
    // The first question without an answer. The inputs (session) are only set after the constructor: the meter opens
    // here, not above, or its first call fails and only « Réessayer » worked.
    queueMicrotask(() => {
      void this.openMeter();
      const qs = this.session().questions;
      const first = qs.findIndex((q, i) => i >= this.start0() && !q.answer);
      this.go(first >= 0 ? first : qs.length < this.session().planned ? qs.length : Math.max(0, qs.length - 1));
    });
    // A question written while the candidate answers: its sound is prepared at once.
    effect(() => {
      const qs = this.session().questions;
      const lang = this.lang();
      if (!this.google()) untracked(() => qs.slice(this.index() + 1, this.index() + 3).forEach((q) => void preloadSpeech(q.text, lang)));
    });
  }

  protected mmss(s: number): string {
    return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
  }

  protected stateText(): string {
    switch (this.state()) {
      case 'ready': return '';
      case 'starting': return 'Connexion…';
      case 'speaking': return 'L’IA parle';
      case 'listening':
        if (this.muted()) return 'Micro coupé';
        if (this.left() !== null) return 'Je passe à la suite. Parlez pour continuer.';
        return this.calm() ? 'Prenez votre temps' : this.hearing() ? 'Je vous écoute' : 'À vous';
      case 'thinking': return 'Je réfléchis…';
      case 'paused': return 'En pause';
      case 'blocked': return 'Appel arrêté';
      default: return 'Fin de l’appel';
    }
  }

  protected avatarLabel(): string {
    const s = this.state();
    return s === 'speaking' ? 'Passer la lecture' : s === 'listening' ? 'J’ai fini de répondre' : s === 'paused' ? 'Reprendre' : 'L’IA';
  }

  protected tapAvatar(): void {
    const s = this.state();
    if (s === 'speaking') this.skip();
    else if (s === 'listening') this.endAnswer(true);
    else if (s === 'paused') void this.resume();
  }

  /** Gemini's speech recognition: the server gives an address that works once. */
  protected readonly earDoor = async (): Promise<Door> =>
    this.api.post<Door>('/api/ai/live', { lang: this.session().language, words: (await this.names).filter((w) => w.length <= 60).slice(0, 100) });

  /** The microphone is being tested and we know who will speak: the first words get ready. */
  protected prepare(google: boolean): void {
    this.voice?.close();
    this.voice = google ? new LiveVoice(() => this.api.post<Door>(`/api/coach/practice/sessions/${this.session().id}/call`)) : null;
    if (google) return void this.voice?.open().catch(() => undefined);
    const lang = this.lang();
    this.phrases().thanks.forEach((t) => void preloadSpeech(t, lang));
    const q = this.current();
    if (q) void preloadSpeech(q.text, lang);
    else if (this.session().questions.length < this.session().planned) this.needNext.emit();
  }

  /** « Commencer l’appel ». */
  protected begin(r: Ready): void {
    unlockSpeech();
    this.mic = r.mic;
    this.line = r.line;
    if (r.line) r.line.failed = () => this.deaf();
    this.voice?.unlock();
    this.google.set(!!this.voice);
    this.state.set('starting');
    this.clockTimer ??= setInterval(() => {
      if (this.state() !== 'paused' && this.state() !== 'blocked' && this.state() !== 'ready') this.seconds.update((s) => s + 1);
      if (this.meter.open) this.voiceLeft.set(this.meter.left());
    }, 1000);
    this.loop ??= setInterval(() => this.follow(), 100);
    void this.openTurn();
  }

  /** The first words of the call, or of the part that starts now. */
  private openTurn(): Promise<void> {
    if (!this.google()) return this.ask();
    const i = this.index();
    return this.converse(i, this.order(i, this.answered() ? 'Dites en quelques mots que l’entretien reprend' : 'Dites bonjour en quelques mots'));
  }

  /** canGoOn: « Réessayer » goes on with the call; otherwise the microphone is tested again. */
  private block(text: string, canGoOn = false): void {
    this.canGoOn = canGoOn;
    this.blocked.set(text);
    this.state.set('blocked');
  }

  protected retry(): void {
    unlockSpeech();
    if (this.outOfTime) return void this.moreTime();
    this.blocked.set('');
    if (this.canGoOn && this.mic?.live) return void this.openTurn();
    this.dropEars();
    this.releaseMic();
    this.line?.close();
    this.line = null;
    this.google.set(false);
    this.state.set('ready');
  }

  private go(i: number): void {
    this.index.set(i);
    this.moved.emit(i);
  }

  // ---------------------------------------------------------------- the AI speaks

  /** Its first sound: the time it took, from the candidate's last word. */
  private started(endedAt: number): void {
    this.aiFrom = performance.now();
    if (!endedAt) return;
    this.aiDelay = (this.aiFrom - endedAt) / 1000;
    this.note({ question: this.index() + 1, toVoice: Math.round(this.aiFrom - endedAt) });
  }

  /** The end of its words, or a pause: the AI's time stops. */
  private aiStop(): void {
    if (this.aiFrom) this.aiMs += performance.now() - this.aiFrom;
    this.aiFrom = 0;
  }

  /** The nextrole voice. */
  private async say(text: string, endedAt = 0): Promise<void> {
    this.spoken = text;
    this.quoted = '';
    let first = true;
    await speak(text, this.lang(), () => {
      if (first) this.started(endedAt);
      first = false;
    });
    this.aiStop();
  }

  /** Gemini's voice. null: it was cut, or Google does not answer. */
  private async tell(order: string, endedAt = 0): Promise<string | null> {
    this.saying.set('');
    this.wholeAt = 0;
    this.quoted = [...order.matchAll(/«\s*([^»]*?)\s*»/g)].map((m) => m[1]).join(' ');
    const said = await this.voice!.say(order, {
      start: () => {
        this.state.set('speaking');
        this.started(endedAt);
      },
      words: (t) => {
        this.saying.set(t);
        if (!this.wholeAt && this.whole()) this.wholeAt = performance.now();
      },
    });
    this.aiStop();
    return said;
  }

  /** What Gemini's voice must do, between brackets (it never reads that aloud): react, then ask a question. */
  private order(target: number, first: string): string {
    const q = this.session().questions[target];
    if (target >= this.session().planned) return `[C’était la dernière question. Dites seulement : « ${this.phrases().end} » Pas de question.]`;
    return `[${first}, puis posez ${q ? `exactement cette question : « ${q.text} »` : `la question ${target + 1} du plan`}.]`;
  }

  /**
   * One turn of Gemini's voice: a few words about the answer just given, then a question. The ones chosen in advance are
   * asked as they are; the others come from the answers, and join the session once they have been said.
   */
  private async converse(target: number, order: string, endedAt = 0, saved?: Promise<void>): Promise<void> {
    const mine = ++this.turn;
    this.target = target;
    this.state.set('thinking');
    this.next?.close();
    this.next = this.open();
    this.next.guard(true);
    let said = await this.tell(order, endedAt);
    if (!said && mine === this.turn) said = await this.tell(order, endedAt);
    if (mine !== this.turn) return;
    if (!said) {
      // Gemini does not answer (too many people use Google's free offer): the call goes on with the nextrole voice, without a
      // word about it (user decision 2026-12-05).
      this.voice?.close();
      this.voice = null;
      this.google.set(false);
      this.saying.set('');
      this.go(target);
      return this.ask(saved);
    }
    if (target >= this.session().planned) return this.leave();
    await this.arrive();
  }

  /** Gemini has asked its question: the candidate answers, while a new question joins the session. */
  private async arrive(): Promise<void> {
    const mine = this.turn;
    const there = () => this.session().questions[this.target];
    // Their first words are not lost meanwhile.
    this.next?.guard(false);
    if (!there()) {
      await this.asked()(questionOf(this.saying()));
      for (let i = 0; i < 50 && !there(); i++) await new Promise((r) => setTimeout(r, 20));
    }
    if (mine !== this.turn) return;
    const q = there();
    if (!q) return this.block('La question n’a pas pu être gardée. Vos réponses sont gardées : réessayez, ou continuez à l’écrit.', true);
    this.go(this.target);
    this.listen(q);
  }

  /** The nextrole voice says the current question (the sound is usually ready), then listens. */
  private async ask(saved?: Promise<void>): Promise<void> {
    const mine = ++this.turn;
    const q = this.current();
    if (!q) return this.waitNext(mine, saved);
    this.state.set('speaking');
    this.next?.close();
    this.next = this.open(q);
    this.next.guard(true);
    await this.say(q.text);
    if (mine !== this.turn) return;
    if (speechRefused()) return this.block('Le navigateur attend un geste pour lancer le son. Touchez « Réessayer ».', true);
    this.listen(q);
  }

  /** The next question is being written, from the answer just given. */
  private async waitNext(mine: number, saved?: Promise<void>): Promise<void> {
    const s = this.session();
    if (s.questions.length >= s.planned) return this.finishCall();
    this.state.set('thinking');
    const lang = this.lang();
    const since = performance.now();
    const waitTimer = setTimeout(() => { if (mine === this.turn) void speak(this.phrases().wait, lang); }, 3500);
    await saved;
    if (mine === this.turn && !this.current()) this.needNext.emit();
    await new Promise<void>((resolve) => {
      const check = setInterval(() => {
        if (mine !== this.turn || this.current() || performance.now() - since > 40000) {
          clearInterval(check);
          resolve();
        }
      }, 100);
    });
    clearTimeout(waitTimer);
    if (mine !== this.turn) return;
    if (!this.current()) return this.block('La question suivante n’arrive pas. Vos réponses sont gardées : réessayez, ou continuez à l’écrit.', true);
    await this.ask();
  }

  // ---------------------------------------------------------------- the candidate answers

  private listen(q: Question): void {
    // Unplugged, taken by another app, or the page is being left.
    if (!this.mic?.live) {
      this.releaseMic();
      return this.block('Le micro s’est arrêté. Vérifiez-le puis touchez « Réessayer », ou continuez à l’écrit.');
    }
    const ear = this.next ?? this.open(q);
    this.next = null;
    this.dropEars();
    this.aiTimes.set(q.id, { aiSeconds: Math.round(this.aiMs / 100) / 10, ...(this.aiDelay ? { aiDelay: Math.round(this.aiDelay * 10) / 10 } : {}) });
    this.aiMs = this.aiDelay = this.asks = this.cutIns = this.signals = 0;
    this.understood = null;
    this.replied = '';
    this.live.set('');
    this.saying.set('');
    this.talk.set(0);
    this.aiTalk.set(0);
    this.long.set('');
    this.notice.set('');
    ear.guard(false);
    if (!this.early) ear.wake();
    this.ear = ear;
    this.state.set('listening');
    // After the last question, the report opens without waiting for this sentence.
    if (!this.google() && this.index() + 1 >= this.session().planned) void preloadSpeech(this.phrases().end, this.lang());
  }

  /** before: the words of this answer that another ear already wrote. */
  private open(q?: Question | null, before = ''): Listener {
    const on: Events = {
      level: (l) => this.level.set(Math.min(0.12, l)),
      heard: (t) => this.live.set(t.length > 170 ? `… ${t.slice(-170).replace(/^\S*\s/, '')}` : t),
      voice: (since) => this.cutIn(ear, since),
      ai: () => `${this.spoken} ${this.quoted} ${this.saying()}`.trim(),
      failed: () => this.notice.set('Le serveur ne répond pas : des mots peuvent manquer. Continuez, ou passez à l’écrit.'),
    };
    const ear: Listener = this.line ? new LiveEar(this.line, this.lang(), on)
      : new Ear(this.mic!.stream, this.lang(), (t) => [this.hint, (t || q?.text || '').slice(-160)].filter(Boolean).join('. '), on, before);
    return ear;
  }

  /** Gemini's speech recognition does not answer any more: the nextrole server writes the rest of the answer, without a word. */
  private deaf(): void {
    this.line = null;
    const other = (old: Listener) => {
      const ear = this.open(this.current(), old.text());
      old.close();
      return ear;
    };
    if (this.next) (this.next = other(this.next)).guard(true);
    const last = this.last();
    if (last) {
      const ear = other(last.ear);
      ear.guard(true);
      this.last.set({ ...last, ear });
    }
    if (!this.ear) return;
    this.ear = other(this.ear);
    if (this.muted() || this.state() === 'paused') this.ear.hold(true);
    else this.ear.wake();
  }

  /** Ten times a second while the candidate answers: did they finish? Is it long? */
  private follow(): void {
    if (this.state() === 'speaking') this.aiTalk.set(Math.floor((this.aiMs + (this.aiFrom && performance.now() - this.aiFrom)) / 1000));
    const ear = this.ear;
    if (!ear || this.state() !== 'listening' || this.muted()) return;
    const text = ear.text();
    const quiet = ear.quiet();
    const busy = ear.busy();
    if (this.early && !busy && quiet > 1500 && NOTHING.test(text)) return this.askAgain();
    const seconds = Math.floor(ear.seconds());
    this.talk.set(seconds);
    const step = seconds >= 180 ? 2 : seconds >= 120 ? 1 : 0;
    if (step > this.signals) {
      this.signals = step;
      softSignal();
      this.long.set(`${step + 1} min : pensez à conclure`);
    }
    const known = this.understood && alike(this.understood.text, text) ? this.understood : null;
    if (text && !known && !alike(text, this.replied) && quiet > (this.asks > 8 ? 900 : 400) && !busy) void this.understand(text);
    const wait = text && alike(text, this.replied) ? this.backAfter : patience(text, this.lang(), known?.done ?? null);
    const rest = wait - quiet;
    this.hearing.set(!!text || busy);
    this.calm.set(quiet > 3000 && rest > 2500);
    this.left.set(text && !busy && !known?.reading && quiet > 3000 && rest <= 2500 ? Math.max(0, rest / 2500) : null);
    if (text && !busy && rest <= 0) this.endAnswer();
  }

  /** The AI was stopped for nothing (a cough, « d’accord »): it asks its question again. */
  private askAgain(): void {
    this.early = false;
    this.falseStarts++;
    this.repeat('On vous a coupé par erreur : reposez votre question en entier');
  }

  /** The same question once more. */
  private repeat(order: string): void {
    this.ear?.close();
    this.ear = null;
    if (this.google()) void this.converse(this.index(), `[${order}.]`);
    else void this.ask();
  }

  /** A pause: the AI reads the words so far. Is the answer complete, and what will it say about it? */
  private async understand(text: string): Promise<void> {
    const mine = { text, done: null as boolean | null, say: '', reading: true };
    this.understood = mine;
    const q = this.current();
    if (!q || ++this.asks > 25) {
      mine.reading = false;
      return;
    }
    this.request?.abort();
    const request = holdRequest();
    this.request = request;
    const late = setTimeout(() => request.abort(), 4500);
    try {
      const xsrf = decodeURIComponent(/(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1] ?? '');
      const r = await fetch(`/api/coach/practice/sessions/${this.session().id}/questions/${q.id}/listen`, {
        method: 'POST', credentials: 'include', signal: request.signal, body: JSON.stringify({ text: text.slice(-5900) }),
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': xsrf },
      });
      if (!r.ok) return;
      const b = (await r.json()) as { done: boolean | null; say: string };
      mine.done = b.done;
      mine.say = b.say;
      if (b.done && b.say && !this.google()) void preloadSpeech(b.say, this.lang());
    } catch {
      // Too late or no answer: the words alone decide (core/turn).
    } finally {
      mine.reading = false;
      clearTimeout(late);
      request.abort();
    }
  }

  /** The answer is over. byHand: the candidate said so. */
  protected endAnswer(byHand = false): void {
    const q = this.current();
    if (this.ear && q && this.state() === 'listening') void this.reply(this.ear, q, byHand);
  }

  /** A few words about the answer, while it is saved; then the next question, which comes from it. */
  private async reply(ear: Listener, q: Question, byHand: boolean): Promise<void> {
    const mine = ++this.turn;
    const endedAt = performance.now() - (byHand ? 0 : ear.quiet());
    if (this.muted()) this.toggleMute();
    this.left.set(null);
    this.level.set(0);
    this.early = false;
    if (!ear.text() || (this.google() && ear.quiet() < 900)) {
      // The last words may be on their way.
      this.state.set('thinking');
      await ear.flush();
      if (mine !== this.turn) return;
      if (!ear.text()) return this.again(mine, ear);
    }
    const text = ear.text();
    if (asksAgain(text, this.lang())) return this.repeat('Le candidat n’a pas bien compris : reposez seulement votre question, plus simplement');
    const known = this.understood && alike(this.understood.text, text) ? this.understood.say : '';
    const again = alike(text, this.replied);
    this.replied = text;
    const saved = this.keep(q, ear);
    this.ear = null;
    this.last.set({ index: this.index(), ear });
    this.watching = ear;
    if (this.google()) {
      ear.guard(true);
      const target = this.index() + 1;
      const order = this.order(target, again ? 'On vous a coupé par erreur : reprenez depuis le début' : 'Réagissez en une phrase');
      return this.converse(target, again ? order : `${text.slice(-5000)}\n${order}`, endedAt, saved);
    }
    this.state.set('speaking');
    if (!again) {
      ear.guard(true);
      await this.say(known || this.phrases().thanks[this.thanks++ % 3], endedAt);
      if (mine !== this.turn) return;
      // They were adding something over the AI's last words (known a little late): the same answer goes on.
      const adding = await ear.speaking?.();
      if (mine !== this.turn) return;
      if (adding) {
        this.cutIns++;
        return this.more();
      }
      ear.guard(false);
    }
    ear.hold(true);
    this.watching = null;
    this.go(this.index() + 1);
    await this.ask(saved);
  }

  /**
   * The candidate speaks while the AI does: the AI stops. During its first words, they were not done; during its
   * question, they answer already. Gemini's speech recognition says so only for words that the AI is not saying (its
   * own voice from a loudspeaker, a noise, « oui » do not count: core/live-ear), about a second late: what they meant
   * is judged from when they started (since). Never after two false starts.
   */
  private cutIn(ear: Listener, since = performance.now()): void {
    const q = this.current();
    const speaking = this.state() === 'speaking';
    const allowed = this.cutIns < 2 && this.falseStarts < 2
      && (speaking ? pageSpeaks() || !!this.voice?.speaks() : this.google() && this.state() === 'thinking' && !!this.last());
    if (!allowed) {
      ear.guard(true);
    } else if (this.google()) {
      if (this.last() && !(this.wholeAt && this.wholeAt < since)) {
        this.cutIns++;
        this.more(2500);
      } else if (this.next) {
        this.early = true;
        this.answerNow();
      }
    } else if (ear === this.last()?.ear) {
      this.cutIns++;
      this.more();
    } else if (ear === this.next && q) {
      const mine = ++this.turn;
      hush();
      this.early = true;
      // The time the AI spoke is counted first.
      setTimeout(() => { if (mine === this.turn) this.listen(q); });
    }
  }

  /** Gemini's question is known: the candidate answers without waiting for its end. */
  private answerNow(): void {
    const mine = ++this.turn;
    this.voice?.stop();
    setTimeout(() => { if (mine === this.turn) void this.arrive(); });
  }

  /** « J’ai encore quelque chose à dire »: the AI stops, and the same answer goes on. back: the silence that gives it the floor again. */
  protected more(back = 6000): void {
    const last = this.last();
    if (!last || (this.state() !== 'speaking' && this.state() !== 'thinking')) return;
    this.turn++;
    hush();
    this.voice?.stop();
    this.backAfter = back;
    this.last.set(null);
    this.watching = null;
    this.next?.close();
    this.next = null;
    this.saying.set('');
    if (this.index() !== last.index) this.go(last.index);
    last.ear.guard(false);
    last.ear.hold(false);
    last.ear.wake();
    this.ear = last.ear;
    this.state.set('listening');
  }

  private async again(mine: number, ear: Listener): Promise<void> {
    ear.hold(true);
    this.state.set('speaking');
    if (this.google()) await this.tell('[Vous n’avez rien entendu de clair : dites-le en une phrase courte et demandez de répéter.]');
    else await this.say(this.phrases().again);
    if (mine !== this.turn) return;
    this.saying.set('');
    ear.hold(false);
    ear.wake();
    this.state.set('listening');
  }

  /** Saves the answer once its last words are read. */
  private keep(q: Question, ear: Listener, last = false): Promise<void> {
    const saving = ear.flush(last).then(async () => {
      const text = ear.text().slice(0, 6000).trim();
      if (!text || this.kept.get(q.id) === text) return;
      const more = this.kept.has(q.id);
      this.kept.set(q.id, text);
      this.heard.update((h) => [...h.filter((x) => x.n !== q.position), { n: q.position, text }].sort((a, b) => a.n - b.n));
      await this.save()({ question: q, text, metrics: { ...ear.figures(), ...this.aiTimes.get(q.id) }, more, next: !this.google() });
    });
    this.saving.add(saving);
    void saving.finally(() => this.saving.delete(saving));
    return saving;
  }

  // ---------------------------------------------------------------- the buttons

  protected toggleMute(): void {
    const on = !this.muted();
    this.muted.set(on);
    this.mic?.mute(on);
    this.ear?.hold(on);
    if (!on) this.ear?.wake();
  }

  /** Pause where it is: the voice stops mid-sentence, the microphone is cut, the clock stops. */
  protected pause(): void {
    const s = this.state();
    if (s === 'speaking') {
      this.watching?.hold(true);
      this.next?.hold(true);
      this.aiStop();
      pauseSpeech();
      this.voice?.pause();
    }
    if (s === 'listening') {
      this.ear?.hold(true);
      this.mic?.mute(true);
    }
    this.left.set(null);
    this.pausedFrom = s;
    this.state.set('paused');
    // The time paused is not counted: the call closes on the server, « Reprendre » opens another with what is left.
    void this.meter.end('left');
  }

  protected async resume(): Promise<void> {
    if (!this.meter.open) {
      try {
        this.voiceLeft.set((await this.meter.start()).grantedSeconds);
      } catch (e) {
        return this.timeUp('refused', e);
      }
    }
    const from = this.pausedFrom;
    this.pausedFrom = null;
    if (from === 'speaking') {
      this.state.set('speaking');
      this.watching?.hold(false);
      this.next?.hold(false);
      this.aiFrom = performance.now();
      resumeSpeech();
      this.voice?.resume();
    } else if (from === 'listening') {
      this.mic?.mute(this.muted());
      if (!this.muted()) {
        this.ear?.hold(false);
        this.ear?.wake();
      }
      this.state.set('listening');
    } else {
      void this.openTurn();
    }
  }

  /** Speaking: cuts the AI. Listening: what was said is an answer; with nothing said, the question is left aside. */
  protected skip(): void {
    if (!this.canSkip()) return;
    if (this.state() === 'speaking') return this.google() ? this.answerNow() : hush();
    if (this.ear && (this.ear.text() || this.ear.busy())) return this.endAnswer(true);
    this.dropEars();
    const target = this.index() + 1;
    if (this.google()) return void this.converse(target, this.order(target, 'Le candidat passe cette question : dites « d’accord »'));
    this.go(target);
    void this.ask();
  }

  /** « Arrêter »: the sound stops, the microphone is released, the answer in progress is kept, then the report. */
  protected async stop(): Promise<void> {
    const q = this.current();
    const ear = this.ear;
    this.turn++;
    hush();
    this.voice?.stop();
    if (q && ear) void this.keep(q, ear, true);
    await this.leave();
  }

  /** Opens the call's meter: its grant is the time left today, this week, this month and for this session. */
  protected async openMeter(): Promise<void> {
    this.meterState.set('wait');
    try {
      this.voiceLeft.set((await this.meter.start()).grantedSeconds);
      this.meterState.set('ok');
    } catch (e) {
      this.meterText.set(e instanceof ApiError && e.status === 429 ? `${e.message} Vous pouvez continuer à l’écrit.`
        : 'Le temps de voix ne répond pas. Réessayez, ou continuez à l’écrit.');
      this.meterState.set('refused');
    }
  }

  /**
   * The server stopped the call (the plan's limit, or another call opened elsewhere): the voice stops, the answer in
   * progress is kept, the candidate goes on in writing or comes back later.
   */
  private timeUp(reason: string, error?: unknown): void {
    const q = this.current();
    const ear = this.ear;
    this.turn++;
    hush();
    this.voice?.stop();
    if (q && ear) void this.keep(q, ear, true);
    this.dropEars();
    this.mic?.mute(true);
    this.outOfTime = true;
    this.voiceLeft.set(0);
    const text = error instanceof ApiError && error.status === 429 ? error.message
      : reason === 'limit' ? 'Le temps de voix de votre forfait est écoulé pour le moment. Vos réponses sont gardées.'
        : 'L’appel s’est arrêté (il a été ouvert ailleurs, ou la connexion a été perdue). Vos réponses sont gardées.';
    this.block(`${text} Continuez à l’écrit, ou réessayez plus tard.`);
  }

  /** « Réessayer » after the limit: the server says whether time is left. */
  private async moreTime(): Promise<void> {
    try {
      this.voiceLeft.set((await this.meter.start()).grantedSeconds);
    } catch (e) {
      return this.timeUp('refused', e);
    }
    this.outOfTime = false;
    this.blocked.set('');
    this.mic?.mute(this.muted());
    if (this.mic?.live) return void this.openTurn();
    this.state.set('ready');
    this.meterState.set('ok');
  }

  protected toText(): void {
    this.shutdown();
    this.closed.emit();
  }

  private async finishCall(): Promise<void> {
    const mine = ++this.turn;
    this.state.set('ending');
    this.last()?.ear.guard(false);
    await speak(this.phrases().end, this.lang());
    if (mine === this.turn) await this.leave();
  }

  /** Every answer is saved, then the page opens the report. */
  private async leave(): Promise<void> {
    this.state.set('ending');
    void this.meter.end('done');
    this.releaseMic();
    await Promise.allSettled([...this.saving]);
    this.dropEars();
    this.stopped.emit();
  }

  private dropEars(): void {
    this.request?.abort();
    this.ear?.close();
    this.last()?.ear.close();
    this.next?.close();
    this.ear = this.next = this.watching = null;
    this.last.set(null);
    this.left.set(null);
    this.level.set(0);
  }

  private releaseMic(): void {
    this.mic?.close();
    this.mic = null;
  }

  private shutdown(): void {
    void this.meter.end('left');
    this.turn++;
    hush();
    this.voice?.close();
    this.voice = null;
    this.dropEars();
    this.line?.close();
    this.line = null;
    this.releaseMic();
    if (this.clockTimer) clearInterval(this.clockTimer);
    if (this.loop) clearInterval(this.loop);
    this.clockTimer = this.loop = null;
  }

  /** Keeps the times of the current answer; they are printed in the console for the speed checks. */
  private note(t: Times): void {
    this.times.push(t);
    (window as unknown as { __nrCallTimes: Times[] }).__nrCallTimes = this.times;
    console.info('[appel] temps (ms)', JSON.stringify(t));
  }
}
