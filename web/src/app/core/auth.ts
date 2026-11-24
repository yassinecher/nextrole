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

  /** At start: the CSRF cookie, then the current user (none when signed out or offline). */
  async init(): Promise<void> {
    try {
      await this.api.get('/api/csrf');
    } catch {
      // The gateway is down: the pages say so when they call it.
    }
    await this.refresh();
  }

  async refresh(): Promise<void> {
    try {
      this.user.set(await this.api.get<Me>('/api/account/me'));
    } catch {
      this.user.set(null);
    }
  }

  async login(email: string, password: string): Promise<Me> {
    const me = await this.api.post<Me>('/api/account/auth/login', { email, password });
    this.user.set(me);
    return me;
  }

  async register(displayName: string, email: string, password: string): Promise<Me> {
    const me = await this.api.post<Me>('/api/account/auth/register', { displayName, email, password });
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

/** Public pages for people signed out (login, register): the signed-in go to their space. */
export const signedOut: CanActivateFn = () => {
  const auth = inject(Auth);
  const user = auth.user();
  return user ? inject(Router).createUrlTree([auth.home(user.role)]) : true;
};
