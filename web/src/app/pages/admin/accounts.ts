import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Api, messageOf } from '../../core/api';
import { Auth, Role } from '../../core/auth';
import { fmtDay, fmtDayShort, fmtTime, initials, plural } from '../../core/format';
import { Icon } from '../../core/icons';
import { Ask, Confirm, Modal } from '../../core/modal';
import { Toaster } from '../../core/toast';

interface Account {
  id: string; email: string; displayName: string; role: Role; status: 'active' | 'disabled';
  createdAt: string; lastLoginAt: string | null;
}
interface AccountPage { items: Account[]; page: number; size: number; total: number; byRole: Record<Role, number> }

const ROLE_LABEL: Record<Role, string> = { candidate: 'Candidat', coach: 'Coach', admin: 'Admin' };

/** S20: find an account, change its role, disable or enable it. Admin only. */
@Component({
  selector: 'nr-admin-accounts',
  imports: [FormsModule, Icon, Modal, Confirm],
  template: `
    <main class="main">
      <div class="ph">
        <div class="hd"><h1 class="d28">Comptes</h1>
          <p class="b13 c-sec">Changer le rôle ou le statut d’un compte le déconnecte : sa prochaine connexion prend les nouveaux droits.</p></div>
      </div>

      <form class="card" aria-label="Chercher un compte" (ngSubmit)="search()">
        <div class="row">
          <label class="field grow"><span class="lbl">Nom ou e-mail</span>
            <span class="input"><svg nrIcon="search"></svg><input type="search" name="q" maxlength="100" [(ngModel)]="q" placeholder="Par exemple : Mansour"></span></label>
          <label class="field"><span class="lbl">Rôle</span>
            <span class="sel"><select name="role" [(ngModel)]="role" (change)="search()">
              <option value="all">Tous</option><option value="candidate">Candidat</option><option value="coach">Coach</option><option value="admin">Admin</option>
            </select><svg nrIcon="chevron-down"></svg></span></label>
          <button class="btn btn-secondary" type="submit" style="align-self: flex-end">Chercher</button>
        </div>
      </form>

      <section class="card" aria-label="Comptes">
        @if (error()) {
          <div class="callout danger" role="alert">{{ error() }}</div>
        } @else if (!page()) {
          <div class="loading" aria-live="polite"><span class="spin"></span>Chargement…</div>
        } @else {
          @let p = page()!;
          <div class="card-h"><h2 class="h16">{{ plural(p.total, 'compte', 'comptes') }}</h2><span class="c11 c-sec">{{ counts() }}</span></div>
          @if (items().length) {
            <div class="tbl-box">
              <table class="tbl compact">
                <thead><tr><th scope="col">Compte</th><th scope="col">Rôle</th><th scope="col">État</th><th scope="col">Créé le</th><th scope="col">Dernière connexion</th><th scope="col"><span class="sr-only">Actions</span></th></tr></thead>
                <tbody>
                  @for (a of items(); track a.id) {
                    <tr>
                      <td><span class="row"><span class="av">{{ initials(a.displayName) }}</span><span class="col" style="gap: 0"><b class="t13">{{ a.displayName }}</b><span class="c11 c-sec">{{ a.email }}</span></span></span></td>
                      <td>{{ roleLabel[a.role] }}</td>
                      <td>
                        @if (a.status === 'active') { <span class="badge bd-s"><span class="dot"></span>Actif</span> }
                        @else { <span class="badge bd-d"><span class="dot"></span>Désactivé</span> }
                      </td>
                      <td>{{ day(a.createdAt) }}</td>
                      <td>{{ a.lastLoginAt ? dayShort(a.lastLoginAt) + ' · ' + time(a.lastLoginAt) : '—' }}</td>
                      <td>
                        @if (a.id === me()) {
                          <span class="c11 c-sec">Votre compte</span>
                        } @else {
                          <span class="row">
                            <button class="btn btn-secondary btn-sm" type="button" (click)="edit(a)">Modifier</button>
                            @if (a.status === 'active') {
                              <button class="btn btn-danger btn-sm" type="button" (click)="disable(a)">Désactiver</button>
                            } @else {
                              <button class="btn btn-secondary btn-sm" type="button" (click)="enable(a)">Réactiver</button>
                            }
                          </span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            @if (items().length < p.total) {
              <button class="btn btn-secondary" type="button" [disabled]="loading()" (click)="more()">Voir plus</button>
            }
          } @else {
            <p class="b13 c-sec">Aucun compte ne correspond.</p>
          }
          <p class="c11 c-sec">Désactiver un compte le déconnecte tout de suite ; une confirmation est demandée avant. Votre propre compte ne se modifie pas ici.</p>
        }
      </section>
    </main>

    @if (editing(); as e) {
      <nr-modal [title]="'Modifier ' + e.account.displayName" [width]="460" (closed)="editing.set(null)">
        <form class="col" (ngSubmit)="save(e.account, e.role)">
          <p class="b13 c-sec">{{ e.account.email }}</p>
          <label class="field"><span class="lbl">Rôle</span>
            <span class="sel"><select name="role" [(ngModel)]="e.role">
              <option value="candidate">Candidat</option><option value="coach">Coach</option><option value="admin">Admin</option>
            </select><svg nrIcon="chevron-down"></svg></span>
            <span class="hint">Un coach garde son espace candidat. Un admin voit tous les comptes et le journal.</span></label>
          @if (formError()) { <p class="callout danger" role="alert">{{ formError() }}</p> }
          <div class="row" style="justify-content: flex-end">
            <button class="btn btn-ghost" type="button" (click)="editing.set(null)">Annuler</button>
            <button class="btn btn-primary" type="submit" [disabled]="busy() || e.role === e.account.role">Enregistrer</button>
          </div>
        </form>
      </nr-modal>
    }

    <nr-confirm [(ask)]="ask" />
  `,
})
export class AdminAccounts {
  private readonly api = inject(Api);
  private readonly toast = inject(Toaster);
  private readonly auth = inject(Auth);

