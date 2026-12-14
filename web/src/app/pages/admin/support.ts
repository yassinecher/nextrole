import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { dirOf } from '../../core/bidi';
import { fmtDateTime } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';
import { STATUS_LABEL, TOPICS } from '../help/help';
import { SupportThread, THREAD_STYLES } from '../help/request';

interface Row { id: string; topic: string; subject: string; status: string; updatedAt: string; messages: number; lastAuthor: string }
interface Channel { chosen: string; effective: string; problem: string | null }
interface Providers { email: Channel; sms: Channel; last7Days: Record<string, number>; notifications7Days: number; supportEmail: string | null;
  contactEmail: string | null; sentToday: Record<string, number>; dailyLimit: number;
  last: { channel: string; status: string; provider: string | null; error: string | null; kind: string; createdAt: string }[] }

const KIND: Record<string, string> = { coach_message: 'Message', practice_report: 'Rapport', coach_approved: 'Coach validé',
  support_reply: 'Réponse support', support_received: 'Demande reçue', auto_apply_review: 'Candidatures prêtes',
  auto_apply_sent: 'Candidatures envoyées', gmail_reconnect: 'Gmail à reconnecter', support_new: 'Nouvelle demande', test: 'Test' };
const DELIVERY: Record<string, string> = { pending: 'En attente', sent: 'Envoyé', skipped: 'Non envoyé', failed: 'Échec' };
/** Why an e-mail did not leave; another code shows as it is. */
const WHY: Record<string, string> = { log_only: 'Pas de fournisseur', provider_off: 'Canal désactivé', not_confirmed: 'Adresse non confirmée',
  address: 'Adresse de test', daily_limit: 'Limite du jour : part demain matin', unreachable: 'Brevo ne répond pas',
  ip_refused: 'Brevo refuse ce serveur : autorisez son adresse IP dans Brevo', http_401: 'Clé Brevo refusée' };
const SENT: Record<string, string> = { code: 'codes', notification: 'notifications', support: 'demandes reçues', answer: 'réponses' };
const MAIL: Record<string, string> = { pending: 'e-mail en attente', sent: 'envoyé par e-mail', failed: 'e-mail non envoyé' };
const PROVIDER: Record<string, string> = { off: 'Désactivé', log: 'Journal seulement (rien ne part)', brevo: 'Brevo' };

