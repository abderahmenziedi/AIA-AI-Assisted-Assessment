import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { ActivatedRouteSnapshot, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { authGuard } from './auth.guard';
import { guestGuard } from './guest.guard';
import { AuthService } from './auth.service';

function makeAuthServiceStub(authenticated: boolean): Partial<AuthService> {
  return { isAuthenticated: signal(authenticated).asReadonly() } as Partial<AuthService>;
}

function runGuard(
  guard: typeof authGuard | typeof guestGuard,
  url = '/recruiter',
): boolean | UrlTree {
  const route = {} as ActivatedRouteSnapshot;
  const state = { url } as RouterStateSnapshot;
  return TestBed.runInInjectionContext(() => guard(route, state)) as boolean | UrlTree;
}

describe('authGuard', () => {
  it('allows authenticated users', () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthService, useValue: makeAuthServiceStub(true) }],
    });

    expect(runGuard(authGuard)).toBeTrue();
  });

  it('redirects guests to the login page and preserves the target URL', () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthService, useValue: makeAuthServiceStub(false) }],
    });

    const result = runGuard(authGuard, '/recruiter/jobs');

    expect(result instanceof UrlTree).toBeTrue();
    expect(result.toString()).toContain('/auth/login');
    expect(result.toString()).toContain('redirect');
  });
});

describe('guestGuard', () => {
  it('allows guests to reach the auth pages', () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthService, useValue: makeAuthServiceStub(false) }],
    });

    expect(runGuard(guestGuard, '/auth/login')).toBeTrue();
  });

  it('redirects authenticated users away from the auth pages', () => {
    TestBed.configureTestingModule({
      providers: [provideRouter([]), { provide: AuthService, useValue: makeAuthServiceStub(true) }],
    });

    const result = runGuard(guestGuard, '/auth/login');

    expect(result instanceof UrlTree).toBeTrue();
    expect(result.toString()).toContain('/recruiter');
  });
});
