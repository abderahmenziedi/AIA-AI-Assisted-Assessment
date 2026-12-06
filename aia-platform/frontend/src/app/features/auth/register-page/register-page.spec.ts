import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../../core/auth/auth.service';
import { RegisterPage } from './register-page';

describe('RegisterPage', () => {
  let fixture: ComponentFixture<RegisterPage>;
  let authService: jasmine.SpyObj<AuthService>;

  beforeEach(async () => {
    authService = jasmine.createSpyObj<AuthService>('AuthService', ['register']);
    await TestBed.configureTestingModule({
      imports: [RegisterPage],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: authService },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(RegisterPage);
    fixture.detectChanges();
  });

  function setInput(selector: string, value: string): void {
    const input = fixture.nativeElement.querySelector(selector) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
  }

  function fillValidForm(confirm = 'password-10'): void {
    setInput('#reg-name', 'Ada Lovelace');
    setInput('#reg-email', 'ada@example.com');
    setInput('#reg-password', 'password-10');
    setInput('#reg-confirm', confirm);
    fixture.detectChanges();
  }

  it('rejects mismatched password confirmation without calling the API', () => {
    fillValidForm('different-11');

    fixture.nativeElement.querySelector('form').dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    expect(authService.register).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('Passwords do not match.');
  });

  it('registers with valid values', async () => {
    authService.register.and.resolveTo();
    fillValidForm();

    fixture.nativeElement.querySelector('form').dispatchEvent(new Event('submit'));
    await fixture.whenStable();

    expect(authService.register).toHaveBeenCalledWith(
      'ada@example.com',
      'password-10',
      'Ada Lovelace',
    );
  });

  it('shows server-side password-policy violations inline', async () => {
    authService.register.and.rejectWith({
      code: 'VALIDATION_ERROR',
      message: 'Request validation failed.',
      status: 422,
      fields: [
        { field: 'password', code: 'PASSWORD_NEEDS_DIGIT', message: 'Password must contain at least one digit.' },
      ],
    });
    fillValidForm();

    fixture.nativeElement.querySelector('form').dispatchEvent(new Event('submit'));
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain(
      'Password must contain at least one digit.',
    );
  });
});
