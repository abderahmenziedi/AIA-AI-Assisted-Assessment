import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { forkJoin } from 'rxjs';
import { AuthService } from '../../../core/auth/auth.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { JobsApiService } from '../data/jobs.api';
import { QuestionsApiService } from '../data/questions.api';
import { SkillsApiService } from '../data/skills.api';
import { CandidatesApiService } from '../data/candidates.api';
import { JobStatus, JobSummary } from '../data/job.models';
import { QUESTION_TYPE_LABELS, QuestionSummary } from '../data/question.models';
import { CandidateStats } from '../data/candidate.models';

interface OverviewData {
  openJobs: number;
  totalJobs: number;
  totalQuestions: number;
  totalSkills: number;
  candidateStats: CandidateStats;
  recentJobs: JobSummary[];
  recentQuestions: QuestionSummary[];
}

/**
 * Workspace overview (recruiter home). Signal over noise: only numbers the
 * platform actually tracks today, plus the most recently touched work as a
 * "jump back in" surface. Candidate/report widgets appear here when those
 * modules produce real data — never before.
 */
@Component({
  selector: 'aia-overview-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, DatePipe],
  templateUrl: './overview-page.html',
  styleUrl: './overview-page.scss',
})
export class OverviewPage {
  private readonly auth = inject(AuthService);
  private readonly orgContext = inject(OrgContextService);
  private readonly jobsApi = inject(JobsApiService);
  private readonly questionsApi = inject(QuestionsApiService);
  private readonly skillsApi = inject(SkillsApiService);
  private readonly candidatesApi = inject(CandidatesApiService);

  protected readonly loading = signal(true);
  protected readonly error = signal<string | null>(null);
  protected readonly data = signal<OverviewData | null>(null);

  protected readonly greeting = computed(() => {
    const name = this.auth.currentUser()?.fullName?.split(' ')[0];
    const hour = new Date().getHours();
    const timeOfDay = hour < 12 ? 'morning' : hour < 18 ? 'afternoon' : 'evening';
    return name ? `Good ${timeOfDay}, ${name}` : `Good ${timeOfDay}`;
  });

  protected readonly orgName = computed(() => this.orgContext.activeOrg()?.name ?? '');

  protected readonly isEmptyWorkspace = computed(() => {
    const data = this.data();
    return data !== null && data.totalJobs === 0 && data.totalQuestions === 0;
  });

  protected readonly jobStatusLabels: Record<JobStatus, string> = {
    DRAFT: 'Draft',
    OPEN: 'Open',
    PAUSED: 'Paused',
    CLOSED: 'Closed',
  };

  protected readonly questionTypeLabels = QUESTION_TYPE_LABELS;

  constructor() {
    this.load();
  }

  protected load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      recent: this.jobsApi.list(orgId, { size: 5, sort: 'updatedAt', direction: 'desc' }),
      open: this.jobsApi.list(orgId, { size: 1, status: 'OPEN' }),
      questions: this.questionsApi.list(orgId, {
        size: 5,
        sort: 'updatedAt',
        direction: 'desc',
      }),
      skills: this.skillsApi.list(orgId),
      candidateStats: this.candidatesApi.stats(orgId),
    }).subscribe({
      next: ({ recent, open, questions, skills, candidateStats }) => {
        this.data.set({
          openJobs: open.totalItems,
          totalJobs: recent.totalItems,
          totalQuestions: questions.totalItems,
          totalSkills: skills.length,
          candidateStats,
          recentJobs: recent.items,
          recentQuestions: questions.items,
        });
        this.loading.set(false);
      },
      error: () => {
        this.error.set('Unable to load your overview. Your data is safe — try again.');
        this.loading.set(false);
      },
    });
  }
}
