import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { signal } from '@angular/core';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { AuthService } from '../../../core/auth/auth.service';
import { CurrentUser } from '../../../core/auth/auth.models';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { MemberView } from '../data/organization.models';
import { SettingsPage } from './settings-page';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';

function user(role: string): CurrentUser {
  return {
    id: '01USRAAAAAAAAAAAAAAAAAAAAA',
    email: 'wael@acadelys.com',
    fullName: 'Wael Benali',
    status: 'ACTIVE',
    organizations: [{ id: ORG, name: 'Acadelys', role }],
  };
}

function member(overrides: Partial<MemberView> = {}): MemberView {
  return {
    userId: '01USRAAAAAAAAAAAAAAAAAAAAA',
    fullName: 'Wael Benali',
    email: 'wael@acadelys.com',
    role: 'OWNER',
    status: 'ACTIVE',
    joinedAt: '2026-01-15T09:00:00',
    ...overrides,
  };
}

describe('SettingsPage', () => {
  let fixture: ComponentFixture<SettingsPage>;
  let httpMock: HttpTestingController;
  let restoreSession: jasmine.Spy;

  async function setup(role = 'OWNER'): Promise<void> {
    restoreSession = jasmine.createSpy('restoreSession').and.resolveTo();
    await TestBed.configureTestingModule({
      imports: [SettingsPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        {
          provide: AuthService,
          useValue: {
            currentUser: signal(user(role)),
            restoreSession,
            logout: () => Promise.resolve(),
          },
        },
        {
          provide: OrgContextService,
          useValue: {
            orgId: () => ORG,
            activeOrg: () => ({ id: ORG, name: 'Acadelys', role }),
          },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(SettingsPage);
  }

  afterEach(() => httpMock.verify());

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function flushData(members: MemberView[] = [member()]): void {
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/members`).flush(members);
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/ai/status`)
      .flush({ enabled: true, model: 'gpt-4o-mini' });
    fixture.detectChanges();
  }

  it('renders all five sections with the organization, members, AI and account data', async () => {
    await setup();
    flushData();

    const text = element().textContent ?? '';
    expect(text).toContain('Organization');
    expect(text).toContain('Acadelys');
    expect(text).toContain('Members');
    expect(text).toContain('wael@acadelys.com');
    expect(text).toContain('Owner');
    expect(text).toContain('AI assistance');
    expect(text).toContain('Enabled');
    expect(text).toContain('gpt-4o-mini');
    expect(text).toContain('Account');
    expect(text).toContain('Wael Benali');
    expect(text).toContain('Appearance');
    expect(element().querySelectorAll('input[name="theme-preference"]').length).toBe(3);
  });

  it('enables the rename form for owners and saves through PATCH', async () => {
    await setup('OWNER');
    flushData();

    const input = element().querySelector<HTMLInputElement>('input[aria-label="Organization name"]')!;
    expect(input.disabled).toBeFalse();

    input.value = 'Acadelys Labs';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const save = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Save',
    )!;
    expect(save.disabled).toBeFalse();
    save.click();
    fixture.detectChanges();

    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}`);
    expect(request.request.method).toBe('PATCH');
    expect(request.request.body).toEqual({ name: 'Acadelys Labs' });
    request.flush({ id: ORG, name: 'Acadelys Labs', slug: 'acadelys' });
    fixture.detectChanges();
    await fixture.whenStable();

    expect(restoreSession).toHaveBeenCalled();
  });

  it('explains the 403 when a rename is rejected by permissions', async () => {
    await setup('OWNER');
    flushData();

    const input = element().querySelector<HTMLInputElement>('input[aria-label="Organization name"]')!;
    input.value = 'New name';
    input.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const save = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Save',
    )!;
    save.click();
    fixture.detectChanges();

    httpMock.expectOne(`${BASE}/orgs/${ORG}`).flush(
      { error: { code: 'FORBIDDEN', message: 'Missing permission' } },
      { status: 403, statusText: 'Forbidden' },
    );
    fixture.detectChanges();

    expect(element().textContent).toContain('Only owners and admins can rename the organization.');
  });

  it('hides the rename form for recruiters and explains why', async () => {
    await setup('RECRUITER');
    flushData();

    expect(element().querySelector('input[aria-label="Organization name"]')).toBeNull();
    expect(element().textContent).toContain('Only owners and admins can rename the organization.');
  });

  it('shows the members error state with retry', async () => {
    await setup();
    fixture.detectChanges();
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/members`)
      .flush({ message: 'boom' }, { status: 500, statusText: 'Server Error' });
    httpMock
      .expectOne(`${BASE}/orgs/${ORG}/ai/status`)
      .flush({ enabled: false, model: '' });
    fixture.detectChanges();

    expect(element().textContent).toContain('Members unavailable');
    const retry = Array.from(element().querySelectorAll<HTMLButtonElement>('button')).find(
      (button) => button.textContent?.trim() === 'Try again',
    )!;
    retry.click();
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/members`).flush([member()]);
    fixture.detectChanges();
    expect(element().textContent).toContain('Wael Benali');
  });

  it('shows the disabled AI state honestly', async () => {
    await setup();
    fixture.detectChanges();
    httpMock.expectOne(`${BASE}/orgs/${ORG}/members`).flush([]);
    httpMock.expectOne(`${BASE}/orgs/${ORG}/ai/status`).flush({ enabled: false, model: '' });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Disabled');
    expect(text).toContain('configured by the platform administrator');
  });

  it('shows the members empty state', async () => {
    await setup();
    flushData([]);

    expect(element().textContent).toContain('No members found');
  });
});
