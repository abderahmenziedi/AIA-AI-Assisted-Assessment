import {
  HttpErrorResponse,
  HttpHandlerFn,
  HttpInterceptorFn,
  HttpRequest,
} from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { from, throwError } from 'rxjs';
import { catchError, switchMap } from 'rxjs/operators';
import { AuthService } from './auth.service';
import { TokenStore } from './token-store';

/** Auth endpoints manage their own 401 semantics — never retried. */
function isAuthEndpoint(url: string): boolean {
  return url.includes('/auth/');
}

function withToken(request: HttpRequest<unknown>, token: string): HttpRequest<unknown> {
  return request.clone({ setHeaders: { Authorization: `Bearer ${token}` } });
}

/**
 * Attaches the Bearer access token and transparently recovers from expired
 * access tokens: on a 401 it performs ONE refresh (single-flight via
 * AuthService) and retries the request once. A failed refresh clears the
 * session and redirects to the login page — no infinite loops:
 * the retried request carries no further retry, and auth endpoints are
 * excluded entirely.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const tokenStore = inject(TokenStore);
  const authService = inject(AuthService);
  const router = inject(Router);

  const token = tokenStore.accessToken();
  const authorized = token && !isAuthEndpoint(request.url) ? withToken(request, token) : request;

  return next(authorized).pipe(
    catchError((error: unknown) => {
      const is401 =
        error instanceof HttpErrorResponse &&
        error.status === 401 &&
        !isAuthEndpoint(request.url);
      if (!is401) {
        return throwError(() => error);
      }
      return from(authService.refreshAccessToken()).pipe(
        switchMap((newToken) => {
          if (!newToken) {
            authService.clearSession();
            void router.navigate(['/auth/login']);
            return throwError(() => error);
          }
          return retryOnce(request, newToken, next, authService);
        }),
      );
    }),
  );
};

function retryOnce(
  request: HttpRequest<unknown>,
  token: string,
  next: HttpHandlerFn,
  authService: AuthService,
) {
  return next(withToken(request, token)).pipe(
    catchError((retryError: unknown) => {
      // The refreshed token is still rejected: give up (no loop).
      if (retryError instanceof HttpErrorResponse && retryError.status === 401) {
        authService.clearSession();
      }
      return throwError(() => retryError);
    }),
  );
}
