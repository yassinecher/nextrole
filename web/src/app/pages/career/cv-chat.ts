import { Component, ElementRef, effect, inject, input, output, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Md } from '../../core/md';
import { Toaster } from '../../core/toast';
import { CvView } from './model';

type Action = 'accept' | 'reject' | 'edit';
interface Decision { action: Action; text?: string }
interface Edit { id: string; path: string; where: string; kind: string; max: number; original: string; suggestion: string; reason: string }
interface ChatMessage {
  id: string; role: 'user' | 'assistant'; text: string; lang: 'fr' | 'en'; edits: Edit[]; questions: string[];
  decisions: Record<string, Decision>; refused: number; cvVersion: number; createdAt: string;
}
interface Applied { cv: CvView; applied: number; rejected: number; before: string | null }

const MAX = 1000;
const ASKS = ['Vérifie tout mon CV', 'Refais mon résumé', 'Rends mes expériences plus professionnelles', 'Mes dates sont-elles au même format ?'];

/** `**mot**` in bold, the rest as text. */
function rich(text: string): string {
  const safe = text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  return safe.replace(/\*\*([^*]+)\*\*/g, '<b>$1</b>');
}

/**
 * « Chat RH » (lot CV-4): the candidate talks with an AI recruiter about one CV. Each proposed change
 * shows the original, the proposal and the reason, with Accepter, Refuser or Modifier; the summary
 * comes in two or three versions, one to choose. Applying makes one new version of the CV.
 */
