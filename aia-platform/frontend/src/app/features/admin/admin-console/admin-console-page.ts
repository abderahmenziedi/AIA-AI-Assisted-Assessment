import { DatePipe, TitleCasePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { isApiError } from '../../../core/http/api-error.model';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { OrganizationApiService } from '../../recruiter/data/organization.api';
import {
  MemberView,
  ORG_ROLE_BADGES,
  ORG_ROLE_LABELS,
} from '../../recruiter/data/organization.models';
import { AuditApiService } from '../data/audit.api';
import { AuditEntry, auditActionLabel } from '../data/audit.models';

/**
 * Admin console: the organization's members and roles, and its audit trail.
 * Both reads are permission-checked by the server (MEMBER_READ and
 * AUDIT_READ). The console never shows metadata or internal identifiers: an
 * audit row is the action, the actor's name, the object and the time.
 */
@Component({
  selector: 'aia-admin-console-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, TitleCasePipe],
  templateUrl: './admin-console-page.html',
  styleUrl: './admin-console-page.scss',
})
export class AdminConsolePage implements OnInit {
  private readonly orgContext = inject(OrgContextService);
  private readonly organizationApi = inject(OrganizationApiService);
  private readonly auditApi = inject(AuditApiService);
  private readonly destroyRef = inject(DestroyRef);

  readonly orgName = computed(() => this.orgContext.activeOrg()?.name ?? 'your workspace');

  // ---- Members -------------------------------------------------------------
  readonly membersLoading = signal(true);
  readonly membersError = signal<string | null>(null);
  readonly members = signal<MemberView[]>([]);

  // ---- Audit trail -----------------------------------------------------------
  readonly auditLoading = signal(true);
  readonly auditError = signal<string | null>(null);
  readonly auditDenied = signal(false);
  readonly entries = signal<AuditEntry[]>([]);

  ngOnInit(): void {
    this.loadMembers();
    this.loadAudit();
  }

  loadMembers(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.membersLoading.set(false);
      this.membersError.set('No active workspace. Sign in again to continue.');
      return;
    }
    this.membersLoading.set(true);
    this.membersError.set(null);
    this.organizationApi
      .members(orgId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (rows) => {
          this.members.set(rows);
          this.membersLoading.set(false);
        },
        error: () => {
          this.membersError.set('The member list could not be loaded. Try again.');
          this.membersLoading.set(false);
        },
      });
  }

  loadAudit(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.auditLoading.set(false);
      return;
    }
    this.auditLoading.set(true);
    this.auditError.set(null);
    this.auditDenied.set(false);
    this.auditApi
      .recent(orgId, 50)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (rows) => {
          this.entries.set(rows);
          this.auditLoading.set(false);
        },
        error: (error: unknown) => {
          this.auditLoading.set(false);
          if (isApiError(error) && error.status === 403) {
            this.auditDenied.set(true);
            return;
          }
          this.auditError.set('The audit trail could not be loaded. Try again.');
        },
      });
  }

  actionLabel(action: string): string {
    return auditActionLabel(action);
  }

  /** Actors without a name: candidates act without an account, the rest are system jobs. */
  anonymousActorLabel(actorType: string): string {
    return actorType === 'ANONYMOUS' ? 'Candidate (no account)' : 'System';
  }

  roleLabel(role: string): string {
    return ORG_ROLE_LABELS[role] ?? role;
  }

  roleBadge(role: string): string {
    return ORG_ROLE_BADGES[role] ?? '';
  }
}
