import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { filter } from 'rxjs';

/**
 * §8 C. Each page seen is told to account (path without the query, referrer host). Every visit is counted (user
 * decision 2026-12-07: no banner): a signed-in person by account, a visitor without an account by a hash the server
 * makes each day. Nothing is kept in the browser; the ids of the former consent banner are removed.
 */
@Injectable({ providedIn: 'root' })
export class Visits {
  private readonly http = inject(HttpClient);
  private started = false;

  start(router: Router): void {
    if (this.started || typeof window === 'undefined') return;
    this.started = true;
    try {
      localStorage.removeItem('nr_consent');
      localStorage.removeItem('nr_vid');
    } catch { /* private mode */ }
    router.events.pipe(filter((e): e is NavigationEnd => e instanceof NavigationEnd)).subscribe((e) => this.seen(e.urlAfterRedirects));
  }

  private lastRef = document.referrer;

  private seen(url: string): void {
    const path = url.split(/[?#]/)[0] || '/';
    let ref: string | undefined;
    try {
      ref = this.lastRef && new URL(this.lastRef).host !== location.host ? this.lastRef : undefined;
    } catch { ref = undefined; }
    this.lastRef = '';
    const body = { path, ref, wd: navigator.webdriver === true };
    this.http.post('/api/account/analytics/hit', body).subscribe({ error: () => undefined });
  }
}
