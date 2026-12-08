import { provideHttpClient, withFetch, withXsrfConfiguration } from '@angular/common/http';
import {
  ApplicationConfig,
  Injectable,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
} from '@angular/core';
import { Title } from '@angular/platform-browser';
import {
  Router,
  RouterStateSnapshot,
  TitleStrategy,
  provideRouter,
  withComponentInputBinding,
  withInMemoryScrolling,
  withNavigationErrorHandler,
  withPreloading,
  withRouterConfig,
} from '@angular/router';
import { routes } from './app.routes';
import { Auth } from './core/auth';
import { SpacePreload, reloadOnOldCode, warmUp, watchNewVersion } from './core/loading';

/** « Offres » → « Offres · nextrole ». */
@Injectable()
class PageTitle extends TitleStrategy {
  private readonly title = inject(Title);

  override updateTitle(snapshot: RouterStateSnapshot): void {
    const title = this.buildTitle(snapshot);
    this.title.setTitle(title ? `${title} · nextrole` : 'nextrole · Votre prochain poste');
  }
}

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideRouter(
      routes,
      withComponentInputBinding(),
      withRouterConfig({ paramsInheritanceStrategy: 'always' }),
      withInMemoryScrolling({ anchorScrolling: 'enabled', scrollPositionRestoration: 'enabled' }),
      withPreloading(SpacePreload),
      withNavigationErrorHandler(reloadOnOldCode),
    ),
    // The gateway sets XSRF-TOKEN (GET /api/csrf); Angular sends it back as X-XSRF-TOKEN on POST, PUT, PATCH, DELETE.
    provideHttpClient(withFetch(), withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' })),
    provideAppInitializer(() => {
      warmUp(routes, location.pathname);
      watchNewVersion(inject(Router));
      return inject(Auth).init();
    }),
    { provide: TitleStrategy, useClass: PageTitle },
  ],
};
