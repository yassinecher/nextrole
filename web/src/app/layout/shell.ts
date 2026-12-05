import { Component, DestroyRef, ElementRef, afterNextRender, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { Api } from '../core/api';
import { Auth, Role } from '../core/auth';
import { Icon, IconName } from '../core/icons';
import { initials, plural } from '../core/format';

interface NavItem {
  label: string;
  link: string;
  icon: IconName;
  exact?: boolean;
  /** Other pages of the same section: the item stays active there too. */
  also?: string[];
}

interface Space {
  id: 'candidate' | 'coach' | 'admin';
  label: string;
  home: string;
  main: NavItem[];
  account: NavItem[];
}

const SPACES: Record<Space['id'], Space> = {
  candidate: {
    id: 'candidate',
    label: 'Espace candidat',
    home: '/app',
    main: [
      { label: 'Accueil', link: '/app', icon: 'home', exact: true },
      { label: 'Offres', link: '/app/offres', icon: 'search' },
      { label: 'Candidatures', link: '/app/candidatures', icon: 'briefcase' },
      { label: 'Profil et CV', link: '/app/profil', icon: 'user', also: ['/app/mes-cv', '/app/cv', '/app/premiers-pas', '/app/entretien-de-depart'] },
      { label: 'Progresser', link: '/app/progresser', icon: 'trend' },
      { label: 'Entraînement', link: '/app/entrainement', icon: 'mic', also: ['/app/pass'] },
      { label: 'Coachs', link: '/app/coachs', icon: 'users', also: ['/app/reservations'] },
      { label: 'Messages', link: '/app/messages', icon: 'message' },
    ],
    account: [{ label: 'Paramètres', link: '/app/parametres', icon: 'sliders' }],
  },
  coach: {
    id: 'coach',
    label: 'Espace coach',
    home: '/pro',
    main: [
      { label: 'Tableau de bord', link: '/pro', icon: 'home', exact: true },
      { label: 'Agenda', link: '/pro/agenda', icon: 'calendar', also: ['/pro/seances'] },
      { label: 'Clients', link: '/pro/clients', icon: 'users' },
      { label: 'Messages', link: '/pro/messages', icon: 'message' },
      { label: 'Programmes', link: '/pro/programmes', icon: 'kanban' },
      { label: 'Exercices', link: '/pro/exercices', icon: 'book' },
    ],
    account: [
      { label: 'Revenus', link: '/pro/revenus', icon: 'wallet' },
      { label: 'Avis', link: '/pro/avis', icon: 'star' },
      { label: 'Mon profil public', link: '/pro/profil', icon: 'eye' },
      { label: 'Paramètres', link: '/pro/parametres', icon: 'sliders' },
    ],
  },
  admin: {
    id: 'admin',
    label: 'Administration',
    home: '/admin',
    main: [
      { label: 'Vue d’ensemble', link: '/admin', icon: 'grid', exact: true },
      { label: 'IA', link: '/admin/ia', icon: 'sparkle' },
      { label: 'Recherche', link: '/admin/recherche', icon: 'search' },
      { label: 'Comptes', link: '/admin/comptes', icon: 'accounts' },
      { label: 'Coachs', link: '/admin/coachs', icon: 'user-check' },
      { label: 'Codes promo', link: '/admin/codes', icon: 'card' },
      { label: 'Journal', link: '/admin/journal', icon: 'list' },
    ],
    account: [{ label: 'Paramètres', link: '/admin/parametres', icon: 'sliders' }],
  },
};

/** Which other spaces a role may open from the top bar. */
const OTHER_SPACES: Record<Role, Space['id'][]> = {
  candidate: [],
  coach: [],
  admin: [],
};

/** The frame of the three signed-in spaces: menu on the left, top bar, then the page. */
@Component({
  selector: 'nr-shell',
  imports: [RouterOutlet, RouterLink, Icon],
  template: `
    <div class="ds app" [class.menu-open]="menuOpen()">
      <div class="mbar">
        <a class="brand" [routerLink]="space().home">nextrole<svg nrIcon="arrow-up-right"></svg></a>
        <div class="row" style="gap: 6px">
          <a class="umenu" [routerLink]="space().home + (space().home.endsWith('/') ? '' : '/') + 'parametres'" aria-label="Paramètres du compte"><span class="av">{{ userInitials() }}</span></a>
          <button class="ib ib-ghost mburger" type="button" aria-label="Ouvrir le menu" [attr.aria-expanded]="menuOpen()" (click)="menuOpen.set(true)"><svg nrIcon="menu"></svg>
            @if (unread()) { <i class="dot" [attr.aria-label]="plural(unread(), 'message non lu', 'messages non lus')"></i> }</button>
        </div>
      </div>
      @if (menuOpen()) { <div class="mscrim" aria-hidden="true" (click)="menuOpen.set(false)"></div> }
      <aside class="side" aria-label="Menu">
        <button class="ib mclose" type="button" aria-label="Fermer le menu" (click)="menuOpen.set(false)"><svg nrIcon="x"></svg></button>
        <div style="display: flex; flex-direction: column; gap: var(--menu-gap, 28px)">
          <div style="display: flex; flex-direction: column; gap: 8px">
            <a class="brand" [routerLink]="space().home">nextrole<svg nrIcon="arrow-up-right"></svg></a>
            <span class="ov c-onbf">Votre prochain poste</span>
          </div>
          <span class="wsw">{{ space().label }}</span>
          <nav class="nav" aria-label="Navigation principale">
            @for (item of space().main; track item.link) {
              <a [routerLink]="item.link" [class.is-active]="active(item)" [attr.aria-current]="active(item) ? 'page' : null"><svg [nrIcon]="item.icon"></svg>{{ item.label }}
                @if (item.icon === 'message' && unread()) { <span class="badge bd-a" style="margin-left: auto" [attr.aria-label]="plural(unread(), 'message non lu', 'messages non lus')">{{ unread() }}</span> }</a>
            }
          </nav>
        </div>
        <div style="display: flex; flex-direction: column; gap: 12px">
          @if (space().account.length) {
            <nav class="nav" aria-label="Compte">
              @for (item of space().account; track item.link) {
                <a [routerLink]="item.link" [class.is-active]="active(item)" [attr.aria-current]="active(item) ? 'page' : null"><svg [nrIcon]="item.icon"></svg>{{ item.label }}</a>
              }
              <button class="mout" type="button" (click)="logout()"><svg nrIcon="logout"></svg>Déconnexion</button>
            </nav>
          }
          @switch (space().id) {
            @case ('candidate') {
              <div class="promo"><span class="badge bd-a">Pass Coach</span>
                <p class="p12 c-onbm">Entraînement illimité pendant 7, 30 ou 90 jours.</p>
                <a class="c11s" routerLink="/app/pass" style="color: #d7f968">Voir les pass</a></div>
            }
            @case ('coach') {
              <div class="promo"><span class="badge bd-a">Votre profil</span>
                <p class="p12 c-onbm">Les candidats voient votre profil public une fois validé.</p>
                <a class="c11s" routerLink="/pro/profil" style="color: #d7f968">Voir mon profil</a></div>
            }
            @case ('admin') {
              <div class="promo"><span class="ov c-onbs">Confidentialité</span>
                <p class="p12 c-onbm">L’administration ne voit ni les CV, ni les réponses, ni les messages.</p></div>
            }
          }
        </div>
      </aside>
      <div class="ws">
        <header class="topbar">
          <div class="crumb"><span>{{ space().label }}</span><svg nrIcon="chevron-right" class="ic-12"></svg><b>{{ crumb() }}</b></div>
          <div class="row" style="gap: 16px">
            @for (other of others(); track other.id) {
              <a class="tnote hide-m" [routerLink]="other.home"><svg nrIcon="arrow-right" class="ic-14"></svg>{{ other.label }}</a>
            }
            @if (others().length) {
              <span class="vsep hide-m" aria-hidden="true"></span>
            }
            <a class="umenu" [routerLink]="space().home + (space().home.endsWith('/') ? '' : '/') + 'parametres'"><span class="av">{{ userInitials() }}</span><span class="hide-m">{{ auth.user()?.displayName }}</span></a>
            <button class="btn btn-ghost btn-sm" type="button" (click)="logout()" aria-label="Déconnexion"><svg nrIcon="logout" class="ic-14"></svg><span class="hide-m">Déconnexion</span></button>
          </div>
        </header>
        <router-outlet />
      </div>
    </div>
  `,
})
export class Shell {
  protected readonly plural = plural;
  protected readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly space = computed(() => SPACES[(this.route.snapshot.data['space'] as Space['id']) ?? 'candidate']);
  protected readonly others = computed(() => {
    const role = this.auth.user()?.role ?? 'candidate';
    return OTHER_SPACES[role].filter((id) => id !== this.space().id).map((id) => SPACES[id]);
  });
  protected readonly userInitials = computed(() => initials(this.auth.user()?.displayName));
  /** Unread messages, for the menu: every 15 seconds while the tab is visible. */
  protected readonly unread = signal(0);
  /** The menu as a drawer, on phones. Closes on every navigation. */
  protected readonly menuOpen = signal(false);
  private readonly api = inject(Api);

  /** The current path, without query or fragment. */
  private readonly path = toSignal(
    this.router.events.pipe(filter((e) => e instanceof NavigationEnd), map(() => this.router.url.split(/[?#]/)[0])),
    { initialValue: this.router.url.split(/[?#]/)[0] },
  );

  /** One menu item is active per section, on its own page and on the pages under it. */
  protected active(item: NavItem): boolean {
    const p = this.path();
    const under = (base: string) => p === base || p.startsWith(base + '/');
    if (item.exact) return p === item.link;
    return under(item.link) || (item.also ?? []).some(under);
  }

  constructor() {
    this.router.events.pipe(filter((e) => e instanceof NavigationEnd), takeUntilDestroyed()).subscribe(() => this.menuOpen.set(false));
    labelTables(inject(ElementRef).nativeElement as HTMLElement);
    const base = this.space().id === 'coach' ? '/api/coach/pro/messages' : this.space().id === 'candidate' ? '/api/coach/messages' : null;
    if (!base) return;
    const count = async () => {
      if (document.hidden) return;
      try {
        const list = await this.api.get<{ unread: number }[]>(base);
        this.unread.set(list.reduce((n, t) => n + (t.unread ?? 0), 0));
      } catch {
        // the count waits for the next try
      }
    };
    void count();
    const timer = setInterval(count, 15000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }
  protected readonly crumb = toSignal(
    this.router.events.pipe(
      filter((e) => e instanceof NavigationEnd),
      map(() => deepestTitle(this.router)),
    ),
    { initialValue: deepestTitle(this.router) },
  );

  protected async logout(): Promise<void> {
    await this.auth.logout();
    await this.router.navigateByUrl('/connexion');
  }
}

function deepestTitle(router: Router): string {
  let route = router.routerState.snapshot.root;
  let title = '';
  while (route) {
    if (route.title) title = route.title;
    route = route.firstChild!;
  }
  return title;
}

/**
 * On phones a .tbl turns into one card per row (styles.css). Each cell shows the title of its column,
 * taken from the table head: every table of every page gets it, without a change in the page.
 */
function labelTables(host: HTMLElement): void {
  let queued = false;
  const run = () => {
    queued = false;
    for (const table of Array.from(host.querySelectorAll<HTMLTableElement>('table.tbl'))) {
      const heads = Array.from(table.tHead?.rows[0]?.cells ?? []).flatMap((th) => Array(th.colSpan || 1).fill(th.textContent?.trim() ?? ''));
      for (const body of Array.from(table.tBodies)) {
        for (const row of Array.from(body.rows)) {
          let n = 0;
          for (const cell of Array.from(row.cells)) {
            const label = cell.colSpan > 1 ? '' : heads[n] ?? '';
            if (cell.getAttribute('data-label') !== label) cell.setAttribute('data-label', label);
            n += cell.colSpan || 1;
          }
        }
      }
    }
  };
  const observer = new MutationObserver(() => {
    if (!queued) {
      queued = true;
      requestAnimationFrame(run);
    }
  });
  afterNextRender(() => {
    observer.observe(host, { childList: true, subtree: true, characterData: true });
    run();
  });
  inject(DestroyRef).onDestroy(() => observer.disconnect());
}
