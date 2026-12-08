import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { Voice } from '../../core/voice';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { Auth } from '../../core/auth';
import { ago, fmtDay, fmtDateTime, fmtTime, initials, tunisDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Booking, BOOKING_STATUS, bookingTitle, Message, Shares, Thread } from './common';

interface Conversation {
  otherId: string; name: string; headline?: string | null; rating?: number | null;
  bookings: Booking[]; shares: Shares; messages: Message[];
}

/** S49 (candidate) and S53 (coach): the conversations between a candidate and their coaches. */
@Component({
  selector: 'nr-messages',
  imports: [FormsModule, RouterLink, Icon, Voice],
  styleUrl: '../../../design/boards/S49-messages.css',
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Messages</h1>
        <p class="b13 c-sec">{{ coachSide ? 'Vos échanges avec vos clients.' : 'Vos échanges avec vos coachs.' }}</p></div></div>
      @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
      <div class="msgs" [class.open]="!!openId()">
        <nav class="card" style="padding: 8px" aria-label="Conversations">
          @for (t of threads(); track t.otherId) {
            <a class="cv" [class.on]="t.otherId === openId()" [routerLink]="[]" [queryParams]="param(t.otherId)" [attr.aria-current]="t.otherId === openId() ? 'page' : null">
              <span class="av">{{ initials(t.name) }}</span>
              <span class="tx"><span class="row between" style="gap: 6px"><b class="t13">{{ t.name }}</b><span class="c11 c-sec">{{ ago(t.lastAt) }}</span></span>
                <span class="pv">{{ t.lastFromMe ? 'Vous : ' : '' }}{{ t.lastBody }}</span></span>
              @if (t.unread) { <span class="badge bd-a" [attr.aria-label]="t.unread + ' non lus'">{{ t.unread }}</span> }
            </a>
          } @empty {
            @if (threads()) {
              <p class="b12 c-sec" style="padding: 12px">
                @if (coachSide) { Pas encore de message. Vos clients peuvent vous écrire après une réservation. }
                @else { Pas encore de message. Écrivez à un coach depuis son profil. <a routerLink="/app/coachs">Trouver un coach</a> }
              </p>
            }
          }
        </nav>
        <section class="card" style="padding: 0; gap: 0" aria-label="Conversation">
          @if (conversation(); as c) {
            <div class="th-h"><div class="row" style="gap: 10px"><a class="ib ib-ghost ib-sm back-m" [routerLink]="[]" [queryParams]="{}" aria-label="Toutes les conversations"><svg nrIcon="arrow-left"></svg></a><span class="av">{{ initials(c.name) }}</span>
              <span class="col" style="gap: 0"><b class="t13">{{ c.name }}</b>@if (c.headline) { <span class="c11 c-sec">{{ c.headline }}</span> }</span></div>
              @if (coachSide) { <a class="btn btn-ghost btn-sm" [routerLink]="['/pro/clients', c.otherId]">Voir la fiche</a> }
              @else { <a class="btn btn-ghost btn-sm" [routerLink]="['/app/coachs', c.otherId]">Voir le profil</a> }
            </div>
            <div class="th-b" aria-live="polite">
              <div class="sys"><b class="t13"><svg nrIcon="lock" class="ic-14"></svg> Vos échanges restent entre vous deux</b>
                <span class="b12">Ne partagez ici ni mot de passe ni coordonnées bancaires. Les paiements passent par l’app.</span></div>
              @for (m of c.messages; track m.id; let i = $index) {
                @if (i === 0 || dayOf(m) !== dayOf(c.messages[i - 1])) { <span class="day">{{ day(m.createdAt) }}</span> }
                <div class="b" [class.me]="m.senderId === me()"><p style="white-space: pre-line">{{ m.body }}</p>
                  <span>{{ time(m.createdAt) }}@if (m.senderId === me() && m.readAt) { · Lu }</span></div>
              } @empty {
                <p class="b13 c-sec">Pas encore de message. Écrivez le premier.</p>
              }
              <span class="thread-end" aria-hidden="true"></span>
            </div>
            <form class="cmp" (ngSubmit)="send(c)">
              <label class="sr-only" for="msg-body">Votre message</label>
              <span class="input area"><textarea id="msg-body" name="body" maxlength="4000" style="min-height: 64px" [(ngModel)]="body"
                (keydown.control.enter)="send(c)" placeholder="Votre message à {{ first(c.name) }}"></textarea></span>
              <div class="row between"><span class="row" style="gap: 8px"><nr-voice label="Dicter" [disabled]="sending()" (text)="addVoice('body', $event)" /><span class="c11 c-sec">Ctrl + Entrée pour envoyer</span></span>
                <button class="btn btn-primary btn-sm" type="submit" [disabled]="sending() || !body.trim()"><svg nrIcon="send"></svg>Envoyer</button></div>
            </form>
          } @else if (openId()) {
            <div class="loading sk" style="padding: 24px"><span class="spin"></span>Chargement…</div>
          } @else {
            <p class="b13 c-sec" style="padding: 24px">Choisissez une conversation.</p>
          }
        </section>
        <aside class="col" style="gap: 16px">
          @if (conversation(); as c) {
            <section class="card" aria-label="Réservations">
              <h2 class="h16">{{ coachSide ? 'Ses réservations' : 'Votre réservation' }}</h2>
              @for (b of c.bookings.slice(0, 3); track b.id) {
                <a class="kv" style="text-decoration: none; color: inherit" [routerLink]="coachSide ? ['/pro/seances', b.id] : ['/app/reservations', b.id]">
                  <span>{{ title(b) }}<br><span class="c11">{{ dateTime(b.startsAt) }}</span></span>
                  <b><span class="badge" [class]="status[b.status].badge">{{ status[b.status].label }}</span></b></a>
              } @empty {
                <p class="b12 c-sec">Pas de réservation.</p>
                @if (!coachSide) { <a class="btn btn-secondary btn-sm" style="align-self: flex-start" [routerLink]="['/app/coachs', c.otherId]">Réserver une séance</a> }
              }
            </section>
            <section class="card" aria-label="Partage">
              @if (coachSide) {
                <h2 class="h16">Ce que {{ first(c.name) }} partage</h2>
                <div class="sh"><span class="b13">Ses progrès</span><span class="badge" [class]="c.shares.progress ? 'bd-s' : 'bd-o'">{{ c.shares.progress ? 'Partagés' : 'Non' }}</span></div>
                <div class="sh"><span class="b13">Son CV</span><span class="badge" [class]="c.shares.cv ? 'bd-s' : 'bd-o'">{{ c.shares.cv ? 'Partagé' : 'Non' }}</span></div>
                <div class="sh"><span class="b13">Des offres</span><span class="badge bd-o">{{ c.shares.offerIds.length || 'Aucune' }}</span></div>
              } @else {
                <h2 class="h16">Ce que vous partagez avec {{ first(c.name) }}</h2>
                <label class="sh"><span class="b13">Mes progrès de la Salle d’entraînement</span>
                  <input class="switch" type="checkbox" [checked]="c.shares.progress" (change)="share(c, 'progress', $any($event.target).checked)"></label>
                <label class="sh"><span class="b13">Mon CV</span>
                  <input class="switch" type="checkbox" [checked]="c.shares.cv" (change)="share(c, 'cv', $any($event.target).checked)"></label>
                <p class="c11 c-sec">Le coach voit vos notes et ses avis, jamais vos réponses. Vous pouvez arrêter à tout moment.</p>
              }
            </section>
          }
        </aside>
      </div>
    </main>
  `,
})
export class Messages {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly toast = inject(Toaster);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly coachSide = this.route.snapshot.data['side'] === 'coach';
  private readonly base = this.coachSide ? '/api/coach/pro/messages' : '/api/coach/messages';
  private readonly key = this.coachSide ? 'client' : 'coach';

  protected readonly threads = signal<Thread[] | null>(null);
  protected readonly openId = signal<string | null>(null);
  protected readonly conversation = signal<Conversation | null>(null);
  protected readonly error = signal('');
  protected readonly sending = signal(false);
  protected readonly me = computed(() => this.auth.user()?.id);
  protected readonly status = BOOKING_STATUS;
  protected readonly title = bookingTitle;
  protected readonly initials = initials;
  protected readonly ago = ago;
  protected readonly day = fmtDay;
  protected readonly time = fmtTime;
  protected readonly dateTime = fmtDateTime;
  protected body = '';
  protected addVoice(prop: 'answer' | 'draft' | 'body', text: string): void {
    const self = this as unknown as Record<string, string>;
    self[prop] = self[prop].trim() ? `${self[prop].trim()} ${text}` : text;
  }


  constructor() {
    const sub = this.route.queryParamMap.subscribe((q) => {
      const id = q.get(this.key);
      this.openId.set(id);
      this.conversation.set(null);
      void this.loadThreads(!id);
      if (id) void this.open(id);
    });
    // Live: the open conversation every 3 seconds, the list every 10, only while the tab is visible.
    let tick = 0;
    const timer = setInterval(() => {
      if (document.hidden) return;
      tick++;
      const id = this.openId();
      if (id && !this.sending()) void this.open(id, true);
      if (tick % 3 === 0) void this.loadThreads(false);
    }, 3000);
    const visible = () => {
      if (!document.hidden) {
        void this.loadThreads(false);
        const id = this.openId();
        if (id) void this.open(id, true);
      }
    };
    document.addEventListener('visibilitychange', visible);
    inject(DestroyRef).onDestroy(() => {
      sub.unsubscribe();
      clearInterval(timer);
      document.removeEventListener('visibilitychange', visible);
    });
  }

  protected param(id: string): Record<string, string> {
    return { [this.key]: id };
  }

  protected first(name: string | null): string {
    return name?.split(' ')[0] || '';
  }

  protected dayOf(m: Message): string {
    return tunisDay(m.createdAt);
  }

  private async loadThreads(openFirst: boolean): Promise<void> {
    try {
      const list = await this.api.get<Thread[]>(this.base);
      this.threads.set(list);
      // On a phone the list comes first, as in any messaging app.
      if (openFirst && list.length && !this.openId() && !matchMedia('(max-width: 760px)').matches) {
        await this.router.navigate([], { queryParams: this.param(list[0].otherId), replaceUrl: true });
      }
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  private async open(id: string, quiet = false): Promise<void> {
    try {
      const c = await this.api.get<Conversation>(`${this.base}/${id}`);
      const before = this.conversation();
      const same = quiet && before?.otherId === id && before.messages.length === c.messages.length
        && before.messages.at(-1)?.id === c.messages.at(-1)?.id
        && before.messages.filter((m) => m.readAt).length === c.messages.filter((m) => m.readAt).length;
      if (this.openId() === id && !same) {
        this.conversation.set(c);
        setTimeout(() => document.querySelector('.thread-end')?.scrollIntoView({ block: 'end' }), 0);
      }
      if (!quiet) this.threads.update((list) => list?.map((t) => (t.otherId === id ? { ...t, unread: 0 } : t)) ?? list);
    } catch (e) {
      if (!quiet) this.error.set(messageOf(e));
    }
  }

  protected async send(c: Conversation): Promise<void> {
    const text = this.body.trim();
    if (!text || this.sending()) return;
    this.sending.set(true);
    try {
      const m = await this.api.post<Message>(`${this.base}/${c.otherId}`, { body: text });
      this.body = '';
      this.conversation.update((x) => (x && x.otherId === c.otherId ? { ...x, messages: [...x.messages, m] } : x));
      void this.loadThreads(false);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.sending.set(false);
    }
  }

  protected async share(c: Conversation, what: 'progress' | 'cv', on: boolean): Promise<void> {
    const next = { progress: c.shares.progress, cv: c.shares.cv, offerIds: c.shares.offerIds, [what]: on };
    try {
      const saved = await this.api.put<{ progress: boolean; cv: boolean; offerIds: string[] }>(`/api/coach/shares/${c.otherId}`, next);
      this.conversation.update((x) => (x ? { ...x, shares: { ...x.shares, ...saved } } : x));
      this.toast.ok(on ? 'Partagé.' : 'Partage arrêté.');
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }
}