/** Support for the admin: the requests to answer, the thread, and the e-mail / SMS providers (§7). */
@Component({
  selector: 'nr-admin-support',
  imports: [FormsModule, Icon],
  styles: THREAD_STYLES + `
    .sq { display: grid; grid-template-columns: minmax(260px, 360px) minmax(0, 1fr); gap: 16px; align-items: start; }
    .sq-row { display: block; width: 100%; text-align: start; padding: 10px; border: 0; border-bottom: 1px solid var(--border-default); background: none; cursor: pointer; color: inherit; }
    .sq-row.on { background: var(--bg-brand-soft); }
    .sq-row b { display: block; font: 600 13px/18px var(--font); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    @media (max-width: 860px) { .sq { grid-template-columns: 1fr; } }
  `,
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Support</h1>
        <p class="b13 c-sec">Les demandes des utilisateurs et des visiteurs.@if (boxes()) { Chacune arrive aussi dans la boîte <span dir="ltr">{{ boxes() }}</span>. }
          Votre réponse prévient la personne dans nextrole et par e-mail.</p></div>
        <button class="btn btn-secondary" type="button" (click)="load()"><svg nrIcon="refresh"></svg>Actualiser</button></div>
      <div class="card row wrap">
        <label class="field"><span class="lbl">Afficher</span>
          <span class="sel"><select name="filter" [(ngModel)]="filter" (change)="load()">
            <option value="open">En attente ({{ counts()['open'] ?? 0 }})</option>
            <option value="answered">Répondu ({{ counts()['answered'] ?? 0 }})</option>
            <option value="closed">Fermé ({{ counts()['closed'] ?? 0 }})</option>
            <option value="all">Toutes</option>
          </select><svg nrIcon="chevron-down"></svg></span></label>
      </div>
      <div class="sq">
        <section class="card" aria-label="Demandes" style="padding: 6px">
          @for (r of rows(); track r.id) {
            <button type="button" class="sq-row" [class.on]="r.id === thread()?.request?.id" (click)="open(r.id)">
              <b dir="auto">{{ r.subject }}</b>
              <span class="c11 c-sec">{{ topic(r.topic) }} · {{ when(r.updatedAt) }} · {{ status[r.status] }}{{ r.lastAuthor === 'user' ? ' · à répondre' : '' }}</span>
            </button>
          } @empty {
            <p class="b13 c-sec" style="padding: 10px">Aucune demande.</p>
          }
        </section>
        <section class="card" aria-label="Demande">
          @if (thread(); as t) {
            <div class="row between wrap"><div><h2 class="h16" dir="auto" style="margin: 0">{{ t.request.subject }}</h2>
              <span class="c11 c-sec">{{ t.guest ? 'Visiteur sans compte' : (t.name || 'Utilisateur') }} · <span dir="ltr">{{ t.email }}</span> · {{ status[t.request.status] }}</span></div>
              <div class="row" style="gap: 6px">
                @if (t.request.status !== 'closed') { <button class="btn btn-ghost btn-sm" type="button" (click)="setStatus('closed')">Fermer</button> }
                @else { <button class="btn btn-ghost btn-sm" type="button" (click)="setStatus('open')">Rouvrir</button> }
              </div></div>
            <div class="sp-log" style="margin-top: 12px">
              @for (m of t.messages; track m.id) {
                <div class="sp-msg" [class.mine]="m.author === 'admin'" [attr.dir]="dir(m.text)">{{ m.text }}
                  <small dir="ltr">{{ m.author === 'admin' ? 'Équipe' : 'Utilisateur' }} · {{ when(m.createdAt) }}@if (m.author === 'admin' && m.mail) { · {{ mail[m.mail] }} }</small></div>
              }
            </div>
            @if (t.guest) { <p class="c11 c-sec">{{ providers()?.email?.effective === 'brevo' ? 'Visiteur sans compte : votre réponse part à son adresse e-mail.'
              : 'Visiteur sans compte, et l’envoi d’e-mails est arrêté : répondez depuis votre boîte.' }}</p> }
            <form (submit)="$event.preventDefault(); answer()" class="row" style="gap: 8px; align-items: flex-end; margin-top: 12px">
              <label class="input area" style="flex: 1"><span class="sr-only">Réponse</span>
                <textarea name="text" rows="3" dir="auto" maxlength="4000" [(ngModel)]="text" placeholder="Votre réponse…"></textarea></label>
              <button class="btn btn-primary" type="submit" [disabled]="busy() || !text.trim()"><svg nrIcon="send" class="ic-14"></svg>Répondre</button>
            </form>
          } @else {
            <p class="b13 c-sec">Choisissez une demande.</p>
          }
        </section>
      </div>

      <section class="card" aria-labelledby="h-prov">
        <h2 class="h16" id="h-prov">Envoi des notifications</h2>
        @if (providers(); as p) {
          <div class="row wrap" style="gap: 24px">
            <span class="b13"><b>E-mail :</b> {{ provider(p.email.effective) }}@if (p.email.problem) { <span class="c-sec"> ({{ p.email.problem }})</span> }</span>
            <span class="b13"><b>SMS :</b> {{ provider(p.sms.effective) }}@if (p.sms.problem) { <span class="c-sec"> ({{ p.sms.problem }})</span> }</span>
            <span class="b13"><b>E-mails aujourd’hui :</b> {{ total() }} sur {{ p.dailyLimit }}@if (today()) { <span class="c-sec"> ({{ today() }})</span> }</span>
            <span class="b13"><b>7 derniers jours :</b> {{ p.notifications7Days }} notification(s) dans l’app</span>
          </div>
          <p class="c11 c-sec">Réglages dans .env : NOTIFY_EMAIL_PROVIDER, BREVO_API_KEY, NOTIFY_EMAIL_FROM, SUPPORT_EMAIL, CONTACT_EMAIL, NOTIFY_DAILY_LIMIT.
            Les codes gardent toujours leur place dans la limite du jour.</p>
          @if (p.last.length) {
            <div class="tw"><table class="tbl"><thead><tr><th>Date</th><th>Type</th><th>Canal</th><th>État</th><th>Raison</th></tr></thead><tbody>
              @for (d of p.last; track $index) {
                <tr><td>{{ when(d.createdAt) }}</td><td>{{ kind[d.kind] ?? d.kind }}</td><td>{{ d.channel === 'sms' ? 'SMS' : 'E-mail' }}</td><td>{{ delivery[d.status] ?? d.status }}</td><td>{{ d.error ? (why[d.error] ?? d.error) : '' }}</td></tr>
              }
            </tbody></table></div>
          }
          <button class="btn btn-secondary" type="button" (click)="test()"><svg nrIcon="bell" class="ic-14"></svg>M’envoyer un test</button>
        }
      </section>
    </main>
  `,
})
export class AdminSupport {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  protected readonly status = STATUS_LABEL;
  protected readonly kind = KIND;
  protected readonly delivery = DELIVERY;
  protected readonly why = WHY;
  protected readonly mail = MAIL;
  protected readonly when = fmtDateTime;
  protected readonly dir = (t: string) => dirOf(t);
  protected readonly rows = signal<Row[]>([]);
  protected readonly counts = signal<Record<string, number>>({});
  protected readonly thread = signal<SupportThread | null>(null);
  protected readonly providers = signal<Providers | null>(null);
  /** The team's mailboxes, where every request also arrives. */
  protected readonly boxes = computed(() => [...new Set([this.providers()?.supportEmail, this.providers()?.contactEmail].filter(Boolean))].join(' ou '));
  protected readonly total = computed(() => Object.values(this.providers()?.sentToday ?? {}).reduce((a, b) => a + b, 0));
  protected readonly today = computed(() => Object.entries(this.providers()?.sentToday ?? {}).map(([k, n]) => `${SENT[k] ?? k} : ${n}`).join(', '));
  protected readonly busy = signal(false);
  protected filter = 'open';
  protected text = '';

  constructor() {
    void this.load();
    this.api.get<Providers>('/api/account/admin/notifications').then((p) => this.providers.set(p), () => undefined);
    // From the bell or the e-mail: the request opens at once.
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe((p) => {
      const wanted = p.get('demande');
      if (wanted && /^[0-9a-f-]{36}$/.test(wanted)) void this.open(wanted);
    });
    const timer = setInterval(() => !document.hidden && void this.load(true), 30000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  protected topic(t: string): string {
    return TOPICS.find((x) => x.value === t)?.label ?? t;
  }

  protected provider(p: string): string {
    return PROVIDER[p] ?? p;
  }

  protected async load(quiet = false): Promise<void> {
    try {
      const r = await this.api.get<{ items: Row[]; counts: Record<string, number> }>(`/api/account/admin/support?status=${this.filter}`);
      this.rows.set(r.items);
      this.counts.set(r.counts);
      const open = this.thread();
      if (open && quiet) this.thread.set(await this.api.get<SupportThread>(`/api/account/admin/support/${open.request.id}`));
    } catch (e) {
      if (!quiet) this.toast.error(messageOf(e));
    }
  }

  protected async open(id: string): Promise<void> {
    try {
      this.thread.set(await this.api.get<SupportThread>(`/api/account/admin/support/${id}`));
      this.text = '';
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected async answer(): Promise<void> {
    const t = this.thread();
    if (!t) return;
    this.busy.set(true);
    try {
      this.thread.set(await this.api.post<SupportThread>(`/api/account/admin/support/${t.request.id}/messages`, { text: this.text.trim() }));
      this.text = '';
      this.toast.ok('Réponse envoyée.');
      void this.load(true);
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected async setStatus(status: string): Promise<void> {
    const t = this.thread();
    if (!t) return;
    try {
      this.thread.set(await this.api.post<SupportThread>(`/api/account/admin/support/${t.request.id}/status`, { status }));
      void this.load(true);
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected async test(): Promise<void> {
    try {
      await this.api.post('/api/account/admin/notifications/test');
      this.toast.ok('Test envoyé : regardez la cloche.');
      window.dispatchEvent(new Event('nr-notifications'));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }
}
