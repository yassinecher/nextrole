import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { SpeechLang, speak, unlockSpeech, voiceName } from '../../core/speech';
import { Voice } from '../../core/voice';
import { VoiceAgent } from './voice-agent';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import {
  CONTRACTS, Entry, InterviewView, KINDS, LEVELS, Language, ProfileView, Proposal, Turn, WORK_MODES, label, levelLabel,
} from './model';

/** The editable copy of a proposal: lists as plain text, turned back on « Ajouter ». */
interface EntryDraft extends Omit<Entry, 'id' | 'source'> { bulletsText: string; toolsText: string }
interface Draft { turn: Turn; profile: NonNullable<Proposal['profile']>; entries: EntryDraft[]; skills: string; languages: Language[] }

const FIELDS: { key: 'target' | 'alsoOpen' | 'city' | 'available' | 'priorities'; label: string }[] = [
  { key: 'target', label: 'Poste visé' }, { key: 'alsoOpen', label: 'Aussi ouvert à' }, { key: 'city', label: 'Ville' },
  { key: 'available', label: 'Disponible' }, { key: 'priorities', label: 'Ce qui compte pour vous' },
];

/** S23: the onboarding interview, one question at a time, with what the AI proposes to add. */
@Component({
  selector: 'nr-career-interview',
  imports: [FormsModule, RouterLink, Icon, Modal, Confirm, Voice, VoiceAgent],
  styleUrl: '../../../design/boards/S23-onboarding-interview.css',
  template: `
    @if (error()) {
      <main class="main"><div class="callout danger" role="alert">{{ error() }}</div></main>
    } @else if (!iv()) {
      <main class="main"><div class="loading sk"><span class="spin"></span>Chargement…</div></main>
    } @else if (mode() === 'ask') {
      <main class="vchoice">
        <div class="vc-card">
          <span class="vc-orb" aria-hidden="true"><svg nrIcon="mic"></svg></span>
          <span class="ov c-brand">Entretien de départ · 6 thèmes</span>
          <h1 class="h22">On le fait à la voix ?</h1>
          <p class="p13 c-sec">L’IA vous pose les questions à voix haute. Vous répondez en parlant, comme un appel. Seul le texte est gardé, jamais le son.</p>
          <div class="vc-lang">
            <span class="c11s c-sec">L’IA parle</span>
            <div class="seg" role="group" aria-label="Langue de l’entretien">
              @for (l of langs; track l.v) {
                <button type="button" [class.is-active]="speechLang() === l.v" [attr.aria-pressed]="speechLang() === l.v" [attr.lang]="l.v === 'ar' ? 'ar' : null"
                  [disabled]="busy()" (click)="setLang(l.v)">{{ l.label }}</button>
              }
            </div>
            <button class="btn btn-ghost btn-sm" type="button" (click)="tryVoice()"><svg nrIcon="play"></svg>Écouter la voix{{ voice() ? ' · ' + voice() : '' }}</button>
          </div>
          <button class="btn btn-primary btn-lg vc-btn" type="button" (click)="startVoice()"><svg nrIcon="mic"></svg>Oui, à la voix</button>
          <button class="btn btn-ghost vc-btn" type="button" (click)="mode.set('text')"><svg nrIcon="pen"></svg>Non, je préfère écrire</button>
          <p class="c11 c-sec">Il faut un micro. Vous pouvez passer à l’écrit à tout moment.</p>
        </div>
      </main>
    } @else {
      @let i = iv()!;
      @if (mode() === 'voice') {
        <nr-voice-agent [question]="current()?.question ?? null" [theme]="current() ? i.themes[current()!.theme].label : 'Fin de l’entretien'"
          [step]="'Thème ' + (themeIndex() + 1) + ' sur 6'" [progress]="progress()" [lang]="speechLang()" [thinking]="busy()"
          (answered)="voiceAnswer($event)" (skip)="voiceSkip()" (closed)="mode.set('text'); scroll()" />
      }
      <main class="grid-iv">
        <nav class="card" aria-label="Thèmes de l’entretien" style="padding: 18px 16px; gap: 14px">
          <span class="ov c-brand">Entretien de départ</span>
          <div><div class="row between"><b class="t13">Thème {{ themeIndex() + 1 }} sur 6</b><span class="c11 c-sec">{{ answered() }} {{ answered() > 1 ? 'réponses' : 'réponse' }}</span></div>
            <div class="prog" role="img" [attr.aria-label]="progress() + ' % de l’entretien'"><span [style.width.%]="progress()"></span></div></div>
          <ol class="tl hide-m">
            @for (t of i.themes; track t.n) {
              <li [class.done]="t.state === 'done' || t.state === 'skipped' || t.state === 'known'" [class.cur]="t.state === 'current'" [class.up]="t.state === 'todo'"
                  [attr.aria-current]="t.state === 'current' ? 'step' : null">
                <span class="d">@if (t.state === 'done' || t.state === 'skipped' || t.state === 'known') {<svg nrIcon="check" class="ic-12"></svg>} @else { {{ t.n + 1 }} }</span>
                <div><b class="t13" [class.c-sec]="t.state === 'todo'">{{ t.label }}</b><p class="c11 c-sec">{{ themeNote(t.n, t.state) }}</p></div>
              </li>
            }
          </ol>
          <hr class="divider hide-m">
          <div class="iv-acts">
            @if (canRecord && current()) {
              <button class="btn btn-primary btn-block" type="button" (click)="startVoice()"><svg nrIcon="mic"></svg>À la voix</button>
            }
            <a class="btn btn-secondary btn-block" routerLink="/app/entretien-de-depart/relire">Terminer et relire</a>
          </div>
          <a class="btn btn-ghost btn-block hide-m" routerLink="/app">Reprendre plus tard</a>
          <button class="btn btn-ghost btn-sm hide-m" type="button" (click)="askRestart()">Recommencer</button>
        </nav>

        <section class="card" aria-label="Conversation" style="padding: 0; gap: 0">
          <div style="padding: 12px 22px; border-bottom: 1px solid #e2e8e3; display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px">
            <div><b class="t14">{{ current() ? i.themes[current()!.theme].label : (i.status === 'done' ? 'Entretien terminé' : 'Fin de l’entretien') }}</b>
              <p class="c11 c-sec">{{ headerNote() }}</p></div>
          </div>
          <div #log class="iv-log" aria-live="polite">
            @for (t of i.turns; track t.id) {
              <div class="msg"><span class="who"><svg nrIcon="sparkle" class="ic-14"></svg></span><div class="bub">{{ t.question }}</div></div>
              @if (t.answer) {
                <div class="msg me"><div class="bub" style="white-space: pre-wrap">{{ t.answer }}</div></div>
              } @else if (t.skipped) {
                <div class="msg me"><div class="bub" style="opacity: .7">Question passée</div></div>
              }
              @if (t.answer && !t.read) {
                <div class="msg"><span class="who"><svg nrIcon="info" class="ic-14"></svg></span><div class="bub">
                  <span>L’IA n’a pas encore lu cette réponse. Elle est gardée.</span>
                  <div class="row"><button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="retry(t)"><svg nrIcon="refresh"></svg>Relancer la lecture</button></div>
                </div></div>
              }
              @if (t.proposal; as p) {
                <div class="msg"><span class="who"><svg nrIcon="sparkle" class="ic-14"></svg></span><div class="bub">
                  <div class="row between wrap"><span class="ov c-brand">D’après votre réponse</span>
                    @if (p.toCheck?.length) { <span class="badge bd-w"><span class="dot"></span>{{ plural(p.toCheck!.length, 'point à vérifier', 'points à vérifier') }}</span> }</div>
                  @if (profileLines(p).length) {
                    <div class="pb"><span class="c11s c-sec">Pour votre profil</span>
                      <ul>@for (l of profileLines(p); track l) { <li>{{ l }}</li> }</ul></div>
                  }
                  @for (e of p.entries ?? []; track $index) {
                    <div class="pb"><span class="c11s c-sec">Pour votre CV · {{ kind(e.kind) }}</span>
                      <div class="row between wrap"><b class="t13">{{ e.title }}</b>@if (e.dates) {<span class="c11 c-sec">{{ e.dates }}</span>}</div>
                      @if (e.org || e.place) { <span class="c11 c-sec">{{ join(e.org, e.place) }}</span> }
                      @if (e.text) { <p class="p12">{{ e.text }}</p> }
                      @if (e.bullets.length) { <ul>@for (b of e.bullets; track $index) { <li>{{ b }}</li> }</ul> }
                      @if (e.tools.length) { <div class="row wrap">@for (x of e.tools; track x) { <span class="chip static">{{ x }}</span> }</div> }
                    </div>
                  }
                  @if (p.skills?.length || p.languages?.length) {
                    <div class="pb"><span class="c11s c-sec">Compétences et langues</span>
                      <div class="row wrap">
                        @for (s of p.skills ?? []; track s.name) { <span class="chip static">{{ s.name }}</span> }
                        @for (l of p.languages ?? []; track l.name) { <span class="chip static">{{ l.name }}{{ l.level ? ' · ' + levelLabel(l.level) : '' }}</span> }
                      </div>
                      @if (evidence(p)) { <span class="c11 c-sec">Chaque compétence sera reliée à cet exemple : « {{ evidence(p) }} ».</span> }
                    </div>
                  }
                  @if (p.quote) { <p class="p12 c-sec">Gardé pour vos lettres : « {{ p.quote }} »</p> }
                  @for (c of p.toCheck ?? []; track $index) { <p class="c11 c-warn">À vérifier : {{ c }}</p> }
                  @switch (t.proposalStatus) {
                    @case ('pending') {
                      <div class="row wrap">
                        <button class="btn btn-primary btn-sm" type="button" [disabled]="busy()" (click)="decide(t, 'add')">Ajouter au profil</button>
                        <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="edit(t)">Modifier</button>
                        <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="decide(t, 'reject')">Rejeter</button>
                      </div>
                    }
                    @case ('added') { <span class="badge bd-s" style="align-self: flex-start"><svg nrIcon="check" class="ic-12"></svg>Ajouté au profil</span> }
                    @case ('rejected') { <span class="badge bd-n" style="align-self: flex-start">Rejeté</span> }
                  }
                </div></div>
              }
            }
            @if (i.complete || i.status === 'done') {
              <div class="msg"><span class="who"><svg nrIcon="check" class="ic-14"></svg></span><div class="bub">
                <span>{{ i.turns.length ? 'C’est tout pour l’entretien. Relisez ce que nous avons retenu, puis créez votre CV.'
                  : 'Votre profil et votre CV disent déjà tout. Relisez-les, puis créez votre CV.' }}</span>
                @if (i.pending) { <span class="c11">{{ plural(i.pending, 'proposition attend', 'propositions attendent') }} votre choix plus haut.</span> }
                <div class="row"><a class="btn btn-primary btn-sm" routerLink="/app/entretien-de-depart/relire">Relire et créer mon CV<svg nrIcon="arrow-right"></svg></a></div>
              </div></div>
            }
            @if (busy() && sending()) {
              <div class="msg"><span class="who"><svg nrIcon="sparkle" class="ic-14"></svg></span><div class="bub"><span class="row"><span class="spin"></span>L’IA lit votre réponse…</span></div></div>
            }
          </div>
          @if (current(); as c) {
            <div class="iv-box">
              @if (aiError()) { <div class="callout warn" role="status">{{ aiError() }}</div> }
              <label class="input area"><textarea #box rows="3" [(ngModel)]="answer" (ngModelChange)="keep($event)" [disabled]="busy()" maxlength="4000"
                  aria-label="Votre réponse" placeholder="Votre réponse, avec vos mots (français, anglais, arabe ou derja)"
                  (keydown.control.enter)="send(c)"></textarea></label>
              <div class="row between" style="gap: 8px">
                <div class="row" style="gap: 6px">
                  <nr-voice [lang]="iv()?.language ?? 'auto'" label="Dicter" [disabled]="busy()" (text)="addVoice('answer', $event)" />
                  <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="skip(c)">Passer</button>
                </div>
                <button class="btn btn-primary btn-sm" type="button" [disabled]="busy() || !answer.trim()" (click)="send(c)"><svg nrIcon="send"></svg>Envoyer</button>
              </div>
            </div>
          }
        </section>

        <aside class="iv-side" style="display: flex; flex-direction: column; gap: 16px; min-width: 0">
          @if (profile(); as pv) {
            <section class="card" aria-labelledby="h-prof">
              <div class="card-h"><h2 class="h16" id="h-prof">Votre profil prend forme</h2><span class="c11m c-sec">{{ pv.completion }}&nbsp;%</span></div>
              <div class="prog"><span [style.width.%]="pv.completion"></span></div>
              <div class="row"><span class="av av-l">{{ initials(name()) }}</span><div><b class="t14">{{ name() }}</b>
                <p class="b12 c-sec">{{ pv.doc.target || 'Poste visé : à venir' }}</p></div></div>
              <dl style="margin: 0">
                <div class="pf"><dt>Poste visé</dt><dd>{{ pv.doc.target || '—' }}</dd><span></span></div>
                @if (pv.doc.alsoOpen) { <div class="pf"><dt>Aussi ouvert à</dt><dd>{{ pv.doc.alsoOpen }}</dd><span></span></div> }
                <div class="pf"><dt>Ville</dt><dd>{{ cityLine(pv) || '—' }}</dd><span></span></div>
                @if (pv.doc.available) { <div class="pf"><dt>Disponible</dt><dd>{{ pv.doc.available }}</dd><span></span></div> }
                <div class="pf"><dt>Formation</dt><dd>{{ titles(pv, 'education') || '—' }}</dd><span></span></div>
                <div class="pf"><dt>Expériences</dt><dd>{{ titles(pv, 'job') || '—' }}</dd><span></span></div>
                <div class="pf"><dt>Compétences</dt><dd>
                  <span class="row wrap">
                    @for (s of pv.doc.skills; track s.name) { <span class="chip static">{{ s.name }}</span> }
                    @for (s of pendingSkills(); track s) { <span class="chip static pend">{{ s }}</span> }
                  </span>
                  @if (pendingSkills().length) { <span class="c11 c-sec">En pointillés : en attente de votre accord</span> }
                  @if (!pv.doc.skills.length && !pendingSkills().length) { — }
                </dd><span></span></div>
                <div class="pf"><dt>Contrat, rythme</dt><dd [class.c-sec]="!contractLine(pv)">{{ contractLine(pv) || 'À venir, thème 6' }}</dd><span></span></div>
              </dl>
            </section>
          }
          <div class="callout brand"><svg nrIcon="shield"></svg><span>Chaque fait vient de vos réponses. Une proposition n’entre dans le profil que si vous l’ajoutez.</span></div>
        </aside>
      </main>
    }

    @if (draft(); as d) {
      <nr-modal title="Modifier avant d’ajouter" [width]="640" (closed)="draft.set(null)">
        <div style="display: flex; flex-direction: column; gap: 14px; max-height: 64vh; overflow-y: auto">
          @for (f of fields; track f.key) {
            @if (d.profile[f.key] !== undefined) {
              <label class="field"><span class="lbl">{{ f.label }}</span><span class="input"><input [(ngModel)]="d.profile[f.key]" maxlength="300"></span></label>
            }
          }
          @for (e of d.entries; track $index) {
            <fieldset class="box" style="border: 1px solid #e2e8e3; border-radius: 12px; padding: 14px; display: flex; flex-direction: column; gap: 10px; margin: 0">
              <legend class="c11s c-sec">{{ kind(e.kind) }}</legend>
              <label class="field"><span class="lbl">Titre</span><span class="input"><input [(ngModel)]="e.title" maxlength="160"></span></label>
              <div class="grid3" style="gap: 10px">
                <label class="field"><span class="lbl">{{ e.kind === 'education' ? 'École' : 'Entreprise ou cadre' }}</span><span class="input"><input [(ngModel)]="e.org" maxlength="120"></span></label>
                <label class="field"><span class="lbl">Ville</span><span class="input"><input [(ngModel)]="e.place" maxlength="80"></span></label>
                <label class="field"><span class="lbl">Dates</span><span class="input"><input [(ngModel)]="e.dates" maxlength="60"></span></label>
              </div>
              <label class="field"><span class="lbl">Ce que vous avez fait (une ligne par point)</span><span class="input area"><textarea rows="3" [(ngModel)]="e.bulletsText"></textarea></span></label>
              <label class="field"><span class="lbl">Outils (séparés par des virgules)</span><span class="input"><input [(ngModel)]="e.toolsText"></span></label>
            </fieldset>
          }
          @if (d.skills !== '') {
            <label class="field"><span class="lbl">Compétences (séparées par des virgules)</span><span class="input"><input [(ngModel)]="d.skills"></span></label>
          }
          @for (l of d.languages; track $index) {
            <div class="grid2" style="gap: 10px">
              <label class="field"><span class="lbl">Langue</span><span class="input"><input [(ngModel)]="l.name" maxlength="40"></span></label>
              <label class="field"><span class="lbl">Niveau</span><span class="sel"><select [(ngModel)]="l.level"><option value="">—</option>
                @for (v of levels; track v.v) { <option [value]="v.v">{{ v.label }}</option> }</select><svg nrIcon="chevron-down"></svg></span></label>
            </div>
          }
        </div>
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-ghost" type="button" (click)="draft.set(null)">Annuler</button>
          <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="addEdited(d)">Ajouter au profil</button>
        </div>
      </nr-modal>
    }
    <nr-confirm [(ask)]="ask" />
  `,
  styles: `
    .grid-iv { flex: 1; width: 100%; max-width: 1400px; margin: 0 auto; padding: 28px 36px 40px; box-sizing: border-box; display: grid;
      grid-template-columns: 250px minmax(0, 1fr) 320px; gap: 20px; align-items: start; }
    @media (max-width: 1180px) { .grid-iv { grid-template-columns: minmax(0, 1fr); padding: 20px; } }
    .iv-acts { display: flex; flex-direction: column; gap: 10px; }
    .iv-log { padding: 20px 22px; display: flex; flex-direction: column; gap: 16px; max-height: calc(100vh - 330px); min-height: 280px; overflow-y: auto; }
    .iv-box { padding: 14px 22px 16px; border-top: 1px solid #e2e8e3; display: flex; flex-direction: column; gap: 10px; }
    .vchoice { flex: 1; display: flex; align-items: center; justify-content: center; padding: 24px 16px; }
    .vc-card { max-width: 420px; width: 100%; display: flex; flex-direction: column; align-items: center; gap: 14px; text-align: center; }
    .vc-orb { width: 112px; height: 112px; border-radius: 50%; display: flex; align-items: center; justify-content: center; margin-bottom: 6px;
      background: radial-gradient(circle at 35% 30%, #effcb4 0%, #d7f968 40%, #8fbf4a 100%); color: #12291f;
      box-shadow: 0 0 0 12px rgba(215, 249, 104, .18), 0 0 0 26px rgba(215, 249, 104, .08); }
    .vc-orb svg { width: 36px; height: 36px; }
    .vc-lang { display: flex; flex-direction: column; align-items: center; gap: 8px; width: 100%; }
    .vc-lang .seg { justify-content: center; }
    .vc-btn { width: 100%; justify-content: center; box-sizing: border-box; }
    @media (max-width: 900px) {
      .grid-iv { padding: 12px; gap: 12px; }
      .grid-iv > nav { padding: 14px !important; gap: 10px !important; }
      .iv-side { display: none !important; }
      .iv-acts { flex-direction: row; }
      .iv-acts > * { flex: 1; min-width: 0; padding-inline-start: 8px; padding-inline-end: 8px; }
      .vchoice { padding-top: 40px; }
      .iv-log { padding: 14px; max-height: 52vh; min-height: 200px; }
      .iv-box { padding: 12px 14px 14px; }
    }
  `,
})
export class CareerInterview {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly toaster = inject(Toaster);
  private readonly log = viewChild<ElementRef<HTMLElement>>('log');

