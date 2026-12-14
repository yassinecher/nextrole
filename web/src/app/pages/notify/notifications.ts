import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { Api, messageOf } from '../../core/api';
import { dirOf } from '../../core/bidi';
import { fmtDateTime } from '../../core/format';
import { Icon } from '../../core/icons';
import { Toaster } from '../../core/toast';

interface Item { id: string; kind: string; title: string; body: string; link: string | null; createdAt: string; readAt: string | null }
interface Prefs { email: boolean; sms: boolean; phone: string | null; language: 'fr' | 'ar' | 'en'; muted: string[] }

/** Kinds a user can turn off (the support answers always arrive). */
const MUTABLE = [
  { kind: 'coach_message', label: 'Nouveaux messages' },
  { kind: 'practice_report', label: 'Rapports d’entraînement prêts' },
  { kind: 'auto_apply_review', label: 'Candidatures à relire' },
  { kind: 'auto_apply_sent', label: 'Candidatures envoyées' },
  { kind: 'coach_approved', label: 'Validation du profil coach' },
];

/** §7: the notifications of every space, and how to receive them. The texts may be Arabic: each one takes its own direction. */
@Component({
  selector: 'nr-notifications',
  imports: [FormsModule, Icon],
  styles: `
    .nt { display: flex; gap: 12px; align-items: flex-start; padding: 12px 14px; border-radius: var(--r-md); border: 1px solid var(--border-default); }
    .nt.new { background: var(--bg-brand-soft); border-color: transparent; }
    .nt b { display: block; font: 600 14px/20px var(--font); }
    .nt p { margin: 2px 0 0; font: 400 13px/19px var(--font); color: var(--text-secondary); }
    .nt .when { font: 400 11px/14px var(--font); color: var(--text-secondary); }
    .nt-main { flex: 1; min-width: 0; text-align: start; background: none; border: 0; padding: 0; cursor: pointer; color: inherit; }
    .nt-list { display: flex; flex-direction: column; gap: 8px; }
  `,
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Notifications</h1>
        <p class="b13 c-sec">Ce qui s’est passé sur nextrole, et comment vous voulez être prévenu.</p></div>
        @if (unread()) { <button class="btn btn-secondary" type="button" (click)="readAll()"><svg nrIcon="check" class="ic-14"></svg>Tout marquer comme lu</button> }
      </div>
      <div class="cols" style="align-items: flex-start">
        <section class="mc card" aria-labelledby="h-list" style="min-width: 0">
          <h2 class="h16" id="h-list">Récentes @if (unread()) { <span class="badge bd-a">{{ unread() }} non lue{{ unread() > 1 ? 's' : '' }}</span> }</h2>
          @if (items() === null) {
            <div class="loading sk"><span class="spin"></span>Chargement…</div>
          } @else {
            <div class="nt-list">
              @for (n of items(); track n.id) {
                <div class="nt" [class.new]="!n.readAt">
                  <svg nrIcon="bell" class="ic-14" style="margin-top: 3px"></svg>
                  <button class="nt-main" type="button" (click)="open(n)" [attr.aria-label]="n.title + (n.readAt ? '' : ', non lue')">
                    <b [attr.dir]="dir(n.title)">{{ n.title }}</b>
                    <p [attr.dir]="dir(n.body)">{{ n.body }}</p>
                    <span class="when">{{ when(n.createdAt) }}</span>
                  </button>
                  <button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Supprimer : ' + n.title" (click)="remove(n)"><svg nrIcon="trash"></svg></button>
                </div>
              } @empty {
                <p class="b13 c-sec">Aucune notification pour le moment.</p>
              }
            </div>
          }
        </section>
        <aside class="sc card" aria-labelledby="h-prefs">
          <h2 class="h16" id="h-prefs">Comment être prévenu</h2>
          @if (prefs(); as p) {
            <form (submit)="$event.preventDefault(); save()" style="display: flex; flex-direction: column; gap: 14px">
              <p class="c11 c-sec">Dans nextrole : toujours.</p>
              <label class="check"><input class="switch" type="checkbox" name="email" [(ngModel)]="p.email"> Par e-mail</label>
              <label class="check"><input class="switch" type="checkbox" name="sms" [(ngModel)]="p.sms"> Par SMS (messages et réponses du support)</label>
              @if (p.sms) {
                <label class="field"><span class="lbl">Numéro de téléphone</span>
                  <span class="input"><input type="tel" name="phone" dir="ltr" [(ngModel)]="p.phone" placeholder="+216 20 123 456" autocomplete="tel" maxlength="24" /></span></label>
              }
              <label class="field"><span class="lbl">Langue des notifications</span>
                <span class="sel"><select name="language" [(ngModel)]="p.language">
                  <option value="fr">Français</option><option value="ar">العربية</option><option value="en">English</option></select><svg nrIcon="chevron-down"></svg></span></label>
              <fieldset style="border: 0; padding: 0; margin: 0; display: flex; flex-direction: column; gap: 8px">
                <legend class="lbl" style="margin-bottom: 6px">Me prévenir pour</legend>
                @for (k of mutable; track k.kind) {
                  <label class="check"><input type="checkbox" [checked]="!p.muted.includes(k.kind)" (change)="toggle(p, k.kind)"> {{ k.label }}</label>
                }
              </fieldset>
              @if (providers(); as a) {
                @if (!a.emailActive || !a.smsActive) {
                  <p class="c11 c-sec">{{ !a.emailActive && !a.smsActive ? 'Les e-mails et SMS' : !a.emailActive ? 'Les e-mails' : 'Les SMS' }} partiront dès que l’envoi sera activé sur nextrole. En attendant, tout reste ici.</p>
                }
              }
              <button class="btn btn-primary" type="submit" [disabled]="saving()">Enregistrer</button>
            </form>
          } @else {
            <div class="loading sk"><span class="spin"></span>Chargement…</div>
          }
        </aside>
      </div>
    </main>
  `,
})
export class NotificationsPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly router = inject(Router);
  protected readonly mutable = MUTABLE;
  protected readonly dir = (t: string) => dirOf(t);
  protected readonly when = fmtDateTime;
  protected readonly items = signal<Item[] | null>(null);
  protected readonly unread = computed(() => (this.items() ?? []).filter((n) => !n.readAt).length);
  protected readonly prefs = signal<Prefs | null>(null);
  protected readonly saving = signal(false);
  /** E-mail and SMS really leave only once a provider is set; the page says so instead of promising. */
  protected readonly providers = signal<{ emailActive: boolean; smsActive: boolean } | null>(null);

  constructor() {
    void this.load();
    this.api.get<{ emailActive: boolean; smsActive: boolean }>('/api/account/support/info').then((i) => this.providers.set(i), () => undefined);
    this.api.get<Prefs>('/api/account/notifications/preferences').then((p) => this.prefs.set({ ...p, muted: [...p.muted] }),
      (e) => this.toast.error(messageOf(e)));
  }

  private async load(): Promise<void> {
    try {
      this.items.set((await this.api.get<{ items: Item[] }>('/api/account/notifications')).items);
    } catch (e) {
      this.items.set([]);
      this.toast.error(messageOf(e));
    }
  }

  protected async open(n: Item): Promise<void> {
    if (!n.readAt) {
      try {
        await this.api.post(`/api/account/notifications/${n.id}/read`);
        this.items.update((l) => (l ?? []).map((x) => (x.id === n.id ? { ...x, readAt: new Date().toISOString() } : x)));
        window.dispatchEvent(new Event('nr-notifications'));
      } catch {
        // stays unread
      }
    }
    if (n.link) await this.router.navigateByUrl(n.link);
  }

  protected async readAll(): Promise<void> {
    try {
      await this.api.post('/api/account/notifications/read-all');
      await this.load();
      window.dispatchEvent(new Event('nr-notifications'));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected async remove(n: Item): Promise<void> {
    try {
      await this.api.delete(`/api/account/notifications/${n.id}`);
      this.items.update((l) => (l ?? []).filter((x) => x.id !== n.id));
      window.dispatchEvent(new Event('nr-notifications'));
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  protected toggle(p: Prefs, kind: string): void {
    p.muted = p.muted.includes(kind) ? p.muted.filter((k) => k !== kind) : [...p.muted, kind];
  }

  protected async save(): Promise<void> {
    const p = this.prefs();
    if (!p) return;
    this.saving.set(true);
    try {
      const saved = await this.api.put<Prefs>('/api/account/notifications/preferences', { ...p, phone: p.sms ? p.phone : p.phone || null });
      this.prefs.set({ ...saved, muted: [...saved.muted] });
      this.toast.ok('Choix enregistrés.');
    } catch (e) {
      this.toast.error(messageOf(e));
    } finally {
      this.saving.set(false);
    }
  }
}
