import {
  ApplicationConfig,
  ErrorHandler,
  inject,
  provideAppInitializer,
  provideBrowserGlobalErrorListeners,
  provideZoneChangeDetection,
} from '@angular/core';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { provideRouter, withComponentInputBinding } from '@angular/router';

import { routes } from './app.routes';
import { AuthService } from './core/auth/auth.service';
import { authInterceptor } from './core/auth/auth.interceptor';
import { GlobalErrorHandler } from './core/global-error-handler';
import { apiErrorInterceptor } from './core/interceptors/api-error.interceptor';
import { correlationIdInterceptor } from './core/interceptors/correlation-id.interceptor';

export const appConfig: ApplicationConfig = {
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideZoneChangeDetection({ eventCoalescing: true }),
    provideRouter(routes, withComponentInputBinding()),
    // authInterceptor is last (innermost): it sees raw HttpErrorResponse 401s
    // before apiErrorInterceptor normalizes errors for application code.
    provideHttpClient(
      withInterceptors([correlationIdInterceptor, apiErrorInterceptor, authInterceptor]),
    ),
    { provide: ErrorHandler, useClass: GlobalErrorHandler },
    // Restore the session (refresh cookie -> access token -> GET /me) before
    // the router starts, so guards always see a settled auth status.
    provideAppInitializer(() => inject(AuthService).restoreSession()),
  ],
};