  protected readonly iv = signal<InterviewView | null>(null);
  protected readonly profile = signal<ProfileView | null>(null);
  protected readonly error = signal('');
  protected readonly aiError = signal('');
  protected readonly busy = signal(false);
  protected readonly sending = signal(false);
  protected readonly draft = signal<Draft | null>(null);
  protected readonly ask = signal<Ask | null>(null);
  protected answer = '';
  protected addVoice(prop: 'answer' | 'draft' | 'body', text: string): void {
    const self = this as unknown as Record<string, string>;
    self[prop] = self[prop].trim() ? `${self[prop].trim()} ${text}` : text;
  }


  protected readonly fields = FIELDS;
  protected readonly levels = LEVELS;
  protected readonly plural = plural;
  protected readonly initials = initials;
  protected readonly levelLabel = levelLabel;

  protected readonly name = computed(() => this.auth.user()?.displayName ?? '');
  protected readonly current = computed(() => {
    const i = this.iv();
    return i?.currentTurnId ? i.turns.find((t) => t.id === i.currentTurnId) ?? null : null;
  });
  protected readonly themeIndex = computed(() => {
    const i = this.iv();
    if (!i) return 0;
    const c = this.current();
    return c ? c.theme : Math.min(5, i.turns.at(-1)?.theme ?? 0);
  });
  protected readonly answered = computed(() => (this.iv()?.turns ?? []).filter((t) => t.answer).length);
  protected readonly progress = computed(() => {
    const i = this.iv();
    if (!i) return 0;
    if (i.complete || i.status === 'done') return 100;
    return Math.round((this.themeIndex() / 6) * 100);
  });
  protected readonly pendingSkills = computed(() => {
    const known = new Set((this.profile()?.doc.skills ?? []).map((s) => s.name.toLowerCase()));
    const out: string[] = [];
    for (const t of this.iv()?.turns ?? []) {
      if (t.proposalStatus !== 'pending') continue;
      for (const s of t.proposal?.skills ?? []) if (!known.has(s.name.toLowerCase()) && !out.includes(s.name)) out.push(s.name);
    }
    return out;
  });
  protected readonly headerNote = computed(() => {
    const i = this.iv();
    const c = this.current();
    if (!i) return '';
    if (!c) return i.pending ? `${plural(i.pending, 'proposition attend', 'propositions attendent')} votre choix.` : 'Toutes les questions ont une réponse.';
    const inTheme = i.turns.filter((t) => t.theme === c.theme).length;
    return inTheme > 1 ? 'Une précision sur ce thème' : 'Première question de ce thème';
  });

