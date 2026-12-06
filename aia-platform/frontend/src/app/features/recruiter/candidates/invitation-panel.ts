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
import { FormsModule } from '@angular/forms';
import { isApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { InvitationsApiService } from '../data/invitations.api';
import {
  ApplicationView,
  INVITATION_STATUS_BADGES,
  INVITATION_STATUS_LABELS,
  InvitationView,
  isInvitationActive,
} from '../data/candidate.models';

/**
 * Invitation lifecycle controls for one application: create (with
 * expiration choice), copy link, resend and revoke. The invitation link is
 * shown exactly once — right after create/resend — because the raw token
 * is never stored anywhere.
 */
@Component({
  selector: 'aia-invitation-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, FormsModule],
  templateUrl: './invitation-panel.html',
  styleUrl: './invitation-panel.scss',
})
export class InvitationPanel {
  private readonly invitationsApi = inject(InvitationsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);

  readonly application = input.required<ApplicationView>();
  /** Emitted after every successful lifecycle change so the parent reloads. */
  readonly changed = output<void>();

  readonly invitationLabels = INVITATION_STATUS_LABELS;
  readonly invitationBadges = INVITATION_STATUS_BADGES;
  readonly expiryOptions = [7, 14, 30] as const;

  readonly expiresInDays = signal<number | 'custom'>(7);
  readonly customDays = signal<number | null>(null);
  readonly busy = signal(false);
  readonly confirmingRevoke = signal(false);
  /** Fresh invitation returned by create/resend — the only link carrier. */
  readonly issued = signal<InvitationView | null>(null);
  readonly copied = signal(false);

  readonly invitation = computed(() => this.application().invitation);
  readonly hasActiveInvitation = computed(() => isInvitationActive(this.invitation()));
  readonly canInvite = computed(() => {
    const status = this.application().status;
    return (status === 'APPLIED' || status === 'INVITED') && !this.hasActiveInvitation();
  });

  private effectiveDays(): number | undefined {
    if (this.expiresInDays() === 'custom') {
      const days = this.customDays();
      return days && days >= 1 && days <= 90 ? days : undefined;
    }
    return this.expiresInDays() as number;
  }

  createInvitation(): void {
    this.run((orgId) =>
      this.invitationsApi.create(orgId, this.application().id, this.effectiveDays()),
    );
  }

  resend(): void {
    const invitation = this.invitation();
    if (invitation) {
      this.run((orgId) => this.invitationsApi.resend(orgId, invitation.id, this.effectiveDays()));
    }
  }

  revoke(): void {
    const invitation = this.invitation();
    if (!invitation) {
      return;
    }
    const orgId = this.orgContext.orgId();
    if (!orgId || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.invitationsApi.revoke(orgId, invitation.id).subscribe({
      next: () => {
        this.busy.set(false);
        this.confirmingRevoke.set(false);
        this.issued.set(null);
        this.notifications.notify('success', 'Invitation revoked. The link no longer works.');
        this.changed.emit();
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.confirmingRevoke.set(false);
        this.notifications.notify(
          'error',
          isApiError(error) ? error.message : 'The invitation could not be revoked.',
        );
      },
    });
  }

  async copyLink(): Promise<void> {
    const url = this.issued()?.invitationUrl;
    if (!url) {
      return;
    }
    try {
      await navigator.clipboard.writeText(url);
      this.copied.set(true);
      this.notifications.notify('success', 'Invitation link copied.');
      setTimeout(() => this.copied.set(false), 2500);
    } catch {
      this.notifications.notify('warning', 'Copy failed — select the link text manually.');
    }
  }

  private run(call: (orgId: string) => ReturnType<InvitationsApiService['create']>): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.busy()) {
      return;
    }
    this.busy.set(true);
    call(orgId).subscribe({
      next: (invitation) => {
        this.busy.set(false);
        this.issued.set(invitation);
        this.copied.set(false);
        this.changed.emit();
      },
      error: (error: unknown) => {
        this.busy.set(false);
        this.notifications.notify(
          'error',
          isApiError(error) ? error.message : 'The invitation could not be created.',
        );
      },
    });
  }
}
