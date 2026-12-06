import { ChangeDetectionStrategy, Component, computed, effect, inject, signal } from '@angular/core';
import {
  NavigationEnd,
  Router,
  RouterLink,
  RouterLinkActive,
  RouterOutlet,
} from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { filter } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import { NotificationService } from '../../core/services/notification.service';
import { ThemeService } from '../../core/services/theme.service';
import { OrgContextService } from '../../core/tenancy/org-context.service';
import { AiaIcon, AiaIconName } from '../../shared/ui/icon/icon';
import { CommandPalette } from '../../shared/ui/command-palette/command-palette';
import { CommandPaletteService } from '../../shared/ui/command-palette/command-palette.service';

interface NavItem {
  label: string;
  icon: AiaIconName;
  /** Route for live items; omitted for honest "coming soon" entries. */
  link?: string;
  soon?: boolean;
}

interface NavGroup {
  label: string;
  items: NavItem[];
}

const SIDEBAR_KEY = 'aia.sidebar';

/** Routes that must never show the recruiter workspace chrome. */
function isPublicSurface(url: string): boolean {
  return url.startsWith('/candidate/invitations/') || url.startsWith('/candidate/sessions/');
}

/** Print-optimized surfaces render with no chrome at all (not even the top bar). */
function isPrintSurface(url: string): boolean {
  return /^\/recruiter\/applications\/[^/]+\/report/.test(url);
}

/**
 * AIA workspace shell (design system phase, architecture doc §21).
 *
 * Authenticated users get the workspace chrome: a collapsible left sidebar
 * (primary navigation), a minimal top bar (org context, search, theme,
 * session) and the global command palette. Unauthenticated surfaces (auth
 * pages) render brand-only chrome. Unimplemented product areas are shown as
 * explicitly disabled "Soon" entries — never as fake operational features.
 */
@Component({
  selector: 'aia-app-shell',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, AiaIcon, CommandPalette],
  templateUrl: './app-shell.html',
  styleUrl: './app-shell.scss',
})
export class AppShell {
  protected readonly theme = inject(ThemeService);
  protected readonly notificationService = inject(NotificationService);
  protected readonly authService = inject(AuthService);
  protected readonly orgContext = inject(OrgContextService);
  protected readonly palette = inject(CommandPaletteService);
  private readonly router = inject(Router);

  /** Icon-rail mode, persisted per user preference. */
  protected readonly collapsed = signal(localStorage.getItem(SIDEBAR_KEY) === 'collapsed');
  /** Slide-over navigation on small screens. */
  protected readonly mobileNavOpen = signal(false);
  /**
   * Public candidate surfaces (invitation landing) always get brand-only
   * chrome — no recruiter sidebar, even when a recruiter happens to be
   * signed in on the same browser.
   */
  protected readonly publicSurface = signal(isPublicSurface(this.router.url));
  /** Bare surface (printable reports): no sidebar, no top bar. */
  protected readonly printSurface = signal(isPrintSurface(this.router.url));

  /** Full workspace chrome: authenticated AND not on a public surface. */
  protected readonly workspaceChrome = computed(
    () => this.authService.isAuthenticated() && !this.publicSurface() && !this.printSurface(),
  );

  protected readonly navGroups: NavGroup[] = [
    {
      label: 'Workspace',
      items: [
        { label: 'Live Interviews', icon: 'live', link: '/interviewer/interviews' },
        { label: 'Overview', icon: 'overview', link: '/recruiter/overview' },
        { label: 'Jobs', icon: 'jobs', link: '/recruiter/jobs' },
        { label: 'Question Bank', icon: 'questions', link: '/recruiter/questions' },
        { label: 'Candidates', icon: 'candidates', link: '/recruiter/candidates' },
        { label: 'Analytics', icon: 'analytics', link: '/recruiter/analytics' },
        { label: 'Reports', icon: 'reports', link: '/recruiter/reports' },
      ],
    },
    {
      label: 'Library',
      items: [
        { label: 'Skills', icon: 'skills', link: '/recruiter/skills' },
        { label: 'Templates', icon: 'templates', link: '/recruiter/templates' },
      ],
    },
  ];

  protected readonly bottomItems: NavItem[] = [
    { label: 'Settings', icon: 'settings', link: '/recruiter/settings' },
  ];

  constructor() {
    effect(() => {
      localStorage.setItem(SIDEBAR_KEY, this.collapsed() ? 'collapsed' : 'expanded');
    });

    // Any navigation dismisses the mobile slide-over and re-evaluates
    // whether we are on a public (brand-only) surface.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(),
      )
      .subscribe((event) => {
        this.mobileNavOpen.set(false);
        this.publicSurface.set(isPublicSurface((event as NavigationEnd).urlAfterRedirects));
        this.printSurface.set(isPrintSurface((event as NavigationEnd).urlAfterRedirects));
      });
  }

  protected toggleSidebar(): void {
    this.collapsed.update((value) => !value);
  }

  protected async signOut(): Promise<void> {
    await this.authService.logout();
    await this.router.navigate(['/auth/login']);
  }
}
