import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { DecimalPipe } from '@angular/common';
import { SkillAnalytics as SkillAnalyticsData, SkillRow } from '../analytics.models';

/**
 * Per-skill performance as horizontal bars (P11 §19/§20). Only evaluated
 * evidence contributes — skills pending manual review are absent, never
 * shown as zero. The "requires attention" list is descriptive analytics
 * over skills averaging below the explicit 70% threshold.
 */
@Component({
  selector: 'aia-skill-analytics',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DecimalPipe],
  templateUrl: './skill-analytics.html',
  styleUrl: './skill-analytics.scss',
})
export class SkillAnalytics {
  /** Skills averaging below this percent appear in the attention list. */
  static readonly ATTENTION_THRESHOLD = 70;

  readonly skills = input.required<SkillAnalyticsData>();

  protected readonly threshold = SkillAnalytics.ATTENTION_THRESHOLD;

  protected readonly rows = computed<SkillRow[]>(() => this.skills().skills);

  protected readonly attention = computed<SkillRow[]>(() =>
    this.rows().filter(
      (row) =>
        row.averagePercent !== null &&
        row.averagePercent < SkillAnalytics.ATTENTION_THRESHOLD,
    ),
  );

  protected readonly summary = computed(() => {
    const rows = this.rows();
    if (rows.length === 0) {
      return 'No evaluated skills in this period.';
    }
    return rows
      .map((row) => `${row.name}: ${row.averagePercent}% over ${row.evaluatedCount} evaluated`)
      .join('; ');
  });
}
