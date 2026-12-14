import { Injectable, inject, signal } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { Api } from './api';

export type Role = 'candidate' | 'coach' | 'admin';

export interface Me {
  id: string;
  email: string;
  displayName: string;
  role: Role;
  locale: string;
  /** False for an account made with Google, GitHub or Microsoft. */
  hasPassword?: boolean;
}

/** Who is signed in. The session itself is an HttpOnly cookie the page never sees. */
@Injectable({ providedIn: 'root' })
export class Auth {
  private readonly api = inject(Api);
  readonly user = signal<Me | null>(null);

  /** At start: the CSRF cookie and the current user (none when signed out or offline), at the same time. */
  async init(): Promise<void> {
    // The gateway is down: the pages say so when they call it.
    await Promise.all([this.api.get('/api/csrf').catch(() => undefined), this.refresh()]);
  }

  async refresh(): Promise<void> {
    try {
      this.user.set(await this.api.get<Me>('/api/account/me'));
    } catch {
      this.user.set(null);
    }
  }

  /** @param code the one sent by e-mail; without it, an address that is not confirmed answers `email_not_verified`. */
  async login(email: string, password: string, code?: string): Promise<Me> {
    const me = await this.api.post<Me>('/api/account/auth/login', code ? { email, password, code } : { email, password });
    this.user.set(me);
    return me;
  }

  /** Null: a code just left by e-mail, and signing in with it opens the account. */
  async register(displayName: string, email: string, password: string): Promise<Me | null> {
    const answer = await this.api.post<Me | { next: 'code' }>('/api/account/auth/register', { displayName, email, password });
    if ('next' in answer) return null;
    this.user.set(answer);
    return answer;
  }

  /** Sends a code to choose a new password. The answer never says whether the account exists. */
  async forgot(email: string): Promise<void> {
    await this.api.post('/api/account/auth/password/forgot', { email });
  }

  async reset(email: string, code: string, password: string): Promise<Me> {
    const me = await this.api.post<Me>('/api/account/auth/password/reset', { email, code, password });
    this.user.set(me);
    return me;
  }

  async logout(): Promise<void> {
    try {
      await this.api.post('/api/account/auth/logout');
    } finally {
      this.user.set(null);
    }
  }

  /** Where a role lands after signing in. */
  home(role: Role): string {
    return role === 'admin' ? '/admin' : role === 'coach' ? '/pro' : '/app';
  }
}

/** Pages behind a sign-in: back to the login page, then here. */
export const signedIn: CanActivateFn = (_route, state) => {
  const auth = inject(Auth);
  return auth.user() ? true : inject(Router).createUrlTree(['/connexion'], { queryParams: { suite: state.url } });
};

/** Pages for some roles only; others go to their own space. */
export function hasRole(...roles: Role[]): CanActivateFn {
  return (_route, state) => {
    const auth = inject(Auth);
    const router = inject(Router);
    const user = auth.user();
    if (!user) return router.createUrlTree(['/connexion'], { queryParams: { suite: state.url } });
    return roles.includes(user.role) ? true : router.createUrlTree([auth.home(user.role)]);
  };
}

/**
 * Public pages (home, login, register, about…): once signed in, only the signed-in layout shows,
 * so the signed-in go to their own space. The user is known before the first navigation
 * (`Auth.init` runs at start), so the public page never flashes.
 */
export const signedOut: CanActivateFn = publicPage();

/** A public page some signed-in roles still need (`devenir-coach`: a candidate applies there). */
export function publicPage(...stillFor: Role[]): CanActivateFn {
  return () => {
    const auth = inject(Auth);
    const user = auth.user();
    if (!user || stillFor.includes(user.role)) return true;
    return inject(Router).createUrlTree([auth.home(user.role)]);
  };
}
