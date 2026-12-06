import { Component, computed, inject, signal } from '@angular/core';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from '../../../core/auth/auth.service';

/**
 * Landing page of the SSO redirect (B4).
 *
 * The backend redirects the browser here (full page load) after completing
 * `oauth2Login`, having already set the HttpOnly refresh cookie. The app
 * initializer's {@link AuthService#restoreSession} replays that cookie before
 * the router starts; if a session was restored the guest guard bounces the
 * user to their portal, otherwise this page renders the failure/retry state.
 *
 * Never receives tokens: anything that reaches the query string is a coarse
 * outcome flag (`?sso=error`) the backend uses instead of leaking OAuth2
 * details to the client.
 */
@Component({
  selector: 'aia-sso-callback-page',
  imports: [RouterLink],
  templateUrl: './sso-callback-page.html',
  styleUrl: './sso-callback-page.scss',
})
export class SsoCallbackPage {
  private readonly authService = inject(AuthService);
  private readonly route = inject(ActivatedRoute);

  /** Authenticated after restoreSession — just a safety net below the guard. */
  protected readonly authenticated = this.authService.isAuthenticated;
  private readonly failedSignal = signal(this.route.snapshot.queryParamMap.get('sso') === 'error');

  /** Coarse, safe message: either the provider flow failed or it is still resolving. */
  protected readonly failed = computed(() => this.failedSignal() && !this.authenticated());
}