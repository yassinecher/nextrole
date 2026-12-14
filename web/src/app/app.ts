import { Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, NavigationError, Router, RouterOutlet } from '@angular/router';
import { filter, map, take } from 'rxjs';
import { Companion } from './core/companion';
import { Toasts } from './core/toast';
import { Visits } from './core/visits';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, Toasts, Companion],
  template: `
    @if (!ready()) { <div class="boot" role="status"><b>nextrole</b><span class="spin"></span><span class="sr-only">Chargement…</span></div> }
    <router-outlet /><nr-toasts /><nr-companion />
  `,
})
export class App {
  constructor() {
    inject(Visits).start(inject(Router));
  }

  /** The first page is there: the start screen (the same as in index.html) goes away. */
  protected readonly ready = toSignal(
    inject(Router).events.pipe(filter((e) => e instanceof NavigationEnd || e instanceof NavigationError), map(() => true), take(1)),
    { initialValue: false },
  );
}
