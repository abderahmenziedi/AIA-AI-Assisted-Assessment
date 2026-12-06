import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import { ScoreAnalytics, TrendPoint } from '../analytics.models';

interface HistogramBar {
  label: string;
  count: number;
  heightPercent: number;
}

interface TrendGeometry {
  points: string;
  markers: { x: number; y: number; point: TrendPoint }[];
}

/**
 * Score histogram + weekly trend (P11 §14–§16) over the latest COMPLETED
 * evaluation per candidate. The trend line only renders when at least two
 * weeks carry data — a single point is not a trend. With no evaluated
 * assessments the section says so instead of showing "average 0".
 */
@Component({
  selector: 'aia-score-distribution',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe],
  templateUrl: './score-distribution.html',
  styleUrl: './score-distribution.scss',
})
export class ScoreDistribution {
  readonly scores = input.required<ScoreAnalytics>();

  protected readonly bars = computed<HistogramBar[]>(() => {
    const buckets = this.scores().buckets;
    const max = Math.max(...buckets.map((bucket) => bucket.count), 1);
    return buckets.map((bucket) => ({
      label: bucket.label,
      count: bucket.count,
      heightPercent: (bucket.count / max) * 100,
    }));
  });

  protected readonly hasData = computed(() => this.scores().evaluatedApplications > 0);

  /** ≥ 2 weekly points make an honest trend; fewer render nothing. */
  protected readonly trendGeometry = computed<TrendGeometry | null>(() => {
    const trend = this.scores().trend;
    if (trend.length < 2) {
      return null;
    }
    const stepX = 100 / (trend.length - 1);
    const markers = trend.map((point, index) => ({
      x: index * stepX,
      y: 100 - point.averageScore,
      point,
    }));
    return {
      points: markers.map((marker) => `${marker.x},${marker.y}`).join(' '),
      markers,
    };
  });

  protected readonly trendText = computed(() => {
    const trend = this.scores().trend;
    if (trend.length < 2) {
      return null;
    }
    const first = trend[0].averageScore;
    const last = trend[trend.length - 1].averageScore;
    const direction = last > first ? 'increased' : last < first ? 'decreased' : 'stayed stable';
    return `Average score ${direction} from ${first} to ${last} over the selected period.`;
  });

  protected readonly distributionText = computed(() =>
    this.scores()
      .buckets.map((bucket) => `${bucket.label}: ${bucket.count}`)
      .join(', '),
  );
}
