import { Directive, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { Api, ApiError, messageOf } from '../../core/api';
import { Toaster } from '../../core/toast';
import { Detail } from './model';

/** One application, loaded from the route's :id (S06, S51, S33, S32). */
@Directive()
export abstract class ApplicationBase {
  protected readonly api = inject(Api);
  protected readonly toast = inject(Toaster);
  protected readonly id = inject(ActivatedRoute).snapshot.paramMap.get('id') ?? '';
  protected readonly app = signal<Detail | null>(null);
  protected readonly error = signal('');
  protected readonly missing = signal(false);
  protected readonly busy = signal('');

  constructor() {
    void this.load();
  }

  protected async load(): Promise<void> {
    try {
      this.set(await this.api.get<Detail>(this.url()));
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) this.missing.set(true);
      else this.error.set(messageOf(e));
    }
  }

  protected set(d: Detail): void {
    this.app.set(d);
    this.error.set('');
    this.loaded(d);
  }

  /** Runs a call that answers the application, with a busy flag named {@code what}. */
  protected async run(what: string, call: () => Promise<Detail>, ok?: string): Promise<boolean> {
    this.busy.set(what);
    try {
      const d = await call();
      this.set(d);
      if (d.aiError) this.toast.error(d.aiError);
      else if (ok) this.toast.ok(ok);
      return true;
    } catch (e) {
      this.toast.error(messageOf(e));
      return false;
    } finally {
      this.busy.set('');
    }
  }

  protected where(...parts: (string | null | undefined)[]): string {
    return parts.filter(Boolean).join(' · ');
  }

  protected url(path = ''): string {
    return `/api/career/applications/${this.id}${path}`;
  }

  protected loaded(_d: Detail): void {
    // a page fills its form here
  }
}