  /** ask: the first screen (voice or writing); voice: the voice agent; text: the written interview. */
  protected readonly mode = signal<'ask' | 'voice' | 'text'>('text');
  protected readonly canRecord = typeof navigator !== 'undefined' && !!navigator.mediaDevices?.getUserMedia && typeof MediaRecorder !== 'undefined';
  protected readonly speechLang = computed<SpeechLang>(() => {
    const l = this.iv()?.language;
    return l === 'en' || l === 'ar' ? l : 'fr';
  });

  constructor() {
    void this.load();
  }

  protected readonly langs: { v: SpeechLang; label: string }[] = [
    { v: 'fr', label: 'Français' }, { v: 'ar', label: 'عربي' }, { v: 'en', label: 'English' },
  ];
  /** The device voice that will speak (Edge has Tunisian ones: Hedi, Reem). */
  protected readonly voice = signal('');

  private readonly sample: Record<SpeechLang, string> = {
    fr: 'Bonjour ! On commence quand vous voulez.',
    ar: 'مرحبًا! يمكننا أن نبدأ متى شئت.',
    en: 'Hello! We can start whenever you like.',
    it: 'Buongiorno! Possiamo iniziare quando vuole.',
    es: '¡Hola! Podemos empezar cuando quiera.',
    de: 'Hallo! Wir können anfangen, wann Sie möchten.',
  };

