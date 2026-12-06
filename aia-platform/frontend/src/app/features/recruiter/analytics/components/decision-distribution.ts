import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { DecisionAnalytics } from '../analytics.models';

interface DecisionSegment {
  key: 'hire' | 'maybe' | 'noHire';
  label: string;
  count: number;
  percent: number;
}

/**
 * Decision distribution (P11 §17/§18) over the LATEST decision per
 * application — history never inflates a segment. Rendered as one
 * segmented bar with a labeled legend (never color alone).
 */
@Component({
  selector: 'aia-decision-distribution',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  templateUrl: './decision-distribution.html',
  styleUrl: './decision-distribution.scss',
})
export class DecisionDistribution {
  readonly decisions = input.required<DecisionAnalytics>();

  protected readonly segments = computed<DecisionSegment[]>(() => {
    const data = this.decisions();
    if (data.decided === 0) {
      return [];
    }
    return (
      [
        { key: 'hire', label: 'Hire', count: data.hire },
        { key: 'maybe', label: 'Maybe', count: data.maybe },
        { key: 'noHire', label: 'No hire', count: data.noHire },
      ] as const
    ).map((segment) => ({
      ...segment,
      percent: Math.round((segment.count / data.decided) * 1000) / 10,
    }));
  });

  protected readonly summary = computed(() => {
    const data = this.decisions();
    if (data.decided === 0) {
      return 'No hiring decisions in this period.';
    }
    return (
      `${data.decided} decided applications: ${data.hire} hire, ` +
      `${data.maybe} maybe, ${data.noHire} no hire.`
    );
  });
}
