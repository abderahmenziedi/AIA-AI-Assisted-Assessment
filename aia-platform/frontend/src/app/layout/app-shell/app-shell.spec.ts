import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';
import { OrgContextService } from '../../core/tenancy/org-context.service';
import { AppShell } from './app-shell';

describe('AppShell', () => {
  let fixture: ComponentFixture<AppShell>;
  const authenticated = signal(true);

  beforeEach(async () => {
    localStorage.removeItem('aia.sidebar');
    authenticated.set(true);
    await TestBed.configureTestingModule({
      imports: [AppShell],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        {
          provide: AuthService,
          useValue: {
            isAuthenticated: authenticated,
            currentUser: () => ({ fullName: 'Wael Benali' }),
            logout: () => Promise.resolve(),
          },
        },
        {
          provide: OrgContextService,
          useValue: { orgId: () => 'org', activeOrg: () => ({ id: 'org', name: 'Acadelys' }) },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(AppShell);
    fixture.detectChanges();
  });

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('renders the workspace sidebar with fully live navigation', () => {
    const sidebar = element().querySelector('.shell__sidebar');
    expect(sidebar).not.toBeNull();

    const links = Array.from(
      element().querySelectorAll<HTMLAnchorElement>('a.shell__nav-item'),
    ).map((link) => link.textContent?.trim());
    expect(links).toEqual([
      'Live Interviews',
      'Overview',
      'Jobs',
      'Question Bank',
      'Candidates',
      'Analytics',
      'Reports',
      'Skills',
      'Templates',
      'Settings',
    ]);

    // Every product area is built — no disabled "Soon" entries remain.
    expect(element().querySelectorAll('.shell__nav-item--soon').length).toBe(0);

    const hrefs = Array.from(
      element().querySelectorAll<HTMLAnchorElement>('a.shell__nav-item'),
    ).map((link) => link.getAttribute('href'));
    expect(hrefs).toContain('/recruiter/reports');
    expect(hrefs).toContain('/recruiter/templates');
    expect(hrefs).toContain('/recruiter/settings');
    expect(hrefs).toContain('/interviewer/interviews');
  });

  it('collapses the sidebar and persists the preference', () => {
    const toggle = element().querySelector<HTMLButtonElement>('.shell__sidebar-toggle');
    toggle!.click();
    fixture.detectChanges();

    expect(element().querySelector('.shell__sidebar--collapsed')).not.toBeNull();
    expect(localStorage.getItem('aia.sidebar')).toBe('collapsed');

    toggle!.click();
    fixture.detectChanges();
    expect(element().querySelector('.shell__sidebar--collapsed')).toBeNull();
    expect(localStorage.getItem('aia.sidebar')).toBe('expanded');
  });

  it('shows org context and the search affordance in the top bar', () => {
    expect(element().querySelector('.shell__org')?.textContent).toContain('Acadelys');
    const search = element().querySelector('.shell__search-btn');
    expect(search?.getAttribute('aria-label')).toContain('Ctrl+K');
  });

  it('renders brand-only chrome for unauthenticated surfaces', () => {
    authenticated.set(false);
    fixture.detectChanges();

    expect(element().querySelector('.shell__sidebar')).toBeNull();
    expect(element().querySelector('.shell__brand-name')?.textContent).toContain(
      'Acadelys Interview Automator',
    );
    expect(element().querySelector('aia-command-palette')).toBeNull();
  });
});