  protected async tryVoice(): Promise<void> {
    unlockSpeech();
    await speak(this.sample[this.speechLang()], this.speechLang());
  }

  /** Another language: the interview starts again in it (what the profile has stays). */
  protected async setLang(lang: SpeechLang): Promise<void> {
    if (lang === this.speechLang() || this.busy()) return;
    const go = async () => {
      this.iv.set(await this.api.post<InterviewView>('/api/career/interview/restart', { language: lang }));
      this.aiError.set('');
      this.voice.set(await voiceName(lang));
    };
    if (!this.answered()) {
      await this.run(go);
      return;
    }
    this.ask.set({
      title: 'Changer de langue ?',
      text: 'L’entretien repart du premier thème dans cette langue. Ce que vous avez déjà ajouté à votre profil reste.',
      confirm: 'Changer',
      run: go,
    });
  }

  protected startVoice(): void {
    unlockSpeech();
    this.mode.set('voice');
  }

  protected voiceAnswer(text: string): void {
    const c = this.current();
    if (!c) return;
    this.answer = text;
    void this.send(c);
  }

  protected voiceSkip(): void {
    const c = this.current();
    if (c) void this.skip(c);
  }

  private async load(): Promise<void> {
    try {
      const [iv, profile] = await Promise.all([
        this.api.get<InterviewView>('/api/career/interview'),
        this.api.get<ProfileView>('/api/career/profile'),
      ]);
      this.iv.set(iv);
      this.profile.set(profile);
      this.answer = this.kept();
      if (this.canRecord && this.current()) this.mode.set('ask');
      void voiceName(this.speechLang()).then((v) => this.voice.set(v));
      this.scroll();
    } catch (e) {
      if (e instanceof ApiError && e.code === 'no_interview') {
        await this.router.navigateByUrl('/app/premiers-pas');
        return;
      }
      this.error.set(messageOf(e));
    }
  }

