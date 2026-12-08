import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { fmtDateTime, fmtDay, fmtTime, hm, toMinute, tunisDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { Booking, bookingTitle, WEEKDAYS } from '../coaching/common';

interface Window { weekday: number; startMinute: number; endMinute: number }
interface EditWindow { start: string; end: string }

const FIRST_HOUR = 8;
const HOURS = 13;
const PX_PER_HOUR = 44;
const DAY_MS = 86400000;
const WEEKDAY = new Intl.DateTimeFormat('fr-FR', { weekday: 'short', timeZone: 'Africa/Tunis' });
const DAY = new Intl.DateTimeFormat('fr-FR', { day: 'numeric', timeZone: 'Africa/Tunis' });

/** Monday 00:00 in Tunis (UTC+1 all year) of the week of the given day. */
function mondayOf(d: Date): Date {
  const key = tunisDay(d);
  const noon = new Date(`${key}T12:00:00+01:00`);
  const back = (noon.getUTCDay() + 6) % 7;
  return new Date(new Date(`${key}T00:00:00+01:00`).getTime() - back * DAY_MS);
}

/** S52: the week, the requests, and the weekly free hours the candidates can book. */
@Component({
  selector: 'nr-pro-agenda',
  imports: [FormsModule, RouterLink, Icon],
  styleUrl: '../../../design/boards/S52-pro-agenda.css',
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Agenda</h1><p class="b13 c-sec">Semaine du {{ day(weekStart().toISOString()) }} · heure de Tunis</p></div>
        <div class="row" style="gap: 8px">
          <button class="ib" type="button" aria-label="Semaine précédente" (click)="move(-7)"><svg nrIcon="chevron-left"></svg></button>
          <button class="btn btn-secondary btn-sm" type="button" (click)="today()">Aujourd’hui</button>
          <button class="ib" type="button" aria-label="Semaine suivante" (click)="move(7)"><svg nrIcon="chevron-right"></svg></button>
        </div>
      </div>
      @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
      <div class="cols">
        <div class="mc">
          <div class="cal" role="grid" aria-label="La semaine">
            <div class="ch" aria-hidden="true"></div>
            @for (d of days(); track d.key) {
              <div class="ch" [class.today]="d.today" role="columnheader">{{ d.weekday }}<b>{{ d.num }}</b></div>
            }
            <div class="hrs" aria-hidden="true">@for (h of hours; track h) { <span [style.top.px]="(h - firstHour) * px">{{ h }}:00</span> }</div>
            @for (d of days(); track d.key) {
              <div class="dc" [class.today]="d.today" role="gridcell">
                @for (w of d.free; track $index) {
                  <div class="fr" [style.top.px]="w.top" [style.height.px]="w.height" aria-hidden="true">Libre</div>
                }
                @for (b of d.bookings; track b.booking.id) {
                  <a class="ev" [class.ok]="b.booking.status !== 'requested'" [class.wt]="b.booking.status === 'requested'" [class.sm]="b.height < 40"
                     [style.top.px]="b.top" [style.height.px]="b.height" [routerLink]="['/pro/seances', b.booking.id]"
                     [attr.aria-label]="time(b.booking.startsAt) + ' ' + b.booking.candidateName"
                     [attr.title]="time(b.booking.startsAt) + ' · ' + b.booking.candidateName + ' · ' + title(b.booking)">
                    <b>{{ time(b.booking.startsAt) }}</b><b class="nm">{{ b.booking.candidateName }}</b>@if (b.height >= 54) { <span class="nm">{{ title(b.booking) }}</span> }</a>
                }
              </div>
            }
          </div>
          <div class="lgd"><span><i style="background: #e6f0ea; border-inline-start: 3px solid #2f7053"></i>Confirmée</span>
            <span><i style="background: #fdf8ea; border: 1px dashed #d9a520"></i>À confirmer</span>
            <span><i style="background: repeating-linear-gradient(135deg,#f6f8f6 0,#f6f8f6 3px,#fff 3px,#fff 6px); border: 1px solid var(--border-default)"></i>Libre à la réservation</span></div>
        </div>
        <aside class="sc">
          <section class="card" aria-labelledby="h-req">
            <h2 class="h16" id="h-req">Demandes à confirmer</h2>
            @for (b of requests(); track b.id) {
              <a class="lrow tight" [routerLink]="['/pro/seances', b.id]">
                <div class="col" style="gap: 2px; flex: 1"><b class="t13">{{ b.candidateName }}</b>
                  <span class="c11 c-sec">{{ title(b) }} · {{ dateTime(b.startsAt) }}</span>
                  <span class="c11 c-warn">Avant le {{ dateTime(b.confirmBefore) }}</span></div>
                <svg nrIcon="chevron-right" class="ic-14"></svg></a>
            } @empty { <p class="b13 c-sec">Aucune demande en attente.</p> }
          </section>
          <form class="card" aria-labelledby="h-av" (ngSubmit)="save()">
            <div class="card-h"><h2 class="h16" id="h-av">Vos disponibilités</h2>
              @if (!editing()) { <button class="btn btn-ghost btn-sm" type="button" (click)="edit()"><svg nrIcon="edit"></svg>Modifier</button> }</div>
            @if (!editing()) {
              <div class="av7">
                @for (w of weekdayNumbers; track w) {
                  <span>{{ weekdays[w] }}</span><b style="font-weight: 500">{{ summaryOf(w) }}</b>
                }
              </div>
              <p class="c11 c-sec">Les candidats réservent dans ces heures, par pas de 30 minutes.</p>
            } @else {
              @for (w of weekdayNumbers; track w) {
                <div class="col" style="gap: 6px">
                  <div class="row between"><b class="t13">{{ weekdays[w] }}</b>
                    <button class="btn btn-ghost btn-sm" type="button" (click)="add(w)"><svg nrIcon="plus"></svg>Ajouter</button></div>
                  @for (x of draft()[w]; track $index; let i = $index) {
                    <div class="row" style="gap: 6px">
                      <span class="input" style="min-height: 34px"><input type="time" step="1800" [name]="'s' + w + i" [(ngModel)]="x.start" aria-label="Début"></span>
                      <span class="c-sec">à</span>
                      <span class="input" style="min-height: 34px"><input type="time" step="1800" [name]="'e' + w + i" [(ngModel)]="x.end" aria-label="Fin"></span>
                      <button class="ib ib-ghost ib-sm" type="button" aria-label="Retirer" (click)="remove(w, i)"><svg nrIcon="x"></svg></button>
                    </div>
                  }
                </div>
              }
              @if (saveError()) { <p class="callout danger" role="alert">{{ saveError() }}</p> }
              <div class="row" style="justify-content: flex-end; gap: 8px">
                <button class="btn btn-ghost" type="button" (click)="editing.set(false)">Annuler</button>
                <button class="btn btn-primary" type="submit" [disabled]="saving()">Enregistrer</button></div>
            }
          </form>
          <section class="card" aria-labelledby="h-rules">
            <h2 class="h16" id="h-rules">Les règles de réservation</h2>
            <div class="kv"><span>Préavis</span><b>24 h au moins</b></div>
            <div class="kv"><span>Entre deux séances</span><b>15 min de pause</b></div>
            <div class="kv"><span>Réservation</span><b>Jusqu’à 30 jours</b></div>
            <div class="kv"><span>Confirmation</span><b>Sous 24 h, sinon remboursement</b></div>
            <div class="kv"><span>Annulation gratuite</span><b>Jusqu’à 24 h avant</b></div>
          </section>
        </aside>
      </div>
    </main>
  `,
})
export class ProAgendaPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  protected readonly weekStart = signal(mondayOf(new Date()));
  protected readonly bookings = signal<Booking[]>([]);
  protected readonly requests = signal<Booking[]>([]);
  protected readonly availability = signal<Window[]>([]);
  protected readonly draft = signal<Record<number, EditWindow[]>>({});
  protected readonly editing = signal(false);
  protected readonly saving = signal(false);
  protected readonly error = signal('');
  protected readonly saveError = signal('');
  protected readonly weekdays = WEEKDAYS;
  protected readonly weekdayNumbers = [1, 2, 3, 4, 5, 6, 7];
  protected readonly firstHour = FIRST_HOUR;
  protected readonly px = PX_PER_HOUR;
  protected readonly hours = Array.from({ length: HOURS }, (_, i) => FIRST_HOUR + i);
  protected readonly title = bookingTitle;
  protected readonly time = fmtTime;
  protected readonly day = fmtDay;
  protected readonly dateTime = fmtDateTime;

  protected readonly days = computed(() => {
    const todayKey = tunisDay(new Date());
    return Array.from({ length: 7 }, (_, i) => {
      const date = new Date(this.weekStart().getTime() + i * DAY_MS + 12 * 3600000);
      const key = tunisDay(date);
      return {
        key, today: key === todayKey, weekday: WEEKDAY.format(date), num: DAY.format(date),
        free: this.availability().filter((w) => w.weekday === i + 1).map((w) => this.box(w.startMinute, w.endMinute - w.startMinute)),
        bookings: this.bookings().filter((b) => tunisDay(b.startsAt) === key && b.status !== 'cancelled' && b.status !== 'declined')
          .map((b) => ({ booking: b, ...this.box(toMinute(fmtTime(b.startsAt)), b.minutes) })),
      };
    });
  });

  constructor() {
    void this.load();
    this.api.get<{ availability: Window[] }>('/api/coach/pro/profile').then((p) => this.availability.set(p.availability), (e) => this.error.set(messageOf(e)));
  }

  private box(startMinute: number, minutes: number): { top: number; height: number } {
    const top = Math.max(0, (startMinute - FIRST_HOUR * 60) / 60 * PX_PER_HOUR);
    const bottom = Math.min(HOURS * PX_PER_HOUR, (startMinute + minutes - FIRST_HOUR * 60) / 60 * PX_PER_HOUR);
    return { top, height: Math.max(18, bottom - top) };
  }

  private async load(): Promise<void> {
    const from = this.weekStart();
    const to = new Date(from.getTime() + 7 * DAY_MS);
    try {
      const [list, requests] = await Promise.all([
        this.api.get<Booking[]>('/api/coach/pro/bookings', { from: from.toISOString(), to: to.toISOString() }),
        this.api.get<Booking[]>('/api/coach/pro/bookings/requests'),
      ]);
      this.bookings.set(list);
      this.requests.set(requests);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected move(days: number): void {
    this.weekStart.set(new Date(this.weekStart().getTime() + days * DAY_MS));
    void this.load();
  }

  protected today(): void {
    this.weekStart.set(mondayOf(new Date()));
    void this.load();
  }

  protected summaryOf(weekday: number): string {
    const list = this.availability().filter((w) => w.weekday === weekday);
    return list.length ? list.map((w) => `${hm(w.startMinute)} – ${hm(w.endMinute)}`).join(', ') : '—';
  }

  protected edit(): void {
    const draft: Record<number, EditWindow[]> = {};
    for (const w of this.weekdayNumbers) {
      draft[w] = this.availability().filter((x) => x.weekday === w).map((x) => ({ start: hm(x.startMinute), end: hm(x.endMinute) }));
    }
    this.draft.set(draft);
    this.saveError.set('');
    this.editing.set(true);
  }

  protected add(weekday: number): void {
    this.draft.update((d) => ({ ...d, [weekday]: [...d[weekday], { start: '18:00', end: '20:00' }] }));
  }

  protected remove(weekday: number, i: number): void {
    this.draft.update((d) => ({ ...d, [weekday]: d[weekday].filter((_, j) => j !== i) }));
  }

  protected async save(): Promise<void> {
    const windows: Window[] = [];
    for (const w of this.weekdayNumbers) {
      for (const x of this.draft()[w]) {
        if (!x.start || !x.end) continue;
        windows.push({ weekday: w, startMinute: toMinute(x.start), endMinute: x.end === '00:00' ? 1440 : toMinute(x.end) });
      }
    }
    this.saving.set(true);
    this.saveError.set('');
    try {
      this.availability.set(await this.api.put<Window[]>('/api/coach/pro/availability', { windows }));
      this.editing.set(false);
      this.toast.ok('Disponibilités enregistrées.');
    } catch (e) {
      this.saveError.set(messageOf(e));
    } finally {
      this.saving.set(false);
    }
  }
}
