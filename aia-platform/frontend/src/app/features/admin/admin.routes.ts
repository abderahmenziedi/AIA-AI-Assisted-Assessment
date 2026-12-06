import { Routes } from '@angular/router';

/**
 * Admin console (owners and admins). Members and the audit trail are read
 * through permission-checked endpoints (MEMBER_READ, AUDIT_READ); the page
 * shows an honest message when the caller's role does not include them.
 */
export const ADMIN_ROUTES: Routes = [
  {
    path: '',
    title: 'Admin console — AIA',
    loadComponent: () =>
      import('./admin-console/admin-console-page').then((m) => m.AdminConsolePage),
  },
];
