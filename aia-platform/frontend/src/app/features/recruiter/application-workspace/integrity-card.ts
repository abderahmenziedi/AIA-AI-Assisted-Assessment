import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { DatePipe } from '@angular/common';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { isApiError } from '../../../core/http/api-error.model';
import { IntegrityApiService } from '../data/integrity.api';
import {
  IntegrityAlertView,
  SessionIntegrityView,
} from '../data/integrity.models';

const RISK_LABELS: Record<number, string> = {
  0: 'No signals',
  1: 'Signals observed',
  2: 'Fraud confirmed',
};

const RISK_BADGES: Record<number, string> = {
  0: 'badge badge--success',
  1: 'badge badge--warning',
  2: 'badge badge--danger',
};

const SEVERITY_LABELS: Record<string, string> = {
  LOW: 'Low',
  MEDIUM: 'Medium',
  HIGH: 'High',
};

const RULE_LABELS: Record<string, string> = {
  TAB_SWITCH: 'Left the window',
  WINDOW_BLUR: 'Lost focus',
  PASTE: 'Pasted content',
  COPY: 'Copied content',
  RAPID_ANSWER: 'Suspiciously fast submit',
};

const STATUS_LABELS: Record<string, string> = {
  OPEN: 'Open',
  DISMISSED: 'Dismissed',
  CONFIRMED: 'Confirmed',
};

/**
 * Integrity card (P15) in the application workspace: the fraud-signal
 * summary for the session behind this application — alert list with
 * severities, and the DISMISS / CONFIRM review actions. Evidence, not
 * judgment: the deterministic score is never altered by this card.
 */
@Component({
  selector: 'aia-integrity-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './integrity-card.html',
  styleUrl: './integrity-card.scss',
})
export class IntegrityCard {
  private readonly integrityApi = inject(IntegrityApiService);
  private readonly notifications = inject(NotificationService);
  private readonly orgContext = inject(OrgContextService);

  /** Integrity summary provided by the workspace store (store-driven). */
  integrity = input<SessionIntegrityView | null>(null);
  /** Emits after a successful resolution so the store can refresh. */
  resolved = output<void>();

  readonly busyAlertId = signal<string | null>(null);
  readonly notesOpenFor = signal<string | null>(null);
  readonly draftNotes = signal('');

  readonly riskLabel = computed(() => {
    const view = this.integrity();
    return view ? RISK_LABELS[view.riskLevel] ?? 'Unknown' : '';
  });

  readonly riskBadge = computed(() => {
    const view = this.integrity();
    return view ? RISK_BADGES[view.riskLevel] ?? 'badge' : '';
  });

  ruleLabel(ruleType: string): string {
    return RULE_LABELS[ruleType] ?? ruleType;
  }

  severityLabel(severity: string): string {
    return SEVERITY_LABELS[severity] ?? severity;
  }

  statusLabel(status: string): string {
    return STATUS_LABELS[status] ?? status;
  }

  toggleNotes(alertId: string): void {
    this.notesOpenFor.update((current) => (current === alertId ? null : alertId));
    this.draftNotes.set('');
  }

  updateDraft(notes: string): void {
    this.draftNotes.set(notes);
  }

  resolve(alert: IntegrityAlertView, decision: 'DISMISSED' | 'CONFIRMED'): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      return;
    }
    this.busyAlertId.set(alert.id);
    this.integrityApi
      .resolve(orgId, alert.id, { decision, notes: this.draftNotes() || undefined })
      .subscribe({
        next: () => {
          this.busyAlertId.set(null);
          this.notesOpenFor.set(null);
          this.notifications.notify(
            'success',
            decision === 'CONFIRMED' ? 'Alert confirmed.' : 'Alert dismissed.',
          );
          this.resolved.emit();
        },
        error: (err) => {
          this.busyAlertId.set(null);
          this.notifications.notify(
            'error',
            isApiError(err) ? err.message : 'Could not resolve this alert.',
          );
        },
      });
  }
}
