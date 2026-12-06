import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { AuthService } from '../../../core/auth/auth.service';
import { SsoProvider } from '../../../core/auth/auth.models';
import { LoginPage } from './login-page';

describe('LoginPage', () => {
  let fixture: ComponentFixture<LoginPage>;
  let authService: jasmine.SpyObj<AuthService>;
  let providers: SsoProvider[];

  /** Re-creates the component so the constructor re-runs ssoProviders(). */
  function render(): void {
    if (fixture) {
      fixture.destroy();
    }
    fixture = TestBed.createComponent(LoginPage);
    fixture.detectChanges();
  }

  beforeEach(async () => {
    providers = [];
    authService = jasmine.createSpyObj<AuthService>('AuthService', [
      'login',
      'ssoProviders',
      'ssoAuthorizeUrl',
    ]);
    authService.ssoProviders.and.callFake(() => Promise.resolve(providers));
    authService.ssoAuthorizeUrl.and.callFake((provider) => `https://api.test/${provider}`);

    await TestBed.configureTestingModule({
      imports: [LoginPage],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: AuthService, useValue: authService },
      ],
    }).compileComponents();
    render();
    await fixture.whenStable();
    fixture.detectChanges();
  });

  function setInput(selector: string, value: string): void {
    const input = fixture.nativeElement.querySelector(selector) as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
  }

  it('renders email and password fields', () => {
    expect(fixture.nativeElement.querySelector('#login-email')).toBeTruthy();
    expect(fixture.nativeElement.querySelector('#login-password')).toBeTruthy();
  });

  it('does not call the API while the form is invalid', () => {
    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    expect(authService.login).not.toHaveBeenCalled();
  });

  it('submits credentials when the form is valid', async () => {
    authService.login.and.resolveTo();
    setInput('#login-email', 'ada@example.com');
    setInput('#login-password', 'password-10');
    fixture.detectChanges();

    fixture.nativeElement.querySelector('form').dispatchEvent(new Event('submit'));
    await fixture.whenStable();

    expect(authService.login).toHaveBeenCalledWith('ada@example.com', 'password-10');
  });

  it('shows the safe server error message when login fails', async () => {
    authService.login.and.rejectWith({
      code: 'INVALID_CREDENTIALS',
      message: 'Invalid email or password.',
      status: 401,
      fields: [],
    });
    setInput('#login-email', 'ada@example.com');
    setInput('#login-password', 'wrong-pass-1');
    fixture.detectChanges();

    fixture.nativeElement.querySelector('form').dispatchEvent(new Event('submit'));
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('.auth-server-error')?.textContent).toContain(
      'Invalid email or password.',
    );
  });

  it('toggles password visibility', () => {
    const toggle = fixture.nativeElement.querySelector(
      '.auth-toggle-password',
    ) as HTMLButtonElement;
    const password = fixture.nativeElement.querySelector('#login-password') as HTMLInputElement;

    expect(password.type).toBe('password');
    toggle.click();
    fixture.detectChanges();
    expect(password.type).toBe('text');
  });

  it('hides SSO buttons when the backend advertises no providers', () => {
    expect(authService.ssoProviders).toHaveBeenCalled();
    expect(fixture.nativeElement.querySelector('.auth-sso')).toBeNull();
  });

  it('renders one SSO button per enabled provider', async () => {
    providers = ['google', 'microsoft'];
    render();
    await fixture.whenStable();
    fixture.detectChanges();

    const buttons = fixture.nativeElement.querySelectorAll('.auth-sso-button');
    expect(buttons.length).toBe(2);
    expect(buttons[0].getAttribute('data-provider')).toBe('google');
    expect(buttons[0].getAttribute('href')).toContain('https://api.test/google');
    expect(buttons[1].getAttribute('data-provider')).toBe('microsoft');
  });

  it('hides SSO buttons when provider discovery fails', async () => {
    authService.ssoProviders.and.rejectWith(new Error('network'));
    render();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('.auth-sso')).toBeNull();
  });
});
