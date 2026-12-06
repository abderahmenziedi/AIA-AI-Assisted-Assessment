import { Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { isApiError } from '../../../core/http/api-error.model';
import { AuthService } from '../../../core/auth/auth.service';
import { SsoProvider } from '../../../core/auth/auth.models';

/**
 * Sign-in page: email + password (or SSO when the backend advertises
 * providers), inline validation, loading state and safe server-error
 * display. On success the user is routed to the URL they originally
 * requested (guard redirect) or to their portal.
 */
@Component({
  selector: 'aia-login-page',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './login-page.html',
  styleUrl: './login-page.scss',
})
export class LoginPage {
  private readonly formBuilder = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly loading = signal(false);
  protected readonly serverError = signal<string | null>(null);
  protected readonly showPassword = signal(false);

  /** SSO sign-in providers advertised by the backend ([] hides the buttons). */
  protected readonly ssoProviders = signal<SsoProvider[]>([]);

  protected readonly form = this.formBuilder.nonNullable.group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', [Validators.required]],
  });

  constructor() {
    void this.authService
      .ssoProviders()
      .then((providers) => this.ssoProviders.set(providers))
      .catch(() => this.ssoProviders.set([]));
  }

  protected togglePassword(): void {
    this.showPassword.update((visible) => !visible);
  }

  protected ssoAuthorizeUrl(provider: SsoProvider): string {
    return this.authService.ssoAuthorizeUrl(provider);
  }

  protected ssoLabel(provider: SsoProvider): string {
    return provider === 'microsoft' ? 'Microsoft' : 'Google';
  }

  protected async submit(): Promise<void> {
    if (this.form.invalid || this.loading()) {
      this.form.markAllAsTouched();
      return;
    }
    this.loading.set(true);
    this.serverError.set(null);
    const { email, password } = this.form.getRawValue();
    try {
      await this.authService.login(email, password);
      const redirect = this.route.snapshot.queryParamMap.get('redirect');
      await this.router.navigateByUrl(redirect && redirect.startsWith('/') ? redirect : '/recruiter');
    } catch (error: unknown) {
      this.serverError.set(
        isApiError(error) ? error.message : 'Sign-in failed. Please try again.',
      );
    } finally {
      this.loading.set(false);
    }
  }
}
