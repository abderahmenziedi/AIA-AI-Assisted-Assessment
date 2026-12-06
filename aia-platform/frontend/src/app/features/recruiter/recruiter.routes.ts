import { Routes } from '@angular/router';

/**
 * Recruiter portal routes: jobs workspace, the candidate module and the
 * analytics dashboard (P11) with its job-scoped analytics tab.
 */
export const RECRUITER_ROUTES: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'overview' },
  {
    path: 'overview',
    title: 'Overview — AIA',
    loadComponent: () => import('./overview/overview-page').then((m) => m.OverviewPage),
  },
  {
    path: 'jobs',
    title: 'Jobs — AIA',
    loadComponent: () => import('./jobs-list/jobs-list-page').then((m) => m.JobsListPage),
  },
  {
    path: 'analytics',
    title: 'Analytics — AIA',
    loadComponent: () =>
      import('./analytics/analytics-dashboard-page').then((m) => m.AnalyticsDashboardPage),
  },
  {
    path: 'reports',
    title: 'Reports — AIA',
    loadComponent: () => import('./reports/reports-page').then((m) => m.ReportsPage),
  },
  {
    path: 'templates',
    title: 'Pipeline templates — AIA',
    loadComponent: () => import('./templates/templates-page').then((m) => m.TemplatesPage),
  },
  {
    path: 'settings',
    title: 'Settings — AIA',
    loadComponent: () => import('./settings/settings-page').then((m) => m.SettingsPage),
  },
  {
    path: 'questions',
    title: 'Question Bank — AIA',
    loadComponent: () =>
      import('./question-bank/question-bank-page').then((m) => m.QuestionBankPage),
  },
  {
    path: 'questions/new',
    title: 'New question — AIA',
    loadComponent: () =>
      import('./question-editor/question-editor-page').then((m) => m.QuestionEditorPage),
  },
  {
    path: 'questions/:questionId',
    title: 'Question — AIA',
    loadComponent: () =>
      import('./question-editor/question-editor-page').then((m) => m.QuestionEditorPage),
  },
  {
    path: 'skills',
    title: 'Skills — AIA',
    loadComponent: () => import('./skills/skills-page').then((m) => m.SkillsPage),
  },
  {
    path: 'candidates',
    title: 'Candidates — AIA',
    loadComponent: () =>
      import('./candidates/candidates-list-page').then((m) => m.CandidatesListPage),
  },
  {
    path: 'candidates/:candidateId',
    title: 'Candidate — AIA',
    loadComponent: () =>
      import('./candidates/candidate-detail-page').then((m) => m.CandidateDetailPage),
  },
  {
    path: 'applications/:applicationId',
    title: 'Candidate workspace — AIA',
    loadComponent: () =>
      import('./application-workspace/application-workspace-page').then(
        (m) => m.ApplicationWorkspacePage,
      ),
  },
  {
    path: 'applications/:applicationId/evaluation',
    title: 'Evaluation — AIA',
    loadComponent: () =>
      import('./evaluation/evaluation-page').then((m) => m.EvaluationPage),
  },
  {
    path: 'interviews/:interviewId/live',
    title: 'Live Interview — AIA',
    loadComponent: () =>
      import('./live-interview/live-interview-room').then((m) => m.LiveInterviewRoomComponent),
  },
  {
    // Print-optimized report: the app shell hides all chrome on this route.
    path: 'applications/:applicationId/report',
    title: 'Evaluation report — AIA',
    loadComponent: () =>
      import('./evaluation-report/evaluation-report-page').then((m) => m.EvaluationReportPage),
  },
  {
    path: 'jobs/new',
    title: 'New job — AIA',
    loadComponent: () => import('./job-create/job-create-page').then((m) => m.JobCreatePage),
  },
  {
    path: 'jobs/:jobId',
    title: 'Job workspace — AIA',
    loadComponent: () =>
      import('./job-workspace/job-workspace-page').then((m) => m.JobWorkspacePage),
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'overview' },
      {
        path: 'overview',
        loadComponent: () => import('./job-workspace/overview-tab').then((m) => m.JobOverviewTab),
      },
      {
        path: 'pipeline',
        loadComponent: () => import('./job-workspace/pipeline-tab').then((m) => m.JobPipelineTab),
      },
      {
        path: 'candidates',
        loadComponent: () =>
          import('./job-workspace/candidates-tab').then((m) => m.JobCandidatesTab),
      },
      {
        path: 'analytics',
        loadComponent: () =>
          import('./job-workspace/analytics-tab').then((m) => m.JobAnalyticsTab),
      },
      {
        path: 'settings',
        loadComponent: () => import('./job-workspace/settings-tab').then((m) => m.JobSettingsTab),
      },
    ],
  },
];
