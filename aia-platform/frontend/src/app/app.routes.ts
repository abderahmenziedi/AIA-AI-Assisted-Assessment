import { Routes } from '@angular/router';
import { authGuard } from './core/auth/auth.guard';
import { guestGuard } from './core/auth/guest.guard';

/**
 * Portal-level lazy routes (architecture doc §9.1).
 * Authenticated portals are protected by {@link authGuard}; the auth pages
 * are guest-only ({@link guestGuard}). Permission/portal guards arrive with
 * the business modules.
 */
export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'auth' },
  {
    path: 'auth',
    canActivate: [guestGuard],
    loadChildren: () => import('./features/auth/auth.routes').then((m) => m.AUTH_ROUTES),
  },
  {
    // PUBLIC candidate entry: the invitation token is the credential, so
    // this route is deliberately outside every auth guard.
    path: 'candidate/invitations/:token',
    title: 'Assessment invitation — AIA',
    loadComponent: () =>
      import('./features/candidate/invitation/invitation-page').then(
        (m) => m.CandidateInvitationPage,
      ),
  },
  {
    // PUBLIC assessment runtime (P7): same credential model — the consumed
    // invitation token doubles as the session credential.
    path: 'candidate/sessions/:token',
    title: 'Assessment — AIA',
    loadComponent: () =>
      import('./features/candidate/session/session-page').then((m) => m.CandidateSessionPage),
  },
  {
    // PUBLIC live-interview waiting room: the invitation token is the
    // credential (sent as a header to the API and the socket, not queried).
    path: 'candidate/live/:token',
    title: 'Live interview — AIA',
    loadComponent: () =>
      import('./features/candidate/live/candidate-live-page').then((m) => m.CandidateLivePage),
  },
  {
    // PUBLIC candidate portal: candidates hold no account, so the portal
    // asks for the invitation link and shows the state of their assessment.
    path: 'candidate',
    pathMatch: 'full',
    title: 'My assessment — AIA',
    loadComponent: () =>
      import('./features/candidate/portal/candidate-portal-page').then(
        (m) => m.CandidatePortalPage,
      ),
  },
  {
    path: 'recruiter',
    canActivate: [authGuard],
    loadChildren: () =>
      import('./features/recruiter/recruiter.routes').then((m) => m.RECRUITER_ROUTES),
  },
  {
    path: 'interviewer',
    canActivate: [authGuard],
    loadChildren: () =>
      import('./features/interviewer/interviewer.routes').then((m) => m.INTERVIEWER_ROUTES),
  },
  {
    path: 'admin',
    canActivate: [authGuard],
    loadChildren: () => import('./features/admin/admin.routes').then((m) => m.ADMIN_ROUTES),
  },
  {
    path: '**',
    loadComponent: () =>
      import('./shared/components/placeholder-page/placeholder-page').then(
        (m) => m.PlaceholderPage,
      ),
    data: {
      title: 'Page not found',
      description: 'The page you are looking for does not exist or has moved.',
      phase: '404',
      link: '/recruiter/overview',
      linkLabel: 'Back to overview',
    },
  },
];
