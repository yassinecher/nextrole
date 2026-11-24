import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, firstValueFrom } from 'rxjs';

/** An error the API sent back: a stable code for the app, a short French message for people. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly fields: Record<string, string> = {},
  ) {
    super(message);
  }
}

export type Params = Record<string, string | number | boolean | null | undefined>;

/**
 * Every call goes to the gateway on the same origin (/api/...). The session cookie is HttpOnly and
 * never read here; Angular copies the XSRF-TOKEN cookie into the X-XSRF-TOKEN header itself.
 */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  get<T>(url: string, params?: Params): Promise<T> {
    return this.run(this.http.get<T>(url, { params: query(params) }));
  }

  post<T>(url: string, body: unknown = {}): Promise<T> {
    return this.run(this.http.post<T>(url, body));
  }

  put<T>(url: string, body: unknown = {}): Promise<T> {
    return this.run(this.http.put<T>(url, body));
  }

  patch<T>(url: string, body: unknown = {}): Promise<T> {
    return this.run(this.http.patch<T>(url, body));
  }

  delete<T>(url: string): Promise<T> {
    return this.run(this.http.delete<T>(url));
  }

  private async run<T>(request: Observable<T>): Promise<T> {
    try {
      return await firstValueFrom(request);
    } catch (e) {
      throw toApiError(e);
    }
  }
}

export function toApiError(e: unknown): ApiError {
  if (e instanceof ApiError) return e;
  if (e instanceof HttpErrorResponse) {
    const body = e.error && typeof e.error === 'object' ? (e.error as Record<string, unknown>) : {};
    const message =
      typeof body['message'] === 'string'
        ? body['message']
        : e.status === 0
          ? 'Pas de connexion au serveur. Réessayez dans un instant.'
          : 'Une erreur est survenue. Réessayez.';
    const fields = body['fields'] && typeof body['fields'] === 'object' ? (body['fields'] as Record<string, string>) : {};
    return new ApiError(e.status, typeof body['error'] === 'string' ? body['error'] : `http_${e.status}`, message, fields);
  }
  return new ApiError(0, 'unknown', 'Une erreur est survenue. Réessayez.');
}

/** The message to show for any error. */
export function messageOf(e: unknown): string {
  return toApiError(e).message;
}

function query(params?: Params): HttpParams | undefined {
  if (!params) return undefined;
  let out = new HttpParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== null && value !== undefined && value !== '') out = out.set(key, String(value));
  }
  return out;
}