@Component({
  selector: 'nr-cv-chat',
  imports: [FormsModule, Icon, Md],
  styles: `
    :host { display: block }
    .log { display: flex; flex-direction: column; gap: 10px; max-height: 560px; overflow-y: auto; padding: 2px }
    .msg { display: flex; flex-direction: column; align-items: stretch; gap: 8px; padding: 10px 12px; border-radius: 10px; max-width: 100% }
    .msg.me { align-self: flex-end; background: var(--bg-brand-soft, #eaf4ef); max-width: 85% }
    .msg.rh { background: var(--bg-subtle, #f5f7f6) }
    .ed { display: flex; flex-direction: column; gap: 6px; padding: 10px; border: 1px solid var(--border-strong, #d5ddd8); border-radius: 8px; background: #fff }
    .ed.is-reject { opacity: .6 }
    .two { display: grid; grid-template-columns: 1fr 1fr; gap: 8px }
    .two > div { display: flex; flex-direction: column; gap: 2px }
    .acts { display: flex; flex-wrap: wrap; gap: 6px; align-items: center }
    .asks { display: flex; flex-wrap: wrap; gap: 6px }
    .asks button { border: 1px solid var(--border-strong, #d5ddd8); background: #fff; border-radius: 999px; padding: 4px 10px; cursor: pointer; font: inherit; font-size: 12px }
    @media (max-width: 640px) { .two { grid-template-columns: 1fr } }
  `,
  template: `
    <section class="card" aria-labelledby="h-chat" style="gap: 12px">
      <div class="card-h"><span class="row"><svg nrIcon="message"></svg><h2 class="h16" id="h-chat">Chat RH</h2></span>
        @if (messages()?.length) { <button class="c11s" type="button" style="background: none; border: 0; cursor: pointer; color: #2f7053" (click)="clear()">Effacer</button> }</div>
      <p class="p12 c-sec" style="margin: 0">Une recruteuse IA relit votre CV avec vous. Elle n’invente rien : si un fait manque, elle vous le demande.
        Vos coordonnées ne lui sont pas envoyées.</p>

      @if (loadError()) {
        <div class="callout danger" role="alert"><span class="grow">{{ loadError() }}</span>
          <button class="btn btn-secondary btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (messages() === null) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @if (!messages()!.length) {
          <div class="empty"><b>Posez votre première question</b><span>Par exemple : « Vérifie tout » ou « Refais mon résumé ».</span></div>
        }
        <div class="log" #log aria-live="polite">
          @for (m of messages(); track m.id) {
            <div class="msg" [class.me]="m.role === 'user'" [class.rh]="m.role === 'assistant'">
              <span class="c11 c-sec">{{ m.role === 'user' ? 'Vous' : 'Recruteuse IA' }}</span>
              @if (m.role === 'assistant') { <nr-md [text]="m.text" /> } @else { <span class="b13" dir="auto" style="white-space: pre-line">{{ m.text }}</span> }
              @if (m.questions.length) {
                <div><b class="t13">Pour aller plus loin, dites-moi :</b>
                  <ul style="margin: 4px 0 0; padding-inline-start: 18px">@for (q of m.questions; track $index) { <li class="p12" dir="auto">{{ q }}</li> }</ul></div>
              }
              @if (m.refused) {
                <span class="c11 c-sec"><svg nrIcon="shield" class="ic-12"></svg> {{ plural(m.refused, 'proposition écartée', 'propositions écartées') }} : elle ajoutait un fait absent de votre CV.</span>
              }
              @for (e of m.edits; track e.id) {
                @let saved = m.decisions[e.id];
                @let d = saved ?? choice(m.id, e.id);
                <div class="ed" [class.is-reject]="d?.action === 'reject'">
                  <div class="row between wrap"><b class="t13">{{ e.id.startsWith('s') ? 'Résumé, version ' + e.id.slice(1) : e.where }}</b>
                    @if (d) { <span class="badge" [class]="'badge ' + (d.action === 'reject' ? 'bd-n' : 'bd-s')">{{ d.action === 'reject' ? 'Refusée' : d.action === 'edit' ? 'Modifiée' : 'Acceptée' }}{{ saved ? '' : ' (à appliquer)' }}</span> }</div>
                  <div class="two">
                    <div><span class="c11 c-sec">Avant</span><span class="p12" dir="auto" [innerHTML]="rich(e.original || '(vide)')"></span></div>
                    <div><span class="c11 c-sec">Proposé</span>
                      @if (editing() === m.id + e.id) {
                        <span class="input area"><textarea rows="4" [(ngModel)]="draft" [maxlength]="e.max" aria-label="Votre version"></textarea></span>
                      } @else {
                        <span class="p12" dir="auto" [innerHTML]="rich(d?.action === 'edit' && d?.text ? d!.text! : e.suggestion)"></span>
                      }
                    </div>
                  </div>
                  @if (e.reason) { <span class="c11 c-sec">Pourquoi : {{ e.reason }}</span> }
                  @if (!saved) {
                    <div class="acts">
                      @if (editing() === m.id + e.id) {
                        <button class="btn btn-primary btn-sm" type="button" [disabled]="!draft.trim()" (click)="decide(m, e, 'edit')">Garder ma version</button>
                        <button class="btn btn-ghost btn-sm" type="button" (click)="editing.set(null)">Annuler</button>
                      } @else {
                        <button type="button" [class]="'btn btn-sm ' + (d?.action === 'accept' ? 'btn-primary' : 'btn-secondary')" (click)="decide(m, e, 'accept')"><svg nrIcon="check"></svg>{{ e.id.startsWith('s') ? 'Choisir' : 'Accepter' }}</button>
                        <button class="btn btn-secondary btn-sm" type="button" (click)="decide(m, e, 'reject')"><svg nrIcon="x"></svg>Refuser</button>
                        <button class="btn btn-ghost btn-sm" type="button" (click)="startEdit(m, e)"><svg nrIcon="edit"></svg>Modifier</button>
                      }
                    </div>
                  }
                </div>
              }
              @if (pending(m) > 0) {
                <div class="acts">
                  @if (hasPlain(m)) { <button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="acceptAll(m)">Tout accepter</button> }
                  <button class="btn btn-primary btn-sm" type="button" [disabled]="busy() || blocked()" (click)="apply(m)">
                    @if (busy()) { <span class="spin"></span> }Appliquer au CV ({{ pending(m) }})</button>
                  @if (blocked()) { <span class="c11 c-sec">Enregistrez d’abord vos modifications du CV.</span> }
                </div>
              }
            </div>
          }
          @if (sending()) { <div class="loading"><span class="spin"></span>La recruteuse lit votre CV…</div> }
        </div>
        @if (sendError()) { <div class="callout danger" role="alert">{{ sendError() }}</div> }
        <div class="asks">@for (a of asks; track a) { <button type="button" [disabled]="sending()" (click)="send(a)">{{ a }}</button> }</div>
        <label class="field"><span class="lbl">Votre message</span>
          <span class="input area"><textarea rows="3" [(ngModel)]="text" [maxlength]="max" (keydown.control.enter)="send()"
            placeholder="Ex. : rends ma première expérience plus professionnelle"></textarea></span>
          <span class="hint">{{ text.length }} / {{ max }} · Ctrl + Entrée pour envoyer</span></label>
        <div class="row" style="justify-content: flex-end">
          <button class="btn btn-primary" type="button" [disabled]="sending() || !text.trim()" (click)="send()"><svg nrIcon="send"></svg>Envoyer</button>
        </div>
      }
    </section>
  `,
})
export class CvChat {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  readonly cvId = input.required<string>();
  readonly version = input.required<number>();
  readonly lang = input<'fr' | 'en'>('fr');
  /** The editor has unsaved changes: nothing can be applied before they are saved. */
  readonly blocked = input(false);
  readonly applied = output<CvView>();

