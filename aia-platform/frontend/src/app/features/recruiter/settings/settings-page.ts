import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { Router } from '@angular/router';
import { AuthService } from '../../../core/auth/auth.service';
import { isApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { ThemePreference, ThemeService } from '../../../core/services/theme.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { AiApiService } from '../data/ai.api';
import { AiStatusView } from '../data/ai.models';
import { OrganizationApiService } from '../data/organization.api';
import { MemberView, ORG_ROLE_BADGES, ORG_ROLE_LABELS } from '../data/organization.models';

/** Roles allowed to rename the organization (ORGANIZATION_MANAGE). */
const ORG_MANAGE_ROLES = ['OWNER', 'ADMIN'];

/**
 * Workspace settings (P14): organization identity (rename for
 * owners/admins), the read-only member roster, the AI assistance status
 * (platform-configured, advisory-only), the signed-in account and the
 * color theme preference. Every section degrades honestly on failure.
 */
@Component({
  selector: 'aia-settings-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './settings-page.html',
  styleUrl: './settings-page.scss',
})
export class SettingsPage implements OnInit {
  protected readonly auth = inject(AuthService);
  protected readonly theme = inject(ThemeService);
  private readonly router = inject(Router);
  private readonly orgContext = inject(OrgContextService);
  private readonly organizationApi = inject(OrganizationApiService);
  private readonly aiApi = inject(AiApiService);
  private readonly notifications = inject(NotificationService);

  readonly roleLabels = ORG_ROLE_LABELS;
  readonly roleBadges = ORG_ROLE_BADGES;

  // ---- Organization --------------------------------------------------------
  readonly orgName = signal('');
  readonly savingOrg = signal(false);
  readonly orgError = signal<string | null>(null);

  readonly activeOrg = computed(() => this.orgContext.activeOrg());

  /** The current user's role in the active organization (from /me). */
  readonly currentRole = computed(() => this.activeOrg()?.role ?? null);
  readonly canManageOrg = computed(() => {
    const role = this.currentRole();
    return role !== null && ORG_MANAGE_ROLES.includes(role);
  });

  // ---- Members --------------------------------------------------------------
  readonly membersLoading = signal(true);
  readonly membersError = signal<string | null>(null);
  readonly members = signal<MemberView[]>([]);

  // ---- AI assistance ---------------------------------------------------------
  readonly aiLoading = signal(true);
  readonly aiStatus = signal<AiStatusView | null>(null);
  readonly aiFailed = signal(false);

  // ---- Appearance -------------------------------------------------------------
  readonly themeOptions: { value: ThemePreference; label: string }[] = [
    { value: 'light', label: 'Light' },
    { value: 'dark', label: 'Dark' },
    { value: 'system', label: 'System' },
  ];

  ngOnInit(): void {
    this.orgName.set(this.activeOrg()?.name ?? '');
    this.loadMembers();
    this.loadAiStatus();
  }

  // ---- Organization --------------------------------------------------------

  renameOrg(): void {
    const orgId = this.orgContext.orgId();
    const name = this.orgName().trim();
    if (!orgId || !this.canManageOrg() || name.length < 2 || this.savingOrg()) {
      return;
    }
    this.savingOrg.set(true);
    this.orgError.set(null);
    this.organizationApi.rename(orgId, name).subscribe({
      next: async (organization) => {
        this.savingOrg.set(false);
        this.orgName.set(organization.name);
        this.notifications.notify('success', 'Organization renamed.');
        // Refresh /me so the new name propagates to the shell and context.
        await this.auth.restoreSession();
      },
      error: (response: unknown) => {
        this.savingOrg.set(false);
        this.orgError.set(
          isApiError(response) && response.status === 403
            ? 'Only owners and admins can rename the organization.'
            : 'The organization could not be renamed. Try again.',
        );
      },
    });
  }

  // ---- Members ---------------------------------------------------------------

  loadMembers(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.membersError.set('No active organization.');
      this.membersLoading.set(false);
      return;
    }
    this.membersLoading.set(true);
    this.membersError.set(null);
    this.organizationApi.members(orgId).subscribe({
      next: (members) => {
        this.members.set(members);
        this.membersLoading.set(false);
      },
      error: () => {
        this.membersError.set('The member list could not be loaded.');
        this.membersLoading.set(false);
      },
    });
  }

  roleLabel(role: string): string {
    return this.roleLabels[role] ?? role;
  }

  roleBadge(role: string): string {
    return this.roleBadges[role] ?? 'rc-badge--draft';
  }

  // ---- AI assistance -----------------------------------------------------------

  loadAiStatus(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.aiFailed.set(true);
      this.aiLoading.set(false);
      return;
    }
    this.aiLoading.set(true);
    this.aiFailed.set(false);
    this.aiApi.status(orgId).subscribe({
      next: (status) => {
        this.aiStatus.set(status);
        this.aiLoading.set(false);
      },
      error: () => {
        this.aiStatus.set(null);
        this.aiFailed.set(true);
        this.aiLoading.set(false);
      },
    });
  }

  // ---- Account ------------------------------------------------------------------

  async signOut(): Promise<void> {
    await this.auth.logout();
    await this.router.navigate(['/auth/login']);
  }
}
