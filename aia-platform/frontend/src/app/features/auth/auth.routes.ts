import { Routes } from '@angular/router';
import { guestGuard } from '../../core/auth/guest.guard';

/** Authentication feature: sign-in, SSO callback and registration (B4/P1). */
export const AUTH_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'login' },
  {
    path: 'login',
    loadComponent: () => import('./login-page/login-page').then((m) => m.LoginPage),
    title: 'Sign in — AIA',
  },
  {
    path: 'sso-callback',
    canActivate: [guestGuard],
    loadComponent: () => import('./sso-callback-page/sso-callback-page').then((m) => m.SsoCallbackPage),
    title: 'Sign in — AIA',
  },
  {
    path: 'register',
    loadComponent: () => import('./register-page/register-page').then((m) => m.RegisterPage),
    title: 'Create account — AIA',
  },
];
