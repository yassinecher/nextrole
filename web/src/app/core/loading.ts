import { Injectable, inject } from '@angular/core';
import { NavigationError, NavigationStart, PreloadingStrategy, Route, Router } from '@angular/router';
import { EMPTY, Observable, catchError, of, switchMap, timer } from 'rxjs';
import { Auth } from './auth';

/** « cv/:id » and « cv/42 » → true. */
function same(pattern: string, parts: string[]): boolean {
  const p = pattern.split('/').filter(Boolean);
  return p.length === parts.length && p.every((x, i) => x.startsWith(':') || x === parts[i]);
}

/** Downloads the code of the page in the address while the session is being checked, not after. */
export function warmUp(routes: Route[], path: string): void {
  const parts = path.split('/').filter(Boolean);
  const space = routes.find((r) => r.children && r.path === parts[0]);
  const pages = space?.children ?? routes.filter((r) => !r.children);
  const page = pages.find((r) => same(r.path ?? '', space ? parts.slice(1) : parts));
  for (const r of [space, page]) void Promise.resolve<unknown>(r?.loadComponent?.()).catch(() => undefined);
}

/**
 * Once a page shows, downloads the others of the same space in the background, one after the other:
 * opening them is then instant. Never with « économie de données » or on a 2G connection.
 */
@Injectable({ providedIn: 'root' })
export class SpacePreload implements PreloadingStrategy {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);

  preload(route: Route, load: () => Observable<unknown>): Observable<unknown> {
    const role = this.auth.user()?.role;
    const pages = role ? this.router.config.find((r) => '/' + r.path === this.auth.home(role))?.children : undefined;
    const i = pages?.indexOf(route) ?? -1;
    const net = (navigator as { connection?: { saveData?: boolean; effectiveType?: string } }).connection;
    if (i < 0 || net?.saveData || /2g/.test(net?.effectiveType ?? '')) return EMPTY;
    return timer(2000 + i * 150).pipe(switchMap(() => load()), catchError(() => of(null)));
  }
}

/**
 * After a deploy, a tab left open asks for code that no longer exists, and its links did nothing.
 * The page asked for is then loaded again from the server, at most once every 10 seconds.
 */
export function reloadOnOldCode(e: NavigationError): void {
  const message = String((e.error as Error | undefined)?.message ?? e.error);
  if (!/dynamically imported module|importing a module script failed/i.test(message)) return;
  try {
    if (Date.now() - Number(sessionStorage.getItem('nr-reload') ?? 0) < 10_000) return;
    sessionStorage.setItem('nr-reload', String(Date.now()));
  } catch {
    return; // no storage: no way to tell a loop from a first try
  }
  location.assign(e.url);
}

/** The name of the app's main script in a page (« main-AB12CD.js »); null in development. */
function mainScript(html: string): string | null {
  return /<script[^>]+src="([^"]*main-[^"]+\.js)"/.exec(html)?.[1] ?? null;
}

/**
 * A deploy shows at once: when the tab comes back to the front, or at a click on a link (at most every 30 s), the
 * page asks the server which version is live. When it changed, the next page opened is loaded in full from the
 * server, so the candidate sees the new version without having to refresh. Data is never kept: the API answers
 * « no-store » and every page asks for it again when it opens.
 */
export function watchNewVersion(router: Router): void {
  const mine = mainScript(document.documentElement.outerHTML);
  if (!mine) return;
  let stale = false;
  let last = 0;
  const check = async () => {
    if (stale || Date.now() - last < 30_000) return;
    last = Date.now();
    try {
      const res = await fetch('/index.html', { cache: 'no-store', credentials: 'same-origin' });
      const live = res.ok ? mainScript(await res.text()) : null;
      if (live && live !== mine) stale = true;
    } catch {
      // Offline: try again later.
    }
  };
  addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') void check(); });
  addEventListener('focus', () => void check());
  router.events.subscribe((e) => {
    if (!(e instanceof NavigationStart)) return;
    if (stale) location.assign(e.url);
    else void check();
  });
}
