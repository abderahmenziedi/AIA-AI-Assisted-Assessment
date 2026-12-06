import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { JobWorkspaceStore } from './job-workspace.store';

/** Read-only summary of the job: description, profile and pipeline state. */
@Component({
  selector: 'aia-job-overview-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe, RouterLink],
  template: `
    @if (store.job(); as job) {
      <div class="overview">
        <section class="rc-panel overview__main">
          <h2 class="overview__section-title">Description</h2>
          @if (job.description) {
            <p class="overview__description">{{ job.description }}</p>
          } @else {
            <p class="rc-muted">
              No description yet — add one in
              <a routerLink="../settings">Settings</a>.
            </p>
          }
        </section>

        <aside class="overview__side">
          <section class="rc-panel overview__card">
            <h2 class="overview__section-title">Profile</h2>
            <dl class="overview__meta">
              <dt>Seniority</dt>
              <dd>{{ job.seniorityLevel ?? '—' }}</dd>
              <dt>Location</dt>
              <dd>{{ job.location ?? '—' }}</dd>
              <dt>Salary</dt>
              <dd>
                @if (job.salaryRange; as salary) {
                  {{ salary.min | number }}–{{ salary.max | number }} {{ salary.currency }} /
                  {{ salary.period.toLowerCase() }}
                } @else {
                  —
                }
              </dd>
              <dt>Created</dt>
              <dd>{{ job.createdAt | date: 'MMM d, y' }}</dd>
            </dl>
            @if (job.stack.length > 0) {
              <div class="rc-tags overview__stack">
                @for (tag of job.stack; track tag) {
                  <span class="rc-tag">{{ tag }}</span>
                }
              </div>
            }
          </section>

          <section class="rc-panel overview__card">
            <h2 class="overview__section-title">Interview pipeline</h2>
            @switch (job.pipelineState) {
              @case ('ACTIVE') {
                <p class="overview__pipeline-state">
                  <span class="rc-badge rc-badge--active-version">Active</span>
                  A pipeline version is live for this job.
                </p>
              }
              @case ('DRAFT') {
                <p class="overview__pipeline-state">
                  <span class="rc-badge rc-badge--draft">Draft</span>
                  The pipeline is not activated yet.
                </p>
              }
              @default {
                <p class="rc-muted">No pipeline yet.</p>
              }
            }
            <a routerLink="../pipeline" class="rc-btn rc-btn--sm">Open pipeline</a>
          </section>
        </aside>
      </div>
    }
  `,
  styleUrl: './overview-tab.scss',
})
export class JobOverviewTab {
  readonly store = inject(JobWorkspaceStore);
}
