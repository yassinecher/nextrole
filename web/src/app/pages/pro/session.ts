import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { fmtDateTime, fmtDt, fmtLong, fmtMinutes, fmtTime } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { Booking, BOOKING_STATUS, bookingTitle, GridRow, Report, Shares } from '../coaching/common';

interface SessionFile { booking: Booking; client: { id: string; name: string; shares: Shares; notes: string } }
type Score = 'answers' | 'structure' | 'examples';

/** S55, S54 and S43: one session for the coach: confirm or decline, the visio link, then the report grid and its summary. */
@Component({
  selector: 'nr-pro-session',
  imports: [FormsModule, RouterLink, Icon, Confirm],
  styleUrl: '../../../design/boards/S55-pro-session-report.css',
  template: `
    <main class="main">
      <a class="tnote" routerLink="/pro/agenda"><svg nrIcon="arrow-left" class="ic-14"></svg>Agenda</a>
      @if (error()) {
        <div class="callout danger" role="alert">{{ error() }}</div>
      } @else if (!file()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        @let b = file()!.booking;
        <div class="ph">
          <div class="hd"><span class="badge" [class]="status[b.status].badge" style="align-self: flex-start">{{ status[b.status].label }}</span>
            <h1 class="d28">{{ title(b) }}</h1>
            <p class="b13 c-sec">Avec <a [routerLink]="['/pro/clients', b.candidateId]">{{ b.candidateName }}</a> · {{ long(b.startsAt) }} à {{ time(b.startsAt) }} · {{ minutes(b.minutes) }}</p></div>
          <div class="row" style="gap: 8px">
            <a class="btn btn-secondary" routerLink="/pro/messages" [queryParams]="{ client: b.candidateId }"><svg nrIcon="message"></svg>Écrire</a>
            @if (b.status === 'confirmed' && started() && !live()) { <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="done(b)"><svg nrIcon="check"></svg>Marquer terminée</button> }
          </div>
        </div>
        @if (actionError()) { <p class="callout danger" role="alert">{{ actionError() }}</p> }
        @if (b.status === 'confirmed' && live(); as l) {
          <section class="card" aria-labelledby="h-live" style="border-color: #173a2c; display: flex; flex-direction: column; gap: 10px">
            <div class="row between wrap" style="gap: 12px">
              <h2 class="h16" id="h-live">Séance en cours · {{ l.clock }} · {{ l.left }} min restantes</h2>
              <div class="row" style="gap: 8px">
                @if (b.meetingUrl) { <a class="btn btn-secondary" [href]="b.meetingUrl" target="_blank" rel="noopener noreferrer"><svg nrIcon="video"></svg>Ouvrir la visio</a> }
                <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="done(b)"><svg nrIcon="check"></svg>Terminer la séance</button>
              </div>
            </div>
            <div class="progress" role="progressbar" aria-label="Temps écoulé" [attr.aria-valuenow]="l.pct" aria-valuemin="0" aria-valuemax="100"
                 style="height: 6px; background: #e4e7e3; border-radius: 3px; overflow: hidden"><span [style.width.%]="l.pct" style="display: block; height: 100%; background: #173a2c"></span></div>
            <p class="c11 c-sec">Notez chaque question dans la grille pendant la séance : tout est gardé en brouillon. Vos notes restent privées.</p>
          </section>
        }
        <div class="cols">
          <div class="mc">
            @if (b.status === 'requested') {
              <section class="card" aria-labelledby="h-answer">
                <h2 class="h16" id="h-answer">Répondre à la demande</h2>
                <p class="b13 c-sec">Confirmez avant le {{ dateTime(b.confirmBefore) }}. Sans réponse, la réservation est annulée et le paiement est remboursé.</p>
                <label class="field"><span class="lbl">Lien de la visio</span>
                  <span class="input"><input type="url" name="meeting" [(ngModel)]="meetingUrl" placeholder="https://meet.jit.si/…"></span>
                  <span class="hint">Il est envoyé à {{ first(b.candidateName) }} une fois la séance confirmée. Vous pouvez l’ajouter plus tard.</span></label>
                <div class="row" style="gap: 8px; justify-content: flex-end">
                  <button class="btn btn-ghost" type="button" [disabled]="busy()" (click)="askDecline(b)">Refuser</button>
                  <button class="btn btn-primary" type="button" [disabled]="busy()" (click)="confirm(b)"><svg nrIcon="check"></svg>Confirmer la séance</button></div>
              </section>
            }
            @if (b.status === 'confirmed') {
              <section class="card" aria-labelledby="h-visio">
                <h2 class="h16" id="h-visio">La visio</h2>
                <div class="row" style="gap: 8px">
                  <span class="input" style="flex: 1"><input type="url" name="meeting2" [(ngModel)]="meetingUrl" placeholder="https://…" aria-label="Lien de la visio"></span>
                  <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="saveMeeting(b)">Enregistrer</button>
                  @if (b.meetingUrl && !live()) { <a class="btn btn-primary" [href]="b.meetingUrl" target="_blank" rel="noopener noreferrer"><svg nrIcon="video"></svg>Ouvrir</a> }
                </div>
                <p class="c11 c-sec">La vidéo des séances n’est jamais enregistrée.</p>
              </section>
            }
            @if (b.status === 'confirmed' || b.status === 'done') {
              <section class="card" aria-labelledby="h-grid">
                <div class="card-h"><h2 class="h16" id="h-grid">La grille</h2>
                  @if (!shared()) { <button class="btn btn-ghost btn-sm" type="button" (click)="addRow()"><svg nrIcon="plus"></svg>Ajouter une question</button> }</div>
                <table class="gt">
                  <thead><tr><th scope="col">Question posée</th><th class="n" scope="col">Répond</th><th class="n" scope="col">Structure</th><th class="n" scope="col">Exemples</th><th scope="col"><span class="sr-only">Retirer</span></th></tr></thead>
                  <tbody>
                    @for (g of grid(); track $index; let i = $index) {
                      <tr>
                        <td><span class="input" style="min-height: 34px"><input [ngModel]="g.question" (ngModelChange)="patch(i, { question: $event })" [disabled]="shared()" maxlength="200" [attr.aria-label]="'Question ' + (i + 1)" placeholder="La question"></span>
                          <span class="input" style="min-height: 30px; margin-top: 6px"><input [ngModel]="g.note ?? ''" (ngModelChange)="patch(i, { note: $event })" [disabled]="shared()" maxlength="400" placeholder="Une note (facultatif)" [attr.aria-label]="'Note, question ' + (i + 1)"></span></td>
                        @for (c of scores; track c) {
                          <td class="n" [attr.data-k]="scoreLabel[c]"><span class="sel"><select [ngModel]="g[c]" (ngModelChange)="setScore(i, c, $event)" [disabled]="shared()" [attr.aria-label]="scoreLabel[c] + ', question ' + (i + 1)">
                            <option [ngValue]="null">—</option>@for (n of [1, 2, 3, 4, 5]; track n) { <option [ngValue]="n">{{ n }}</option> }
                          </select><svg nrIcon="chevron-down"></svg></span></td>
                        }
                        <td>@if (!shared()) { <button class="ib ib-ghost ib-sm" type="button" aria-label="Retirer" (click)="removeRow(i)"><svg nrIcon="x"></svg></button> }</td>
                      </tr>
                    }
                  </tbody>
                </table>
                <p class="c11 c-sec">Notes de 1 à 5 sur les réponses. Jamais sur la personne, sa voix ou son visage.</p>
                <label class="field"><span class="lbl">Vos notes de séance</span>
                  <span class="input area"><textarea name="notes" maxlength="4000" style="min-height: 90px" [(ngModel)]="notes" [disabled]="shared()"
                    placeholder="Ce que vous avez observé. Privées : jamais montrées au client."></textarea></span></label>
              </section>
              <section class="card" aria-labelledby="h-rep">
                <div class="card-h"><h2 class="h16" id="h-rep">Compte rendu pour {{ first(b.candidateName) }}</h2>
                  @if (!shared()) { <button class="btn btn-accent btn-sm" type="button" [disabled]="suggesting()" (click)="suggest(b)"><svg nrIcon="sparkle"></svg>{{ suggesting() ? 'L’IA résume…' : 'Résumer avec l’IA' }}</button> }</div>
                @if (suggestError()) { <p class="callout danger" role="alert">{{ suggestError() }}</p> }
                @if (!shared()) { <p class="c11 c-sec">L’IA part de votre grille et de vos notes, sans nom. Vous relisez et corrigez avant de partager.</p> }
                <div class="ins">
                  <label class="field"><span class="lbl">Acquis</span><span class="input area"><textarea name="acquired" maxlength="800" style="min-height: 80px" [(ngModel)]="acquired" [disabled]="shared()"></textarea></span></label>
                  <label class="field"><span class="lbl">À travailler</span><span class="input area"><textarea name="toWork" maxlength="800" style="min-height: 80px" [(ngModel)]="toWork" [disabled]="shared()"></textarea></span></label>
                </div>
                <label class="field"><span class="lbl">Prochaine étape</span><span class="input area"><textarea name="next" maxlength="800" style="min-height: 56px" [(ngModel)]="next" [disabled]="shared()"></textarea></span></label>
                <label class="field"><span class="lbl">Votre message</span><span class="input area"><textarea name="message" maxlength="1200" style="min-height: 80px" [(ngModel)]="message" [disabled]="shared()"></textarea></span></label>
                @if (shared()) {
                  <div class="callout"><svg nrIcon="check"></svg><span>Partagé avec {{ first(b.candidateName) }} le {{ dateTime(b.reportSharedAt) }}.</span></div>
                } @else {
                  <div class="row" style="gap: 8px; justify-content: flex-end">
                    <button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="saveReport(b)">Enregistrer le brouillon</button>
                    <button class="btn btn-primary" type="button" [disabled]="busy() || b.status !== 'done'" (click)="askShare(b)"
                            [attr.title]="b.status !== 'done' ? 'Marquez d’abord la séance terminée' : null">Partager avec {{ first(b.candidateName) }}</button></div>
                  @if (b.status !== 'done') { <p class="c11 c-sec">Vous pourrez partager une fois la séance marquée terminée.</p> }
                }
              </section>
            }
          </div>
          <aside class="sc">
            <section class="card" aria-labelledby="h-info">
              <h2 class="h16" id="h-info">La séance</h2>
              <div class="col" style="gap: 10px">
                <div class="stat"><span>Prix</span><b>{{ b.priceMillimes ? dt(b.priceMillimes) : 'Compris dans le programme' }}</b></div>
                @if (b.goal) { <div class="stat"><span>Ce que {{ first(b.candidateName) }} veut travailler</span><b style="font-weight: 400; white-space: pre-line">{{ b.goal }}</b></div> }
              </div>
            </section>
            <section class="card" aria-labelledby="h-shares">
              <h2 class="h16" id="h-shares">Ce que {{ first(b.candidateName) }} partage</h2>
              <div class="sh"><span class="b13">Ses progrès</span><span class="badge" [class]="file()!.client.shares.progress ? 'bd-s' : 'bd-o'">{{ file()!.client.shares.progress ? 'Oui' : 'Non' }}</span></div>
              <div class="sh"><span class="b13">Son CV</span><span class="badge" [class]="file()!.client.shares.cv ? 'bd-s' : 'bd-o'">{{ file()!.client.shares.cv ? 'Oui' : 'Non' }}</span></div>
              <a class="t13" [routerLink]="['/pro/clients', b.candidateId]">Voir sa fiche</a>
            </section>
          </aside>
        </div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class ProSessionPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id')!;

  protected readonly file = signal<SessionFile | null>(null);
  protected readonly grid = signal<GridRow[]>([]);
  protected readonly error = signal('');
  protected readonly actionError = signal('');
  protected readonly suggestError = signal('');
  protected readonly busy = signal(false);
  protected readonly suggesting = signal(false);
  protected readonly ask = signal<Ask | null>(null);
  protected readonly status = BOOKING_STATUS;
  protected readonly scores: Score[] = ['answers', 'structure', 'examples'];
  protected readonly scoreLabel: Record<Score, string> = { answers: 'Répond', structure: 'Structure', examples: 'Exemples' };
  protected readonly title = bookingTitle;
  protected readonly time = fmtTime;
  protected readonly dateTime = fmtDateTime;
  protected readonly minutes = fmtMinutes;
  protected readonly dt = fmtDt;
  protected readonly shared = computed(() => !!this.file()?.booking.reportSharedAt);
  protected readonly started = computed(() => {
    const b = this.file()?.booking;
    return !!b && new Date(b.startsAt).getTime() < Date.now();
  });
  /** Ticks every 20 s, for the live banner (S54). */
  private readonly now = signal(Date.now());
  protected readonly live = computed(() => {
    const b = this.file()?.booking;
    if (!b) return null;
    const start = new Date(b.startsAt).getTime();
    const end = start + b.minutes * 60_000;
    const now = this.now();
    if (now < start - 5 * 60_000 || now > end + 15 * 60_000) return null;
    return {
      clock: fmtTime(new Date(now).toISOString()),
      left: Math.max(0, Math.ceil((end - now) / 60_000)),
      pct: Math.min(100, Math.max(0, Math.round(((now - start) / (end - start)) * 100))),
    };
  });
  protected meetingUrl = '';
  protected notes = '';
  protected acquired = '';
  protected toWork = '';
  protected next = '';
  protected message = '';

  constructor() {
    void this.load();
    const timer = setInterval(() => this.now.set(Date.now()), 20_000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  private async load(): Promise<void> {
    try {
      this.set(await this.api.get<SessionFile>(`/api/coach/pro/bookings/${this.id}`));
    } catch (e) {
      this.error.set((e as ApiError).status === 404 ? 'Cette séance n’existe pas.' : messageOf(e));
    }
  }

  private set(f: SessionFile): void {
    this.file.set(f);
    const b = f.booking;
    this.meetingUrl = b.meetingUrl ?? '';
    const r: Report | null = b.report;
    this.grid.set(r?.grid?.length ? r.grid : [1, 2, 3].map(() => ({ question: '', answers: null, structure: null, examples: null, note: null })));
    this.notes = r?.notes ?? '';
    this.acquired = r?.acquired ?? '';
    this.toWork = r?.toWork ?? '';
    this.next = r?.next ?? '';
    this.message = r?.message ?? '';
  }

  private setBooking(b: Booking): void {
    const f = this.file();
    if (f) this.set({ ...f, booking: b });
  }

  protected long(v: string): string {
    return fmtLong(new Date(v));
  }

  protected first(name: string | null): string {
    return name?.split(' ')[0] || 'le client';
  }

  protected patch(i: number, change: Partial<GridRow>): void {
    this.grid.update((rows) => rows.map((r, j) => (j === i ? { ...r, ...change } : r)));
  }

  protected setScore(i: number, c: Score, value: number | null): void {
    this.grid.update((rows) => rows.map((r, j) => (j === i ? { ...r, [c]: value } : r)));
  }

  protected addRow(): void {
    this.grid.update((rows) => (rows.length >= 12 ? rows : [...rows, { question: '', answers: null, structure: null, examples: null, note: null }]));
  }

  protected removeRow(i: number): void {
    this.grid.update((rows) => rows.filter((_, j) => j !== i));
  }

  private filledGrid(): GridRow[] {
    return this.grid().filter((g) => g.question.trim()).map((g) => ({ ...g, question: g.question.trim(), note: g.note?.trim() || null }));
  }

  private async run(action: () => Promise<Booking>, done?: string): Promise<void> {
    this.busy.set(true);
    this.actionError.set('');
    try {
      this.setBooking(await action());
      if (done) this.toast.ok(done);
    } catch (e) {
      const fields = Object.values((e as ApiError).fields ?? {});
      this.actionError.set(fields.length ? fields.join(' ') : messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected confirm(b: Booking): Promise<void> {
    return this.run(() => this.api.post<Booking>(`/api/coach/pro/bookings/${b.id}/confirm`, { meetingUrl: this.meetingUrl.trim() || null }), 'Séance confirmée.');
  }

  protected saveMeeting(b: Booking): Promise<void> {
    return this.run(() => this.api.put<Booking>(`/api/coach/pro/bookings/${b.id}/meeting`, { meetingUrl: this.meetingUrl.trim() || null }), 'Lien enregistré.');
  }

  protected done(b: Booking): Promise<void> {
    return this.run(() => this.api.post<Booking>(`/api/coach/pro/bookings/${b.id}/done`), 'Séance terminée. Écrivez le compte rendu.');
  }

  protected saveReport(b: Booking): Promise<void> {
    return this.run(() => this.api.put<Booking>(`/api/coach/pro/bookings/${b.id}/report`, {
      grid: this.filledGrid(), acquired: this.acquired, toWork: this.toWork, next: this.next, message: this.message, notes: this.notes,
    }), 'Brouillon enregistré.');
  }

  protected async suggest(b: Booking): Promise<void> {
    this.suggesting.set(true);
    this.suggestError.set('');
    try {
      const r = await this.api.post<{ acquired: string; toWork: string; next: string; message: string }>(
        `/api/coach/pro/bookings/${b.id}/report/suggest`, { grid: this.filledGrid(), notes: this.notes || null });
      this.acquired = r.acquired ?? this.acquired;
      this.toWork = r.toWork ?? this.toWork;
      this.next = r.next ?? this.next;
      this.message = r.message ?? this.message;
    } catch (e) {
      this.suggestError.set(messageOf(e));
    } finally {
      this.suggesting.set(false);
    }
  }

  protected askDecline(b: Booking): void {
    this.ask.set({
      title: 'Refuser la séance ?',
      text: 'La réservation est annulée et le paiement est remboursé. Le créneau se libère.',
      confirm: 'Refuser',
      danger: true,
      run: async () => this.setBooking(await this.api.post<Booking>(`/api/coach/pro/bookings/${b.id}/decline`)),
    });
  }

  protected askShare(b: Booking): void {
    this.ask.set({
      title: `Partager avec ${this.first(b.candidateName)} ?`,
      text: 'Le compte rendu et la grille lui sont envoyés. Vos notes de séance restent privées. Après le partage, il ne change plus.',
      confirm: 'Partager',
      run: async () => {
        await this.api.put<Booking>(`/api/coach/pro/bookings/${b.id}/report`, {
          grid: this.filledGrid(), acquired: this.acquired, toWork: this.toWork, next: this.next, message: this.message, notes: this.notes,
        });
        this.setBooking(await this.api.post<Booking>(`/api/coach/pro/bookings/${b.id}/report/share`));
        this.toast.ok('Compte rendu partagé.');
      },
    });
  }
}
