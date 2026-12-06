import { HttpClient } from '@angular/common/http';
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AuthResponse, AuthStatus, CurrentUser, SsoProvider } from './auth.models';
import { TokenStore } from './token-store';

/**
 * Authentication state and flows (architecture doc §8, phase P1).
 *
 * State is exposed as signals. The access token lives only in memory
 * ({@link TokenStore}); session continuity across reloads comes from the
 * HttpOnly refresh cookie, replayed by {@link restoreSession} at startup.
 *
 * Auth endpoints are called with `withCredentials: true` so the browser
 * attaches/receives the refresh cookie in cross-origin local development.
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly http = inject(HttpClient);
  private readonly tokenStore = inject(TokenStore);
  private readonly baseUrl = environment.apiBaseUrl;

  private readonly userSignal = signal<CurrentUser | null>(null);
  private readonly statusSignal = signal<AuthStatus>('unknown');

  /** Deduplicates concurrent refresh attempts (single-flight). */
  private refreshInFlight: Promise<string | null> | null = null;

  /** The authenticated user, or null. */
  readonly currentUser = this.userSignal.asReadonly();
  /** unknown (before restore) | authenticated | guest. */
  readonly status = this.statusSignal.asReadonly();
  readonly isAuthenticated = computed(() => this.statusSignal() === 'authenticated');

  /**
   * Application start: try to resume the session from the refresh cookie,
   * then load the current user. Resolves to a settled state ('authenticated'
   * or 'guest'), never rejects.
   */
  async restoreSession(): Promise<void> {
    try {
      const token = await this.refreshAccessToken();
      if (!token) {
        this.becomeGuest();
        return;
      }
      await this.loadCurrentUser();
    } catch {
      this.becomeGuest();
    }
  }

  async login(email: string, password: string): Promise<void> {
    const response = await firstValueFrom(
      this.http.post<AuthResponse>(
        `${this.baseUrl}/auth/login`,
        { email, password },
        { withCredentials: true },
      ),
    );
    this.tokenStore.set(response.accessToken);
    await this.loadCurrentUser();
  }

  async register(email: string, password: string, fullName: string): Promise<void> {
    const response = await firstValueFrom(
      this.http.post<AuthResponse>(
        `${this.baseUrl}/auth/register`,
        { email, password, fullName },
        { withCredentials: true },
      ),
    );
    this.tokenStore.set(response.accessToken);
    await this.loadCurrentUser();
  }

  /**
   * Revokes the server-side session (refresh-token family) and clears all
   * local state. Local state is cleared even if the API call fails.
   */
  async logout(): Promise<void> {
    try {
      await firstValueFrom(
        this.http.post<void>(`${this.baseUrl}/auth/logout`, null, { withCredentials: true }),
      );
    } catch {
      // Best effort: the local session is cleared regardless.
    } finally {
      this.clearSession();
    }
  }

  /**
   * Rotates the refresh cookie and returns a fresh access token, or null
   * when the session cannot be refreshed. Concurrent callers share one
   * in-flight request — no refresh storms, no rotation races.
   */
  refreshAccessToken(): Promise<string | null> {
    this.refreshInFlight ??= firstValueFrom(
      this.http.post<AuthResponse>(`${this.baseUrl}/auth/refresh`, null, {
        withCredentials: true,
      }),
    )
      .then((response) => {
        this.tokenStore.set(response.accessToken);
        return response.accessToken;
      })
      .catch(() => null)
      .finally(() => {
        this.refreshInFlight = null;
      });
    return this.refreshInFlight;
  }

  /**
   * SSO provider discovery (B4): the ids the backend actually registered
   * (client credentials present AND the feature enabled). Empty [] tells the
   * login page to hide the SSO buttons. Public endpoint — no session needed.
   */
  ssoProviders(): Promise<SsoProvider[]> {
    return firstValueFrom(this.http.get<SsoProvider[]>(`${this.baseUrl}/auth/sso/providers`));
  }

  /**
   * Absolute URL that starts the OAuth2 authorization-code flow for one
   * provider. The full page navigation happens on the origin that serves the
   * API (same as the SPA in production, the backend in local development).
   */
  ssoAuthorizeUrl(provider: SsoProvider): string {
    const backendOrigin = new URL(this.baseUrl, window.location.origin).origin;
    return `${backendOrigin}/oauth2/authorization/${provider}`;
  }

  /** Clears all client-side session state (no server call). */
  clearSession(): void {
    this.tokenStore.clear();
    this.userSignal.set(null);
    this.statusSignal.set('guest');
  }

  private async loadCurrentUser(): Promise<void> {
    const user = await firstValueFrom(this.http.get<CurrentUser>(`${this.baseUrl}/me`));
    this.userSignal.set(user);
    this.statusSignal.set('authenticated');
  }

  private becomeGuest(): void {
    this.tokenStore.clear();
    this.userSignal.set(null);
    this.statusSignal.set('guest');
  }
}