  protected async send(turn: Turn): Promise<void> {
    const text = this.answer.trim();
    if (!text || this.busy()) return;
    await this.run(async () => {
      this.sending.set(true);
      this.scroll();
      const iv = await this.api.post<InterviewView>(`/api/career/interview/turns/${turn.id}/answer`, { answer: text });
      this.answer = '';
      this.keep('', turn.id);
      this.iv.set(iv);
      this.aiError.set(iv.aiError ?? '');
    });
    this.sending.set(false);
    this.scroll();
  }

  protected async skip(turn: Turn): Promise<void> {
    await this.run(async () => {
      this.iv.set(await this.api.post<InterviewView>(`/api/career/interview/turns/${turn.id}/skip`));
      this.aiError.set('');
    });
    this.scroll();
  }

  protected async retry(turn: Turn): Promise<void> {
    await this.run(async () => this.replace(await this.api.post<Turn>(`/api/career/interview/turns/${turn.id}/retry`)));
  }

  protected async decide(turn: Turn, action: 'add' | 'reject', proposal?: Proposal): Promise<boolean> {
    return this.run(async () => {
      const r = await this.api.post<{ turn: Turn; profile: ProfileView }>(`/api/career/interview/turns/${turn.id}/proposal`,
        { action, proposal: proposal ?? null });
      this.replace(r.turn);
      this.profile.set(r.profile);
      if (action === 'add') this.toaster.ok('Ajouté au profil');
    });
  }

