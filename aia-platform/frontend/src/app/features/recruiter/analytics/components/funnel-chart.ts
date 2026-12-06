import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { AnalyticsFunnel, FunnelStage } from '../analytics.models';

interface FunnelBar extends FunnelStage {
  widthPercent: number;
  dropPercent: number | null;
}

/**
 * The hiring funnel as accessible horizontal bars (P11 §11–§13). Bar
 * width is relative to the widest stage; conversion and drop-off come
 * straight from the backend formulas. For a job-scoped view the real
 * snapshotted pipeline steps are listed under the funnel — stage names
 * are never hardcoded assumptions.
 */
@Component({
  selector: 'aia-funnel-chart',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  templateUrl: './funnel-chart.html',
  styleUrl: './funnel-chart.scss',
})
export class FunnelChart {
  readonly funnel = input.required<AnalyticsFunnel>();

  protected readonly bars = computed<FunnelBar[]>(() => {
    const stages = this.funnel().stages;
    const max = Math.max(...stages.map((stage) => stage.count), 1);
    return stages.map((stage) => ({
      ...stage,
      widthPercent: (stage.count / max) * 100,
      dropPercent:
        stage.conversionPercent === null
          ? null
          : Math.round((100 - stage.conversionPercent) * 10) / 10,
    }));
  });

  protected readonly hasData = computed(() =>
    this.funnel().stages.some((stage) => stage.count > 0),
  );

  protected readonly summary = computed(() => {
    const stages = this.funnel().stages;
    return stages.map((stage) => `${stage.label}: ${stage.count}`).join(', ') + '.';
  });

  protected stepRate(completed: number, reached: number): number | null {
    if (reached === 0) {
      return null;
    }
    return Math.round((completed / reached) * 1000) / 10;
  }
}
