import { ChangeDetectionStrategy, Component, effect, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { AnalyticsStore } from '../analytics/analytics.store';
import {
  DATE_PRESET_LABELS,
  DateRangePreset,
} from '../analytics/analytics.models';
import { ActivityFeed } from '../analytics/components/activity-feed';
import { DecisionDistribution } from '../analytics/components/decision-distribution';
import { FunnelChart } from '../analytics/components/funnel-chart';
import { KpiGrid } from '../analytics/components/kpi-grid';
import { ScoreDistribution } from '../analytics/components/score-distribution';
import { SkillAnalytics } from '../analytics/components/skill-analytics';
import { JobWorkspaceStore } from './job-workspace.store';

const PRESETS: DateRangePreset[] = ['today', '7d', '30d', '90d', 'year', 'custom'];

/**
 * The job workspace ANALYTICS tab (P11 §5): the same documented formulas
 * as the dashboard, scoped to this job's cohort — including the real
 * snapshotted pipeline steps in the funnel. No separate page hierarchy,
 * no duplicated analytics logic.
 */
@Component({
  selector: 'aia-job-analytics-tab',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [AnalyticsStore],
  imports: [
    DatePipe,
    KpiGrid,
    FunnelChart,
    ScoreDistribution,
    DecisionDistribution,
    SkillAnalytics,
    ActivityFeed,
  ],
  templateUrl: './analytics-tab.html',
  styleUrl: './analytics-tab.scss',
})
export class JobAnalyticsTab {
  private readonly workspaceStore = inject(JobWorkspaceStore);
  readonly store = inject(AnalyticsStore);

  protected readonly presets = PRESETS;
  protected readonly presetLabels = DATE_PRESET_LABELS;

  private jobId: string | null = null;

  constructor() {
    effect(() => {
      const job = this.workspaceStore.job();
      if (job && this.jobId !== job.id) {
        this.jobId = job.id;
        this.store.initForJob(job.id);
      }
    });
  }

  protected onPreset(value: string): void {
    this.store.setPreset(value as DateRangePreset);
  }

  protected onCustomFrom(value: string): void {
    this.store.setCustomRange(value || null, this.store.customTo());
  }

  protected onCustomTo(value: string): void {
    this.store.setCustomRange(this.store.customFrom(), value || null);
  }

  /** This job never had any application — regardless of the org. */
  protected get emptyJob(): boolean {
    const overview = this.store.overview();
    const funnel = this.store.funnel();
    return (
      overview !== null &&
      overview.applications === 0 &&
      funnel !== null &&
      funnel.stages[0].count === 0
    );
  }
}
