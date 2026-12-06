import { ChangeDetectionStrategy, Component, OnInit, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { DATE_PRESET_LABELS, DateRangePreset, JobTableSort } from './analytics.models';
import { AnalyticsStore } from './analytics.store';
import { ActivityFeed } from './components/activity-feed';
import { DecisionDistribution } from './components/decision-distribution';
import { FunnelChart } from './components/funnel-chart';
import { JobPerformanceTable } from './components/job-performance-table';
import { KpiGrid } from './components/kpi-grid';
import { ScoreDistribution } from './components/score-distribution';
import { SkillAnalytics } from './components/skill-analytics';

const PRESETS: DateRangePreset[] = ['today', '7d', '30d', '90d', 'year', 'custom'];

/**
 * Recruiter analytics dashboard (P11). One composed read over the
 * documented backend formulas; the date/job filters are URL-synchronized
 * so a filtered view can be bookmarked and shared. Less noise, more
 * signal: every number has a formula, empty data says so.
 */
@Component({
  selector: 'aia-analytics-dashboard-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: [AnalyticsStore],
  imports: [
    DatePipe,
    RouterLink,
    KpiGrid,
    FunnelChart,
    ScoreDistribution,
    DecisionDistribution,
    SkillAnalytics,
    ActivityFeed,
    JobPerformanceTable,
  ],
  templateUrl: './analytics-dashboard-page.html',
  styleUrl: './analytics-dashboard-page.scss',
})
export class AnalyticsDashboardPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly store = inject(AnalyticsStore);

  protected readonly presets = PRESETS;
  protected readonly presetLabels = DATE_PRESET_LABELS;

  ngOnInit(): void {
    // URL → filters (bookmarkable/shareable dashboards, P11 §49).
    const params = this.route.snapshot.queryParamMap;
    const range = params.get('range');
    if (range && (PRESETS as string[]).includes(range)) {
      this.store.preset.set(range as DateRangePreset);
    }
    if (this.store.preset() === 'custom') {
      this.store.customFrom.set(params.get('from'));
      this.store.customTo.set(params.get('to'));
    }
    this.store.jobId.set(params.get('job'));
    this.store.init();
  }

  protected onPreset(value: string): void {
    this.store.setPreset(value as DateRangePreset);
    this.syncUrl();
  }

  protected onCustomFrom(value: string): void {
    this.store.setCustomRange(value || null, this.store.customTo());
    this.syncUrl();
  }

  protected onCustomTo(value: string): void {
    this.store.setCustomRange(this.store.customFrom(), value || null);
    this.syncUrl();
  }

  protected onJob(value: string): void {
    this.store.setJob(value || null);
    this.syncUrl();
  }

  protected onSort(sort: JobTableSort): void {
    this.store.sortJobs(sort);
  }

  protected reset(): void {
    this.store.reset();
    this.syncUrl();
  }

  private syncUrl(): void {
    const preset = this.store.preset();
    void this.router.navigate([], {
      relativeTo: this.route,
      replaceUrl: true,
      queryParams: {
        range: preset === '30d' ? null : preset,
        from: preset === 'custom' ? this.store.customFrom() : null,
        to: preset === 'custom' ? this.store.customTo() : null,
        job: this.store.jobId(),
      },
    });
  }
}