  protected edit(turn: Turn): void {
    const p = turn.proposal ?? {};
    this.draft.set({
      turn,
      profile: { ...(p.profile ?? {}) },
      entries: (p.entries ?? []).map((e) => ({ ...e, bulletsText: e.bullets.join('\n'), toolsText: e.tools.join(', ') })),
      skills: (p.skills ?? []).map((s) => s.name).join(', '),
      languages: (p.languages ?? []).map((l) => ({ ...l })),
    });
  }

  protected async addEdited(d: Draft): Promise<void> {
    const original = d.turn.proposal ?? {};
    const lines = (s: string) => s.split('\n').map((x) => x.trim()).filter(Boolean);
    const list = (s: string) => s.split(',').map((x) => x.trim()).filter(Boolean);
    const evidence = new Map((original.skills ?? []).map((s) => [s.name.toLowerCase(), s]));
    const proposal: Proposal = {
      ...original,
      profile: d.profile,
      entries: d.entries.map(({ bulletsText, toolsText, ...e }) => ({ ...e, bullets: lines(bulletsText), tools: list(toolsText) })),
      skills: list(d.skills).map((name) => ({ name, group: evidence.get(name.toLowerCase())?.group ?? '', evidence: evidence.get(name.toLowerCase())?.evidence ?? '' })),
      languages: d.languages.filter((l) => l.name.trim()),
    };
    if (await this.decide(d.turn, 'add', proposal)) this.draft.set(null);
  }

