import { Component, inject, signal } from '@angular/core';
import {
  AbstractControl,
  FormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { isApiError } from '../../../core/http/api-error.model';
import { AuthService } from '../../../core/auth/auth.service';

/** Cross-field validator: password and confirmation must match. */
function passwordsMatch(group: AbstractControl): ValidationErrors | null {
  const password = group.get('password')?.value;
  const confirm = group.get('confirmPassword')?.value;
  return password && confirm && password !== confirm ? { passwordMismatch: true } : null;
}

/**
 * Registration page: full name, email, password + confirmation. Server-side
 * password-policy violations (422 field errors) are surfaced inline; other
 * failures show the safe server message.
 */
@Component({
  selector: 'aia-register-page',
  imports: [ReactiveFormsModule, RouterLink],
  templateUrl: './register-page.html',
  styleUrl: './register-page.scss',
})
export class RegisterPage {
  private readonly formBuilder = inject(FormBuilder);
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);

  protected readonly loading = signal(false);
  protected readonly serverError = signal<string | null>(null);
  protected readonly passwordErrors = signal<string[]>([]);
  protected readonly showPassword = signal(false);

  protected readonly form = this.formBuilder.nonNullable.group(
    {
      fullName: ['', [Validators.required, Validators.maxLength(255)]],
      email: ['', [Validators.required, Validators.email]],
      password: ['', [Validators.required, Validators.minLength(10)]],
      confirmPassword: ['', [Validators.required]],
    },
    { validators: [passwordsMatch] },
  );

  protected togglePassword(): void {
    this.showPassword.update((visible) => !visible);
  }

  protected async submit(): Promise<void> {
    if (this.form.invalid || this.loading()) {
      this.form.markAllAsTouched();
      return;
    }
    this.loading.set(true);
    this.serverError.set(null);
    this.passwordErrors.set([]);
    const { fullName, email, password } = this.form.getRawValue();
    try {
      await this.authService.register(email, password, fullName);
      await this.router.navigateByUrl('/recruiter');
    } catch (error: unknown) {
      if (isApiError(error)) {
        const passwordIssues = error.fields
          .filter((field) => field.field === 'password')
          .map((field) => field.message);
        this.passwordErrors.set(passwordIssues);
        this.serverError.set(passwordIssues.length > 0 ? null : error.message);
      } else {
        this.serverError.set('Registration failed. Please try again.');
      }
    } finally {
      this.loading.set(false);
    }
  }
}