  protected q = '';
  protected role = 'all';
  protected readonly page = signal<AccountPage | null>(null);
  protected readonly items = signal<Account[]>([]);
  protected readonly error = signal('');
  protected readonly loading = signal(false);
  protected readonly busy = signal(false);
  protected readonly formError = signal('');
  protected readonly editing = signal<{ account: Account; role: Role } | null>(null);
  protected readonly ask = signal<Ask | null>(null);

  protected readonly me = computed(() => this.auth.user()?.id);
  protected readonly counts = computed(() => {
    const by = this.page()?.byRole;
    if (!by) return '';
    return [plural(by.candidate ?? 0, 'candidat', 'candidats'), plural(by.coach ?? 0, 'coach', 'coachs'), plural(by.admin ?? 0, 'admin', 'admins')].join(' · ');
  });
  protected readonly roleLabel = ROLE_LABEL;
  protected readonly initials = initials;
  protected readonly plural = plural;
  protected readonly day = fmtDay;
  protected readonly dayShort = fmtDayShort;
  protected readonly time = fmtTime;

  constructor() {
    void this.search();
  }

  protected async search(): Promise<void> {
    await this.fetch(0, false);
  }

  protected async more(): Promise<void> {
    await this.fetch((this.page()?.page ?? 0) + 1, true);
  }

  private async fetch(page: number, append: boolean): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      const result = await this.api.get<AccountPage>('/api/account/admin/users', { q: this.q.trim() || null, role: this.role, page, size: 50 });
      this.page.set(result);
      this.items.set(append ? [...this.items(), ...result.items] : result.items);
    } catch (e) {
      this.error.set(messageOf(e));
    } finally {
      this.loading.set(false);
    }
  }

  protected edit(a: Account): void {
    this.formError.set('');
    this.editing.set({ account: a, role: a.role });
  }

  protected async save(a: Account, role: Role): Promise<void> {
    this.busy.set(true);
    this.formError.set('');
    try {
      const updated = await this.api.patch<Account>(`/api/account/admin/users/${a.id}`, { role });
      this.replace(updated);
      this.editing.set(null);
      this.toast.ok(`${a.displayName} est maintenant ${ROLE_LABEL[role].toLowerCase()}. Son compte a été déconnecté.`);
    } catch (e) {
      this.formError.set(messageOf(e));
    } finally {
      this.busy.set(false);
    }
  }

  protected disable(a: Account): void {
    this.ask.set({
      title: `Désactiver le compte de ${a.displayName} ?`,
      text: 'Le compte est déconnecté tout de suite et ne peut plus se connecter. Ses données restent ; vous pourrez le réactiver.',
      confirm: 'Désactiver', danger: true,
      run: async () => {
        this.replace(await this.api.patch<Account>(`/api/account/admin/users/${a.id}`, { status: 'disabled' }));
        this.toast.ok('Compte désactivé.');
      },
    });
  }

  protected async enable(a: Account): Promise<void> {
    try {
      this.replace(await this.api.patch<Account>(`/api/account/admin/users/${a.id}`, { status: 'active' }));
      this.toast.ok('Compte réactivé.');
    } catch (e) {
      this.toast.error(messageOf(e));
    }
  }

  private replace(updated: Account): void {
    this.items.update((list) => list.map((x) => (x.id === updated.id ? updated : x)));
  }
}