  protected askRestart(): void {
    this.ask.set({
      title: 'Recommencer l’entretien ?',
      text: 'L’entretien repart du début. Ce que vous avez déjà ajouté à votre profil reste, et on ne vous le redemande pas.',
      confirm: 'Recommencer',
      run: async () => {
        this.iv.set(await this.api.post<InterviewView>('/api/career/interview/restart', { language: this.iv()?.language ?? 'fr' }));
        this.aiError.set('');
      },
    });
  }

  protected themeNote(n: number, state: string): string {
    const turns = (this.iv()?.turns ?? []).filter((t) => t.theme === n);
    if (state === 'skipped') return 'passé';
    if (state === 'known') return 'déjà dans votre profil';
    if (state === 'done') return `${plural(turns.filter((t) => t.answer).length, 'réponse', 'réponses')} · terminé`;
    if (state === 'current') return turns.length > 1 ? `Question ${turns.length}` : 'En cours';
    return 'À venir';
  }

  protected profileLines(p: Proposal): string[] {
    const f = p.profile ?? {};
    const out: string[] = [];
    for (const x of FIELDS) if (f[x.key]) out.push(`${x.label} : ${f[x.key]}`);
    if (f.workModes?.length) out.push(`Rythme : ${f.workModes.map((m) => label(WORK_MODES, m)).join(', ')}`);
    if (f.contracts?.length) out.push(`Contrat : ${f.contracts.map((c) => label(CONTRACTS, c)).join(', ')}`);
    return out;
  }

