import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRouteSnapshot, NavigationEnd, Router } from '@angular/router';
import { filter, map } from 'rxjs';
import { Mino } from '../companion/mino';

/**
 * The page's flag for Mino, in its route data (companion). He is on the whole platform, signed in or not (user,
 * 2026-12-14): accueil (all his wishes), calme (no big scene), perdu (the unknown address), dort (the sign-in pages: he
 * sleeps), and espace for every page of /app, /pro and /admin (all his wishes on their home, no big scene on the work
 * pages). Only the two PDF pages have no flag: no flag, no Mino.
 */
export type CompanionMode = 'accueil' | 'calme' | 'perdu' | 'dort' | 'espace';

/**
 * The one host of Mino, at the root of the app: he stays from page to page. His drawing and engine are in their own file
 * (@defer), loaded once the page is idle, so no page waits for him.
 */
@Component({
  selector: 'nr-companion',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [Mino],
  template: `
    @if (at(); as h) {
      @defer (on idle) {
        <nr-mino [mode]="h.mode" [page]="h.page" />
      }
    }
  `,
})
export class Companion {
  private readonly router = inject(Router);
  protected readonly at = toSignal(
    this.router.events.pipe(
      filter((e) => e instanceof NavigationEnd),
      map(() => this.read()),
    ),
    { initialValue: null },
  );

  /** The page's own flag, or the one of its space (the router hands a parent's data down to its pages). */
  private read(): { mode: CompanionMode; page: string } | null {
    let s: ActivatedRouteSnapshot = this.router.routerState.snapshot.root;
    while (s.firstChild) s = s.firstChild;
    const mode = s.data['companion'] as CompanionMode | undefined;
    return mode ? { mode, page: this.router.url.split(/[?#]/)[0] || '/' } : null;
  }
}
