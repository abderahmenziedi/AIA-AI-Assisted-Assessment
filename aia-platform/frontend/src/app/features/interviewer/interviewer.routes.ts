import { Routes } from '@angular/router';

/**
 * Interviewer portal — live interviews (B1): the list of active interviews
 * with a direct link into the live room (media, chat, collaborative editor).
 */
export const INTERVIEWER_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'interviews' },
  {
    path: 'interviews',
    title: 'Live Interviews — AIA',
    loadComponent: () =>
      import('./live-interviews/live-interviews-list-page').then((m) => m.LiveInterviewsListPage),
  },
  {
    path: 'interviews/:interviewId/live',
    title: 'Live Interview — AIA',
    loadComponent: () =>
      import('../recruiter/live-interview/live-interview-room').then(
        (m) => m.LiveInterviewRoomComponent,
      ),
  },
];