  protected evidence(p: Proposal): string {
    return p.skills?.find((s) => s.evidence)?.evidence ?? '';
  }

  protected kind(k: string): string {
    return KINDS.find((x) => x.v === k)?.label ?? k;
  }

  protected join(...parts: string[]): string {
    return parts.filter(Boolean).join(', ');
  }

  protected cityLine(pv: ProfileView): string {
    const modes = pv.doc.workModes.map((m) => label(WORK_MODES, m).toLowerCase());
    return [pv.doc.city, modes.join(', ')].filter(Boolean).join(' · ');
  }

  protected contractLine(pv: ProfileView): string {
    return pv.doc.contracts.map((c) => label(CONTRACTS, c)).join(', ');
  }

  protected titles(pv: ProfileView, kind: string): string {
    return pv.doc.entries.filter((e) => e.kind === kind).map((e) => e.title).join(' ; ');
  }

  /** The unsent answer of the current question stays in this tab: leaving the page and coming back keeps it. */
  protected keep(text: string, turnId = this.current()?.id): void {
    if (!turnId) return;
    try {
      if (text.trim()) sessionStorage.setItem(`nr-iv-draft-${turnId}`, text);
      else sessionStorage.removeItem(`nr-iv-draft-${turnId}`);
    } catch {
      // Private mode: the draft only lives in the page.
    }
  }

  private kept(): string {
    const id = this.current()?.id;
    try {
      return id ? sessionStorage.getItem(`nr-iv-draft-${id}`) ?? '' : '';
    } catch {
      return '';
    }
  }

  private replace(turn: Turn): void {
    this.iv.update((i) => i && { ...i, turns: i.turns.map((t) => (t.id === turn.id ? turn : t)),
      pending: i.turns.filter((t) => (t.id === turn.id ? turn : t).proposalStatus === 'pending').length });
  }

  private async run(work: () => Promise<void>): Promise<boolean> {
    this.busy.set(true);
    try {
      await work();
      return true;
    } catch (e) {
      this.toaster.error(messageOf(e));
      if (e instanceof ApiError && e.status === 409) {
        this.iv.set(await this.api.get<InterviewView>('/api/career/interview').catch(() => this.iv()));
      }
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  protected scroll(): void {
    setTimeout(() => {
      const el = this.log()?.nativeElement;
      if (el) el.scrollTop = el.scrollHeight;
    }, 30);
  }
}
