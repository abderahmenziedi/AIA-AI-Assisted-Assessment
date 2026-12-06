import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ActivityItem } from '../analytics.models';

/**
 * Recent activity (P11 §24): the newest persisted events of the period —
 * completions, decisions, invitations, score calculations — straight from
 * the existing records. Nothing is fabricated or estimated.
 */
@Component({
  selector: 'aia-activity-feed',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './activity-feed.html',
  styleUrl: './activity-feed.scss',
})
export class ActivityFeed {
  readonly items = input.required<ActivityItem[]>();

  protected readonly typeLabels: Record<ActivityItem['type'], string> = {
    ASSESSMENT_COMPLETED: 'Assessment',
    DECISION_MADE: 'Decision',
    INVITATION_SENT: 'Invitation',
    SCORE_CALCULATED: 'Score',
  };
}
