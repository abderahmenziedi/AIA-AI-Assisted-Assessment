import { ComponentFixture, TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { AuthService } from '../../../core/auth/auth.service';
import { SsoCallbackPage } from './sso-callback-page';

describe('SsoCallbackPage', () => {
  let fixture: ComponentFixture<SsoCallbackPage>;
  let authService: { isAuthenticated: ReturnType<typeof signal<boolean>> };

  beforeEach(async () => {
    authService = { isAuthenticated: signal(false) };
  });

  function render(ssoParam: string | null): void {
    TestBed.configureTestingModule({
      imports: [SsoCallbackPage],
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: authService },
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { queryParamMap: { get: (name: string) => (name === 'sso' ? ssoParam : null) } } },
        },
      ],
    });
    fixture = TestBed.createComponent(SsoCallbackPage);
    fixture.detectChanges();
  }

  it('shows the resume state when the callback is reached without an error flag', () => {
    render(null);
    expect(fixture.nativeElement.textContent).toContain('Resuming your secure session');
  });

  it('shows the failure state with a back link when sso=error', () => {
    render('error');
    expect(fixture.nativeElement.textContent).toContain('Sign-in incomplete');
  });

  it('offers a direct link back to the sign-in page', () => {
    render('error');
    const link = fixture.nativeElement.querySelector('.auth-submit') as HTMLAnchorElement;
    expect(link.getAttribute('href')).toBe('/auth/login');
  });

  it('shows the signed-in state when the session was restored (safety net)', () => {
    authService.isAuthenticated.set(true);
    render(null);
    expect(fixture.nativeElement.textContent).toContain('Signed in');
  });
});