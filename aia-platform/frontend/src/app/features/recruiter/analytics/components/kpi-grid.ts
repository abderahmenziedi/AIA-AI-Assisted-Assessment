import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { AnalyticsOverview } from '../analytics.models';

interface Kpi {
  label: string;
  value: string;
  context: string | null;
  /** Signed percent change vs the previous period; null = no valid trend. */
  trend: number | null;
  srText: string;
}

/**
 * The KPI row (P11 §6/§10). Only metrics that actually exist are shown as
 * numbers — an unavailable metric renders "—", never a fabricated 0. A
 * trend appears only when the previous period carries comparable data.
 */
@Component({
  selector: 'aia-kpi-grid',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  templateUrl: './kpi-grid.html',
  styleUrl: './kpi-grid.scss',
})
export class KpiGrid {
  readonly overview = input.required<AnalyticsOverview>();

  protected readonly kpis = computed<Kpi[]>(() => {
    const data = this.overview();
    const previous = data.previousPeriod;
    return [
      {
        label: 'Candidates',
        value: String(data.applications),
        context: 'applications in period',
        trend: changePercent(data.applications, previous.applications),
        srText: `${data.applications} applications created in the selected period.`,
      },
      {
        label: 'Assessment completion',
        value: data.completionRate === null ? '—' : `${round1(data.completionRate)}%`,
        context:
          data.started === 0
            ? 'no assessments started'
            : `${data.completed} / ${data.started} started`,
        trend: null,
        srText:
          data.completionRate === null
            ? 'Assessment completion rate is not available: no assessments were started.'
            : `${data.completed} of ${data.started} started assessments were completed.`,
      },
      {
        label: 'Average score',
        value: data.averageScore === null ? '—' : round1(data.averageScore).toString(),
        context:
          data.averageScore === null
            ? 'no evaluated assessments'
            : 'latest completed evaluation per candidate',
        trend:
          data.averageScore !== null && previous.averageScore !== null
            ? changePercent(data.averageScore, previous.averageScore)
            : null,
        srText:
          data.averageScore === null
            ? 'No evaluated assessments in this period.'
            : `Average score ${data.averageScore} out of 100.`,
      },
      {
        label: 'Decisions',
        value: String(data.decided),
        context: data.decisionRate === null ? null : `${round1(data.decisionRate)}% of completed`,
        trend: null,
        srText: `${data.decided} applications carry a hiring decision.`,
      },
      {
        label: 'Manual reviews',
        value: String(data.manualReviewPending),
        context: data.manualReviewPending > 0 ? 'awaiting evaluation' : 'nothing pending',
        trend: null,
        srText: `${data.manualReviewPending} applications await manual review.`,
      },
      {
        label: 'Median completion time',
        value: formatDuration(data.completionTime.medianSeconds),
        context:
          data.completionTime.completedCount === 0
            ? 'no completed assessments'
            : `P90 ${formatDuration(data.completionTime.p90Seconds)} · ${
                data.completionTime.completedCount
              } completed`,
        trend: null,
        srText:
          data.completionTime.medianSeconds === null
            ? 'No completed assessments in this period.'
            : `Median completion time ${formatDuration(data.completionTime.medianSeconds)}.`,
      },
    ];
  });
}

/** Change vs baseline in percent; null when the baseline is empty. */
function changePercent(current: number, baseline: number): number | null {
  if (baseline === 0) {
    return null;
  }
  return Math.round(((current - baseline) / baseline) * 1000) / 10;
}

function round1(value: number): number {
  return Math.round(value * 10) / 10;
}

function formatDuration(seconds: number | null): string {
  if (seconds === null) {
    return '—';
  }
  const minutes = Math.round(seconds / 60);
  if (minutes < 60) {
    return `${minutes}m`;
  }
  const hours = Math.floor(minutes / 60);
  return `${hours}h ${String(minutes % 60).padStart(2, '0')}m`;
}
