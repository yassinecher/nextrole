import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { ago, fmtDateTime, fmtDay, fmtRating, initials, stars } from '../../core/format';
import { Icon } from '../../core/icons';
import { Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';
import { EXPERIENCE_LABEL, Specialty, SPECIALTY_LABEL } from '../coaching/common';
import { pageOf, Pager } from '../../core/pager';

type Tab = 'pending' | 'approved' | 'suspended' | 'reviews' | 'disputes';
interface AdminCoach {
  id: string; name: string; status: string; job: string; experience: string; specialties: Specialty[]; link: string | null;
  motivation: string; identityOk: boolean; backgroundOk: boolean; callAt: string | null; decisionNote: string | null;
  decidedAt: string | null; appliedAt: string; rating: number | null; reviews: number;
}
interface AdminList { items: AdminCoach[]; counts: Record<string, number>; rating: number | null; oldestPending: string | null; flaggedReviews: number }
interface FlaggedReview { bookingId: string; coachName: string; author: string; formatTitle: string; stars: number; text: string | null; reply: string | null; createdAt: string }
interface Decision { coach: AdminCoach; decision: 'reject' | 'suspend'; note: string }

/** The local value of an <input type="datetime-local">. */
function toLocalInput(iso: string | null): string {
  if (!iso) return '';
  const d = new Date(iso);
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}

/** S57: check the new coaches, watch the reviews, settle disputes. The content of sessions stays private. */
@Component({
  selector: 'nr-admin-coaches',
  imports: [FormsModule, Icon, Modal, Pager],
  styleUrl: '../../../design/boards/S57-admin-coaches.css',
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Coachs</h1>
        <p class="b13 c-sec">Vérifier les nouveaux coachs, veiller sur les avis, régler les litiges. Le contenu des séances reste entre le coach et son client.</p></div></div>
      @if (list(); as l) {
        <div class="grid4">
          <div class="metric"><span class="c11 c-sec">À vérifier</span><b class="d28">{{ l.counts['pending'] ?? 0 }}</b><span class="c11 c-sec">@if (l.oldestPending) { La plus ancienne {{ ago(l.oldestPending) }} } @else { Rien en attente }</span></div>
          <div class="metric"><span class="c11 c-sec">Coachs actifs</span><b class="d28">{{ l.counts['approved'] ?? 0 }}</b><span class="c11 c-sec">{{ l.counts['suspended'] ?? 0 }} suspendu(s)</span></div>
          <div class="metric"><span class="c11 c-sec">Note moyenne</span><b class="d28">{{ rating(l.rating) }}</b><span class="c11 c-sec">Sur tous les avis visibles</span></div>
          <div class="metric"><span class="c11 c-sec">Avis signalés</span><b class="d28">{{ l.flaggedReviews }}</b><span class="c11 c-sec">À relire</span></div>
        </div>
      }
      <nav class="tabs" aria-label="Coachs">
        @for (t of tabs; track t.id) {
          <button class="tab" type="button" [class.is-active]="tab() === t.id" [attr.aria-pressed]="tab() === t.id" (click)="open(t.id)">{{ t.label }}
            @if (count(t.id); as n) { <span class="n">{{ n }}</span> }</button>
        }
      </nav>
      @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
      @switch (tab()) {
        @case ('reviews') {
          @for (r of pageOf(reviews(), pgReviews(), 20); track r.bookingId) {
            <section class="card" [attr.aria-label]="'Avis sur ' + r.coachName">
              <div class="row between wrap"><span class="b13"><span style="color: #d99a1e">{{ stars(r.stars) }}</span> <b>{{ r.author }}</b> sur <b>{{ r.coachName }}</b> · {{ r.formatTitle }}</span>
                <span class="c11 c-sec">{{ day(r.createdAt) }}</span></div>
              @if (r.text) { <p class="qt">{{ r.text }}</p> }
              @if (r.reply) { <p class="b12 c-sec"><b>Réponse du coach :</b> {{ r.reply }}</p> }
              <div class="row between wrap"><span class="c11 c-sec">Un avis n’est masqué que s’il est injurieux, faux ou hors sujet.</span>
                <span class="row" style="gap: 8px"><button class="btn btn-secondary btn-sm" type="button" [disabled]="busy()" (click)="moderate(r, 'keep')">Garder l’avis</button>
                  <button class="btn btn-danger btn-sm" type="button" [disabled]="busy()" (click)="moderate(r, 'hide')">Masquer</button></span></div>
            </section>
          } @empty { <div class="empty card"><b>Aucun avis signalé</b><span class="b13 c-sec">Les coachs peuvent signaler un avis : il arrive ici.</span></div> }
          <nr-pager [total]="reviews().length" [size]="20" [(page)]="pgReviews" label="Pages des avis" />
        }
        @case ('disputes') {
          <div class="empty card"><b>Aucun litige</b><span class="b13 c-sec">Un client peut ouvrir un litige après une séance payée. Il arrive ici avec le paiement concerné.</span></div>
        }
        @default {
          @if (!list()) {
            <div class="loading"><span class="spin"></span>Chargement…</div>
          } @else {
            @for (c of pageOf(list()!.items, pgCoaches(), 20); track c.id) {
              <section class="card" [attr.aria-label]="c.name">
                <div class="row between wrap" style="align-items: flex-start">
                  <div class="row" style="gap: 12px"><span class="av av-l">{{ initials(c.name) }}</span>
                    <div class="col" style="gap: 2px"><b class="h16">{{ c.name }}</b>
                      <span class="b12 c-sec">{{ c.job }} · {{ experience[c.experience] }} · candidature {{ ago(c.appliedAt) }}</span>
                      @if (c.status === 'approved') { <span class="b12">★ {{ rating(c.rating) }} · {{ c.reviews }} avis · validé le {{ day(c.decidedAt) }}</span> }</div></div>
                  @if (c.link) { <a class="t13" [href]="c.link" target="_blank" rel="noopener noreferrer nofollow"><svg nrIcon="external" class="ic-14"></svg>Son parcours</a> }
                </div>
                @if (c.specialties.length) { <div class="row wrap" style="gap: 6px">@for (s of c.specialties; track s) { <span class="chip static">{{ specialtyLabel[s] }}</span> }</div> }
                <p class="qt">{{ c.motivation }}</p>
                @if (c.decisionNote) { <p class="b12 c-sec"><b>Note :</b> {{ c.decisionNote }}</p> }
                @if (c.status === 'pending') {
                  <div class="chk">
                    <label class="st" [class.ok]="c.identityOk" [class.todo]="!c.identityOk"><input type="checkbox" [checked]="c.identityOk" (change)="check(c, { identityOk: $any($event.target).checked })">Identité vérifiée</label>
                    <label class="st" [class.ok]="c.backgroundOk" [class.todo]="!c.backgroundOk"><input type="checkbox" [checked]="c.backgroundOk" (change)="check(c, { backgroundOk: $any($event.target).checked })">Parcours vérifié</label>
                    <span class="st" [class.ok]="c.callAt" [class.wait]="!c.callAt"><svg nrIcon="calendar" class="ic-12"></svg>
                      @if (c.callAt) { Échange le {{ dateTime(c.callAt) }} } @else { Échange à planifier }</span>
                    <span class="input" style="min-height: 32px"><input type="datetime-local" [value]="local(c.callAt)" aria-label="Date de l’échange"
                      (change)="check(c, { callAt: $any($event.target).value ? toIso($any($event.target).value) : null })"></span>
                  </div>
                  <div class="row" style="gap: 8px; justify-content: flex-end">
                    <button class="btn btn-ghost" type="button" [disabled]="busy()" (click)="decision.set({ coach: c, decision: 'reject', note: '' })">Refuser</button>
                    <button class="btn btn-primary" type="button" [disabled]="busy() || !c.identityOk || !c.backgroundOk || !c.callAt" (click)="decide(c, 'approve', null)">Valider le profil</button>
                  </div>
                } @else if (c.status === 'approved') {
                  <div class="row" style="justify-content: flex-end"><button class="btn btn-ghost" type="button" [disabled]="busy()" (click)="decision.set({ coach: c, decision: 'suspend', note: '' })">Suspendre</button></div>
                } @else if (c.status === 'suspended') {
                  <div class="row" style="justify-content: flex-end"><button class="btn btn-secondary" type="button" [disabled]="busy()" (click)="decide(c, 'approve', null)">Réactiver le profil</button></div>
                }
              </section>
            } @empty {
              <div class="empty card"><b>{{ tab() === 'pending' ? 'Aucune candidature à vérifier' : 'Personne ici' }}</b>
                <span class="b13 c-sec">{{ tab() === 'pending' ? 'Les nouvelles candidatures de coach arrivent ici.' : 'La liste est vide.' }}</span></div>
            }
            <nr-pager [total]="list()!.items.length" [size]="20" [(page)]="pgCoaches" label="Pages des coachs" />
          }
        }
      }
    </main>
    @if (decision(); as d) {
      <nr-modal [title]="d.decision === 'reject' ? 'Refuser la candidature' : 'Suspendre le coach'" (closed)="decision.set(null)">
        <p class="b13 c-sec">{{ d.decision === 'reject' ? d.coach.name + ' peut proposer une nouvelle candidature plus tard.' : 'Son profil n’apparaît plus aux candidats. Les séances déjà payées sont à régler à part.' }}</p>
        <label class="field"><span class="lbl">Un mot pour {{ d.coach.name.split(' ')[0] }}</span>
          <span class="input area"><textarea name="note" maxlength="600" style="min-height: 80px" [(ngModel)]="d.note"></textarea></span></label>
        <div class="row" style="justify-content: flex-end"><button class="btn btn-ghost" type="button" (click)="decision.set(null)">Annuler</button>
          <button class="btn btn-danger" type="button" [disabled]="busy()" (click)="decide(d.coach, d.decision, d.note)">{{ d.decision === 'reject' ? 'Refuser' : 'Suspendre' }}</button></div>
      </nr-modal>
    }
  `,
})
export class AdminCoaches {
  protected readonly pgReviews = signal(0);
  protected readonly pgCoaches = signal(0);
  protected readonly pageOf = pageOf;
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly tab = signal<Tab>('pending');
  protected readonly list = signal<AdminList | null>(null);
  protected readonly reviews = signal<FlaggedReview[]>([]);
  protected readonly decision = signal<Decision | null>(null);
  protected readonly error = signal('');
  protected readonly busy = signal(false);
  protected readonly tabs: { id: Tab; label: string }[] = [
    { id: 'pending', label: 'À vérifier' }, { id: 'approved', label: 'Actifs' }, { id: 'suspended', label: 'Suspendus' },
    { id: 'reviews', label: 'Avis' }, { id: 'disputes', label: 'Litiges' },
  ];
  protected readonly experience = EXPERIENCE_LABEL;
  protected readonly specialtyLabel = SPECIALTY_LABEL;
  protected readonly initials = initials;
  protected readonly rating = fmtRating;
  protected readonly stars = stars;
  protected readonly day = fmtDay;
  protected readonly dateTime = fmtDateTime;
  protected readonly ago = ago;
  protected readonly local = toLocalInput;

  constructor() {
    void this.load();
  }

  protected toIso(local: string): string {
    return new Date(local).toISOString();
  }

  protected count(t: Tab): number {
    const l = this.list();
    if (!l) return 0;
    if (t === 'reviews') return l.flaggedReviews;
    return t === 'pending' ? l.counts['pending'] ?? 0 : 0;
  }

  protected open(t: Tab): void {
    this.tab.set(t);
    void this.load();
  }

  private async load(): Promise<void> {
    this.error.set('');
    try {
      const t = this.tab();
      if (t === 'reviews') this.reviews.set(await this.api.get<FlaggedReview[]>('/api/coach/admin/reviews'));
      const status = t === 'reviews' || t === 'disputes' ? 'pending' : t;
      const l = await this.api.get<AdminList>('/api/coach/admin/coaches', { status });
      this.list.set(l);
    } catch (e) {
      this.error.set(messageOf(e));
    }
  }

  protected async check(c: AdminCoach, change: { identityOk?: boolean; backgroundOk?: boolean; callAt?: string | null }): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.patch(`/api/coach/admin/coaches/${c.id}`, change);
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async decide(c: AdminCoach, decision: 'approve' | 'reject' | 'suspend', note: string | null): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.post(`/api/coach/admin/coaches/${c.id}/decision`, { decision, note: note?.trim() || null });
      this.decision.set(null);
      this.toast.ok(decision === 'approve' ? `${c.name} est coach.` : decision === 'reject' ? 'Candidature refusée.' : 'Coach suspendu.');
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async moderate(r: FlaggedReview, action: 'keep' | 'hide'): Promise<void> {
    this.busy.set(true);
    try {
      await this.api.post(`/api/coach/admin/reviews/${r.bookingId}`, { action });
      this.toast.ok(action === 'hide' ? 'Avis masqué.' : 'Avis gardé.');
      await this.load();
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }
}
