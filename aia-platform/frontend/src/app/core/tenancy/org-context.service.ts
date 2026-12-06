import { Injectable, computed, inject } from '@angular/core';
import { AuthService } from '../auth/auth.service';
import { OrganizationSummary } from '../auth/auth.models';

/**
 * Active-organization context (architecture doc §9.1 core/tenancy).
 *
 * The active organization is derived from the authenticated user's
 * memberships — never from anything a request could tamper with. With the
 * current single-organization onboarding the first membership is active;
 * an explicit switcher arrives when multi-org membership becomes a flow.
 */
@Injectable({ providedIn: 'root' })
export class OrgContextService {
  private readonly auth = inject(AuthService);

  /** The active organization, or null while unauthenticated. */
  readonly activeOrg = computed<OrganizationSummary | null>(
    () => this.auth.currentUser()?.organizations[0] ?? null,
  );

  /** Public ULID of the active organization, or null. */
  readonly orgId = computed(() => this.activeOrg()?.id ?? null);
}
