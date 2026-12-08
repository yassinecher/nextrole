import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { fmtDay } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm } from '../../core/modal';
import { Toaster } from '../../core/toast';

interface AdminCoupon {
  code: string; percent: number; maxUses: number; uses: number; expiresAt: string; note: string | null;
  active: boolean; usable: boolean; createdAt: string;
}

/** Promo codes: a share off the Pass Coach and coach sessions; at 100 %, nothing goes through Konnect. */
@Component({
  selector: 'nr-admin-coupons',
  imports: [FormsModule, Icon, Confirm],
  template: `
    <main class="main">
      <div class="ph"><div class="hd"><h1 class="d28">Codes promo</h1>
        <p class="b13 c-sec">Une réduction sur le Pass Coach et les séances. À 100 %, l’achat est validé sans passer par Konnect : pratique pour tester.</p></div></div>
      <section class="card" aria-label="Nouveau code">
        <h2 class="h16">Nouveau code</h2>
        <form class="row wrap" style="gap: 12px; align-items: flex-end" (submit)="$event.preventDefault(); create()">
          <label class="field"><span class="lbl">Code (vide : créé pour vous)</span>
            <span class="input"><input [(ngModel)]="code" name="code" maxlength="32" placeholder="TEST-2026" autocomplete="off"></span></label>
          <label class="field"><span class="lbl">Réduction (%)</span>
            <span class="input" style="width: 110px"><input type="number" [(ngModel)]="percent" name="percent" min="1" max="100"></span></label>
          <label class="field"><span class="lbl">Utilisations</span>
            <span class="input" style="width: 110px"><input type="number" [(ngModel)]="maxUses" name="maxUses" min="1" max="10000"></span></label>
          <label class="field"><span class="lbl">Valable (jours)</span>
            <span class="input" style="width: 110px"><input type="number" [(ngModel)]="days" name="days" min="1" max="365"></span></label>
          <label class="field" style="flex: 1; min-width: 180px"><span class="lbl">Note</span>
            <span class="input"><input [(ngModel)]="note" name="note" maxlength="80" placeholder="Tests de la plateforme"></span></label>
          <button class="btn btn-primary" type="submit" [disabled]="busy()"><svg nrIcon="plus"></svg>{{ busy() ? 'Création…' : 'Créer le code' }}</button>
        </form>
        @if (error()) { <div class="callout danger" role="alert">{{ error() }}</div> }
      </section>
      @if (loadError()) {
        <div class="callout danger" role="alert"><span class="grow">Impossible de charger les codes : {{ loadError() }}</span>
          <button class="btn btn-ghost btn-sm" type="button" (click)="load()">Réessayer</button></div>
      } @else if (!list()) {
        <div class="loading sk"><span class="spin"></span>Chargement…</div>
      } @else {
        <div class="tbl-box">
          <table class="tbl">
            <thead><tr><th>Code</th><th>Réduction</th><th>Utilisé</th><th>Jusqu’au</th><th>Note</th><th>État</th><th></th></tr></thead>
            <tbody>
              @for (c of list(); track c.code) {
                <tr>
                  <td><span class="row" style="gap: 4px"><b class="t13">{{ c.code }}</b><button class="ib ib-ghost ib-sm" type="button" [attr.aria-label]="'Copier ' + c.code" (click)="copy(c.code)"><svg nrIcon="copy"></svg></button></span></td>
                  <td>{{ c.percent }} %</td>
                  <td>{{ c.uses }} / {{ c.maxUses }}</td>
                  <td>{{ day(c.expiresAt) }}</td>
                  <td class="c-sec">{{ c.note || '—' }}</td>
                  <td>@if (c.usable) { <span class="badge bd-s"><span class="dot"></span>Actif</span> } @else { <span class="badge bd-n">{{ c.active ? 'Épuisé ou expiré' : 'Désactivé' }}</span> }</td>
                  <td>@if (c.active) { <button class="btn btn-ghost btn-sm" type="button" [disabled]="busy()" (click)="disable(c)">Désactiver</button> }</td>
                </tr>
              } @empty {
                <tr><td colspan="7" class="c-sec">Aucun code pour le moment. Créez le premier avec le formulaire ci-dessus.</td></tr>
              }
            </tbody>
          </table>
        </div>
      }
    </main>
    <nr-confirm [(ask)]="ask" />
  `,
})
export class AdminCoupons {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);

  protected readonly list = signal<AdminCoupon[] | null>(null);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly loadError = signal('');
  protected readonly day = fmtDay;
  protected code = '';
  protected percent = 100;
  protected maxUses = 20;
  protected days = 30;
  protected note = '';

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.loadError.set('');
    try {
      this.list.set(await this.api.get<AdminCoupon[]>('/api/account/admin/coupons'));
    } catch (e) {
      if (!this.list()) this.loadError.set(messageOf(e));
    }
  }

  protected async create(): Promise<void> {
    this.busy.set(true);
    this.error.set('');
    try {
      const c = await this.api.post<AdminCoupon>('/api/account/admin/coupons', {
        code: this.code.trim() || null, percent: Number(this.percent), maxUses: Number(this.maxUses), days: Number(this.days),
        note: this.note.trim() || null,
      });
      this.toast.ok(`Code ${c.code} créé`);
      this.code = '';
      this.note = '';
      await this.load();
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected readonly ask = signal<Ask | null>(null);

  protected disable(c: AdminCoupon): void {
    this.ask.set({
      title: `Désactiver le code ${c.code} ?`,
      text: 'Personne ne pourra plus l’utiliser. Les achats déjà faits avec ce code ne changent pas. Cela ne peut pas être annulé.',
      confirm: 'Désactiver', danger: true,
      run: async () => {
        await this.api.post(`/api/account/admin/coupons/${encodeURIComponent(c.code)}/disable`, {});
        this.toast.ok(`Code ${c.code} désactivé`);
        await this.load();
      },
    });
  }

  protected copy(code: string): void {
    void navigator.clipboard?.writeText(code);
    this.toast.ok('Code copié');
  }
}
