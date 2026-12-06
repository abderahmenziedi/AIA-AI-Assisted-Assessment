import { Injectable, signal } from '@angular/core';

/**
 * In-memory access-token store.
 *
 * Deliberately NOT persisted to localStorage/sessionStorage: the access
 * token is short-lived and a page reload restores the session through the
 * HttpOnly refresh cookie instead. This keeps the token out of reach of
 * XSS-driven storage scraping.
 */
@Injectable({ providedIn: 'root' })
export class TokenStore {
  private readonly token = signal<string | null>(null);

  /** The current access token, or null when unauthenticated. */
  readonly accessToken = this.token.asReadonly();

  set(token: string): void {
    this.token.set(token);
  }

  clear(): void {
    this.token.set(null);
  }
}
