import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Confirm, Ask } from '../../core/modal';

interface Tool { name: string; label: string; ok: boolean; summary: string; args?: Record<string, string> }
interface Card {
  id: string; title: string; company: string | null; location: string | null; url: string; score: number; matched: string[];
  missing: string[]; explain: string[]; contracts: string[]; mode: string | null; country: string | null; salary: string | null; applied: boolean;
}
interface Message { id: string; role: 'user' | 'assistant'; text: string; tools: Tool[]; cards: Card[]; createdAt: string }
interface Thread { id: string; title: string; createdAt: string; updatedAt: string; messages: number }
interface View { threadId: string; title: string; messages: Message[] }

const IDEAS = [
  'Quelles offres me correspondent le mieux ?',
  'Analyse mon CV : que dois-je corriger d’abord ?',
  'Où en sont mes candidatures ?',
  'Sur quoi m’entraîner avant mon prochain entretien ?',
];

/**
 * The career assistant (phase 4): a chat that answers from nextrole's own tools. Each answer shows the tools it used;
 * the offers come as cards from the search, never as text the AI wrote. The conversations are kept, one list per candidate.
 */
@Component({
  selector: 'nr-assistant',
  imports: [RouterLink, Icon, Confirm],
  styles: `
    .as { display: grid; grid-template-columns: 260px minmax(0, 1fr); gap: 16px; align-items: start; }
    .as-side { display: flex; flex-direction: column; gap: 8px; position: sticky; top: 16px; }
    .as-th { display: flex; align-items: center; gap: 4px; border-radius: var(--r-md); }
    .as-th a { flex: 1; min-width: 0; padding: 8px 10px; border-radius: var(--r-md); color: var(--text-primary); text-decoration: none; }
    .as-th a:hover { background: var(--bg-muted); }
    .as-th a.on { background: var(--bg-brand-soft); color: var(--text-brand); }
    .as-th b { display: block; font: 600 13px/18px var(--font); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .as-th span { font: 400 11px/14px var(--font); color: var(--text-secondary); }
    .as-chat { display: flex; flex-direction: column; height: max(400px, calc(100vh - 220px)); padding: 0; overflow: hidden; }
    .as-log { flex: 1; min-height: 0; display: flex; flex-direction: column; gap: 14px; padding: 18px; overflow-y: auto; }
    .as-msg { max-width: 82%; display: flex; flex-direction: column; gap: 8px; }
    .as-msg.me { align-self: flex-end; }
    .as-msg.me .as-bubble { background: var(--bg-brand-soft); }
    .as-bubble { padding: 10px 14px; border-radius: var(--r-lg); background: var(--bg-muted); font: 400 14px/21px var(--font); white-space: pre-wrap;
      overflow-wrap: anywhere; color: var(--text-primary); }
    .as-tools { display: flex; flex-wrap: wrap; gap: 6px; }
    .as-tool { display: inline-flex; align-items: center; gap: 5px; height: 26px; padding: 0 9px; border: 1px solid var(--border-default);
      border-radius: var(--r-full); font: 500 12px/16px var(--font); color: var(--text-secondary); background: var(--bg-surface, #fff); }
    .as-tool.ko { border-style: dashed; }
    .as-cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(220px, 1fr)); gap: 8px; }
    .as-card { display: flex; flex-direction: column; gap: 4px; padding: 10px 12px; border: 1px solid var(--border-default); border-radius: var(--r-md);
      background: var(--bg-surface, #fff); font: 400 12px/17px var(--font); }
    .as-card b { font: 600 13px/18px var(--font); color: var(--text-primary); }
    .as-card .row { gap: 8px; }
    .as-typing { align-self: flex-start; display: inline-flex; align-items: center; gap: 8px; font: 400 13px/18px var(--font); color: var(--text-secondary); }
    .as-form { display: flex; gap: 8px; align-items: flex-end; padding: 12px; border-top: 1px solid var(--border-default); }
    .as-form textarea { min-height: 44px; max-height: 160px; resize: vertical; }
    .as-ideas { display: flex; flex-wrap: wrap; gap: 8px; }
    .as-empty { margin: auto; max-width: 520px; display: flex; flex-direction: column; gap: 12px; text-align: center; align-items: center; }
    @media (max-width: 860px) {
      .as { grid-template-columns: 1fr; }
      .as-side { position: static; max-height: 190px; overflow-y: auto; }
      .as-msg { max-width: 100%; }
      .as-chat { height: max(460px, calc(100vh - 200px)); }
    }
    @media (prefers-reduced-motion: no-preference) { .as-msg { animation: as-in .18s ease-out; } }
    @keyframes as-in { from { opacity: 0; transform: translateY(4px); } to { opacity: 1; transform: none; } }
  `,
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Assistant carrière</h1>
        <p class="b13 c-sec" style="max-width: 720px">Vos offres, votre CV, vos candidatures et vos entretiens : l’assistant répond avec vos données et montre ce qu’il a consulté.</p></div></div>
      <div class="as">
        <aside class="as-side" aria-label="Conversations">
          <button class="btn btn-secondary" type="button" (click)="newThread()"><svg nrIcon="plus"></svg>Nouvelle conversation</button>
          @if (threads() === null) {
            <div class="loading sk"><span class="spin"></span>Chargement…</div>
          } @else {
            @for (t of threads(); track t.id) {
              <div class="as-th">
                <a href="" [class.on]="t.id === threadId()" (click)="$event.preventDefault(); open(t.id)" [attr.aria-current]="t.id === threadId() ? 'true' : null">
                  <b>{{ t.title }}</b><span>{{ day(t.updatedAt) }}</span></a>
                <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Supprimer la conversation ' + t.title" (click)="remove(t)"><svg nrIcon="trash"></svg></button>
              </div>
            } @empty {
              <p class="c11 c-sec">Vos conversations s’afficheront ici.</p>
            }
          }
        </aside>
        <section class="card as-chat" aria-label="Conversation">
          <div class="as-log" #log aria-live="polite">
            @if (!messages().length && !sending()) {
              <div class="as-empty">
                <span class="lg lg-g" aria-hidden="true"><svg nrIcon="sparkle"></svg></span>
                <h2 class="h16" style="margin: 0">Que voulez-vous savoir ?</h2>
                <div class="as-ideas">@for (i of ideas; track i) { <button type="button" class="chip" (click)="send(i)">{{ i }}</button> }</div>
                <p class="c11 c-sec">L’assistant ne voit ni votre nom ni vos coordonnées. Il n’invente pas d’offre : les offres affichées viennent de la recherche nextrole.</p>
              </div>
            }
            @for (m of messages(); track m.id) {
              <div class="as-msg" [class.me]="m.role === 'user'">
                @if (m.tools.length) {
                  <div class="as-tools" aria-label="Outils consultés">
                    @for (t of m.tools; track $index) {
                      <span class="as-tool" [class.ko]="!t.ok"><svg [nrIcon]="t.ok ? 'check' : 'x'" class="ic-12"></svg>{{ chip(t) }}</span>
                    }
                  </div>
                }
                <div class="as-bubble" dir="auto">{{ m.text }}</div>
                @if (m.cards.length) {
                  <div class="as-cards">
                    @for (c of m.cards; track c.id) {
                      <article class="as-card">
                        <div class="row between" style="align-items: flex-start"><b>{{ c.title }}</b>
                          @if (c.score > 0) { <span class="badge" [class.bd-s]="c.score >= 70" [class.bd-n]="c.score < 70">{{ c.score }}&nbsp;%</span> }</div>
                        <span class="c-sec">{{ c.company }}@if (c.company && c.location) { · }{{ c.location }}</span>
                        @if (c.missing.length) { <span class="c-sec">Manque : {{ c.missing.slice(0, 3).join(', ') }}</span> }
                        <div class="row wrap" style="margin-top: 2px">
                          <a [href]="c.url" target="_blank" rel="noopener noreferrer" class="t13">Voir l’annonce<svg nrIcon="arrow-up-right" class="ic-12"></svg></a>
                          @if (c.applied) { <span class="badge bd-s">Déjà postulé</span> }
                        </div>
                      </article>
                    }
                  </div>
                }
              </div>
            }
            @if (sending()) {
              <div class="as-msg me"><div class="as-bubble" dir="auto">{{ sending() }}</div></div>
              <div class="as-typing" role="status"><span class="spin"></span>L’assistant consulte vos données…</div>
            }
          </div>
          <form class="as-form" (submit)="$event.preventDefault(); send(draft())">
            <label class="input area" style="flex: 1"><span class="sr-only">Votre message</span>
              <textarea name="text" rows="2" maxlength="1000" [value]="draft()" (input)="draft.set($any($event.target).value)" (keydown.enter)="enter($event)" [disabled]="!!sending()"
                        placeholder="Par exemple : trouve-moi des offres Angular en télétravail"></textarea></label>
            <button class="btn btn-primary" type="submit" [disabled]="!!sending() || !draft().trim()"><svg nrIcon="arrow-right"></svg>Envoyer</button>
          </form>
        </section>
      </div>
      <p class="c11 c-sec">L’assistant peut se tromper dans ses conseils : vérifiez l’annonce avant de postuler. <a routerLink="/app/offres">Toutes les offres</a></p>
      <nr-confirm [(ask)]="ask" />
    </main>
  `,
})
export class AssistantPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly log = viewChild<ElementRef<HTMLElement>>('log');
  protected readonly ideas = IDEAS;
  protected readonly day = fmtDay;
  protected readonly threads = signal<Thread[] | null>(null);
  protected readonly view = signal<View | null>(null);
  protected readonly threadId = computed(() => this.view()?.threadId ?? null);
  protected readonly messages = computed(() => this.view()?.messages ?? []);
  /** The message being sent, shown at once. */
  protected readonly sending = signal('');
  protected readonly ask = signal<Ask | null>(null);
  protected readonly draft = signal('');
  protected readonly chip = (t: Tool) => (t.args?.['q'] ? `${t.label} : « ${t.args['q']} »` : t.label) + (t.summary ? ` · ${t.summary}` : '');

  constructor() {
    void this.loadThreads();
  }

  private async loadThreads(): Promise<void> {
    try {
      this.threads.set(await this.api.get<Thread[]>('/api/career/assistant/threads'));
    } catch (e) {
      this.threads.set([]);
      this.toast.error(messageOf(e));
    }
  }

  protected newThread(): void {
    this.view.set(null);
    this.draft.set('');
  }

  protected async open(id: string): Promise<void> {
    try {
      this.view.set(await this.api.get<View>(`/api/career/assistant/threads/${id}`));
      this.scroll();
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected enter(e: Event): void {
    const k = e as KeyboardEvent;
    if (k.shiftKey || k.isComposing) return;
    k.preventDefault();
    void this.send(this.draft());
  }

  protected async send(text: string): Promise<void> {
    const said = text.trim();
    if (!said || this.sending()) return;
    this.sending.set(said);
    this.draft.set('');
    this.scroll();
    try {
      const v = await this.api.post<View>('/api/career/assistant/messages', { threadId: this.threadId(), text: said });
      this.view.set(v);
      void this.loadThreads();
    } catch (e) {
      this.draft.set(said);
      this.toast.error(messageOf(e));
    } finally {
      this.sending.set('');
      this.scroll();
    }
  }

  protected remove(t: Thread): void {
    this.ask.set({
      title: 'Supprimer la conversation ?', text: `« ${t.title} » sera effacée.`, confirm: 'Supprimer', danger: true,
      run: async () => {
        await this.api.delete(`/api/career/assistant/threads/${t.id}`);
        if (this.threadId() === t.id) this.view.set(null);
        await this.loadThreads();
      },
    });
  }

  private scroll(): void {
    setTimeout(() => {
      const el = this.log()?.nativeElement;
      if (el) el.scrollTop = el.scrollHeight;
    });
  }
}
