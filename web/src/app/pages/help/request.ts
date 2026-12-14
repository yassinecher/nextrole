import { Component, DestroyRef, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { dirOf } from '../../core/bidi';
import { fmtDateTime } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { STATUS_LABEL, TOPICS } from './help';

/** `mail`, for the admin only: whether this message also left by e-mail. */
export interface SupportMessage { id: string; author: 'user' | 'admin'; text: string; createdAt: string; mail?: 'pending' | 'sent' | 'failed' | null }
export interface SupportThread {
  request: { id: string; topic: string; subject: string; status: string; createdAt: string; updatedAt: string; messages: number };
  messages: SupportMessage[]; email: string | null; name: string | null; guest: boolean;
}

export const THREAD_STYLES = `
  .sp-log { display: flex; flex-direction: column; gap: 10px; }
  .sp-msg { max-width: 80%; padding: 10px 14px; border-radius: var(--r-lg); background: var(--bg-muted); white-space: pre-wrap; overflow-wrap: anywhere;
    font: 400 14px/21px var(--font); }
  .sp-msg.mine { align-self: flex-end; background: var(--bg-brand-soft); }
  .sp-msg small { display: block; margin-top: 4px; font: 400 11px/14px var(--font); color: var(--text-secondary); }
  @media (max-width: 860px) { .sp-msg { max-width: 100%; } }
`;

/** One support request: the messages with the team, read again every 15 seconds while open. */
@Component({
  selector: 'nr-help-request',
  imports: [FormsModule, RouterLink, Icon],
  styles: THREAD_STYLES,
  template: `
    <main class="main">
      <a class="t13" [routerLink]="back">← Aide</a>
      @if (thread(); as t) {
        <div class="ph"><div class="hd"><h1 class="d28" dir="auto">{{ t.request.subject }}</h1>
          <p class="b13 c-sec">{{ topic(t.request.topic) }} · ouverte le {{ when(t.request.createdAt) }} ·
            <span class="badge" [class.bd-s]="t.request.status === 'answered'" [class.bd-a]="t.request.status === 'open'">{{ status[t.request.status] }}</span></p></div>
          @if (t.request.status !== 'closed') { <button class="btn btn-secondary" type="button" (click)="close()">Fermer la demande</button> }
        </div>
        <section class="card" aria-label="Messages">
          <div class="sp-log" aria-live="polite">
            @for (m of t.messages; track m.id) {
              <div class="sp-msg" [class.mine]="m.author === 'user'" [attr.dir]="dir(m.text)">{{ m.text }}
                <small dir="ltr">{{ m.author === 'user' ? 'Vous' : 'Équipe nextrole' }} · {{ when(m.createdAt) }}</small></div>
            }
          </div>
          @if (t.request.status === 'open' && t.messages.at(-1)?.author === 'user') {
            <p class="c11 c-sec">Une personne de l’équipe vous répond, en général sous 2 jours ouvrés. Vous serez prévenu.</p>
          }
          <form (submit)="$event.preventDefault(); write()" class="row" style="gap: 8px; align-items: flex-end; margin-top: 12px">
            <label class="input area" style="flex: 1"><span class="sr-only">Votre message</span>
              <textarea name="text" rows="2" dir="auto" maxlength="4000" [(ngModel)]="text" placeholder="Écrire à l’équipe…"></textarea></label>
            <button class="btn btn-primary" type="submit" [disabled]="busy() || !text.trim()"><svg nrIcon="send" class="ic-14"></svg>Envoyer</button>
          </form>
        </section>
      } @else if (error()) {
        <p class="callout danger" role="alert">{{ error() }}</p>
      } @else {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      }
    </main>
  `,
})
export class HelpRequestPage {
  readonly id = input.required<string>();
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly status = STATUS_LABEL;
  protected readonly when = fmtDateTime;
  protected readonly dir = (t: string) => dirOf(t);
  protected readonly thread = signal<SupportThread | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected text = '';
  protected readonly back = inject(Router).url.split('/aide')[0] + '/aide';

  constructor() {
    setTimeout(() => void this.load());
    const timer = setInterval(() => !document.hidden && this.thread()?.request.status !== 'closed' && void this.load(), 15000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  protected topic(t: string): string {
    return TOPICS.find((x) => x.value === t)?.label ?? t;
  }

  private async load(): Promise<void> {
    try {
      this.thread.set(await this.api.get<SupportThread>(`/api/account/support/requests/${this.id()}`));
    } catch (e) {
      if (!this.thread()) this.error.set(messageOf(e));
    }
  }

  protected async write(): Promise<void> {
    this.busy.set(true);
    try {
      this.thread.set(await this.api.post<SupportThread>(`/api/account/support/requests/${this.id()}/messages`, { text: this.text.trim() }));
      this.text = '';
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async close(): Promise<void> {
    try {
      this.thread.set(await this.api.post<SupportThread>(`/api/account/support/requests/${this.id()}/close`));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }
}