  protected readonly messages = signal<ChatMessage[] | null>(null);
  protected readonly loadError = signal('');
  protected readonly sendError = signal('');
  protected readonly sending = signal(false);
  protected readonly busy = signal(false);
  protected readonly editing = signal<string | null>(null);
  /** Choices not applied yet, per message. */
  protected readonly choices = signal<Record<string, Record<string, Decision>>>({});
  protected readonly asks = ASKS;
  protected readonly max = MAX;
  protected readonly plural = plural;
  protected readonly rich = rich;
  protected text = '';
  protected draft = '';
  private readonly logEl = viewChild<ElementRef<HTMLElement>>('log');

  constructor() {
    effect(() => {
      if (this.cvId()) void this.load();
    });
  }

  private get base(): string {
    return `/api/career/cvs/${this.cvId()}/chat`;
  }

  protected async load(): Promise<void> {
    this.loadError.set('');
    try {
      this.messages.set(await this.api.get<ChatMessage[]>(this.base));
      this.scroll();
    } catch (e) {
      this.loadError.set(messageOf(e));
    }
  }

  protected async send(text = this.text): Promise<void> {
    const said = text.trim();
    if (!said || this.sending()) return;
    this.sending.set(true);
    this.sendError.set('');
    this.scroll();
    try {
      const pair = await this.api.post<ChatMessage[]>(this.base, { text: said.slice(0, MAX), lang: this.lang() });
      this.messages.update((list) => [...(list ?? []), ...pair]);
      if (text === this.text) this.text = '';
      this.scroll();
    } catch (e) {
      this.sendError.set(messageOf(e));
    } finally {
      this.sending.set(false);
    }
  }

  protected choice(messageId: string, editId: string): Decision | undefined {
    return this.choices()[messageId]?.[editId];
  }

  protected decide(m: ChatMessage, e: Edit, action: Action): void {
    const all = { ...this.choices() };
    const mine = { ...(all[m.id] ?? {}) };
    if (action === 'edit') {
      mine[e.id] = { action, text: this.draft.trim() };
      this.editing.set(null);
    } else if (mine[e.id]?.action === action) {
      delete mine[e.id];
    } else {
      mine[e.id] = { action };
    }
    // One version of a text at a time: choosing one sets the others of the same text aside
    if (action !== 'reject') {
      for (const other of m.edits) {
        if (other.id !== e.id && other.path === e.path && !m.decisions[other.id] && mine[other.id]?.action !== 'reject') delete mine[other.id];
      }
    }
    all[m.id] = mine;
    this.choices.set(all);
  }

  protected startEdit(m: ChatMessage, e: Edit): void {
    const d = this.choice(m.id, e.id);
    this.draft = d?.action === 'edit' && d.text ? d.text : e.suggestion;
    this.editing.set(m.id + e.id);
  }

  protected pending(m: ChatMessage): number {
    return Object.keys(this.choices()[m.id] ?? {}).length;
  }

  protected hasPlain(m: ChatMessage): boolean {
    return m.edits.some((e) => !e.id.startsWith('s') && !m.decisions[e.id] && !this.choice(m.id, e.id));
  }

  /** Accepts every change not decided yet; the summary versions wait for a choice. */
  protected acceptAll(m: ChatMessage): void {
    const all = { ...this.choices() };
    const mine = { ...(all[m.id] ?? {}) };
    for (const e of m.edits) {
      if (!e.id.startsWith('s') && !m.decisions[e.id] && !mine[e.id]) mine[e.id] = { action: 'accept' };
    }
    all[m.id] = mine;
    this.choices.set(all);
  }

  protected async apply(m: ChatMessage): Promise<void> {
    const mine = this.choices()[m.id] ?? {};
    this.busy.set(true);
    try {
      const decisions = Object.entries(mine).map(([id, d]) => ({ id, action: d.action, text: d.text ?? null }));
      const res = await this.api.post<Applied>(`${this.base}/${m.id}/apply`, { version: this.version(), decisions });
      const all = { ...this.choices() };
      delete all[m.id];
      this.choices.set(all);
      this.messages.update((list) => (list ?? []).map((x) =>
        x.id === m.id ? { ...x, decisions: { ...x.decisions, ...Object.fromEntries(decisions.map((d) => [d.id, { action: d.action, text: d.text ?? undefined }])) } } : x));
      if (res.applied) {
        this.toast.ok('Nouvelle version du CV créée. L’ancienne reste dans l’historique.');
        this.applied.emit(res.cv);
      }
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async clear(): Promise<void> {
    try {
      await this.api.delete(this.base);
      this.messages.set([]);
      this.choices.set({});
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  private scroll(): void {
    setTimeout(() => {
      const el = this.logEl()?.nativeElement;
      if (el) el.scrollTop = el.scrollHeight;
    });
  }
}
