import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ApplicationWorkspaceStore } from './application-workspace.store';

/**
 * Application activity timeline (P10 §23): real persisted events only —
 * audit trail, invitations, session, immutable score results, manual
 * evaluations, decisions and notes, merged newest-first by the backend.
 */
@Component({
  selector: 'aia-application-timeline',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './application-timeline.html',
  styleUrl: './application-timeline.scss',
})
export class ApplicationTimeline {
  readonly store = inject(ApplicationWorkspaceStore);

  /** Dot modifier per event family (color is never the only signal). */
  kindOf(type: string): string {
    if (type.startsWith('SCORE') || type === 'MANUAL_EVALUATION' || type === 'VERDICT_OVERRIDDEN') {
      return 'score';
    }
    if (type === 'DECISION_MADE') {
      return 'decision';
    }
    if (type.startsWith('ASSESSMENT')) {
      return 'assessment';
    }
    return 'lifecycle';
  }
}
