import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ActivatedRoute, Router, convertToParamMap, provideRouter } from '@angular/router';
import { environment } from '../../../../environments/environment';
import { apiErrorInterceptor } from '../../../core/interceptors/api-error.interceptor';
import { PublicInvitation } from '../data/public-invitation.api';
import { CandidateInvitationPage } from './invitation-page';

const BASE = environment.apiBaseUrl;
const TOKEN = 'raw-test-token';

function publicInvitation(overrides: Partial<PublicInvitation> = {}): PublicInvitation {
  return {
    status: 'SENT',
    organizationName: 'Acadelys',
    jobTitle: 'Senior Backend Engineer',
    candidateName: 'Jane Doe',
    expiresAt: '2099-09-15T00:00:00',
    assessment: { stepCount: 5, totalDurationSec: 3600 },
    ...overrides,
  };
}

describe('CandidateInvitationPage', () => {
  let fixture: ComponentFixture<CandidateInvitationPage>;
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [CandidateInvitationPage],
      providers: [
        provideHttpClient(withInterceptors([apiErrorInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: convertToParamMap({ token: TOKEN }) } },
        },
      ],
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(CandidateInvitationPage);
  });

  afterEach(() => {
    // The live-room lookup runs in accepted/used states; "no room" (404) is the default answer.
    httpMock
      .match(`${BASE}/candidate/live-interviews/current`)
      .forEach((request) => request.flush({}, { status: 404, statusText: 'Not Found' }));
    httpMock.verify();
  });

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function resolveRequest() {
    return httpMock.expectOne(`${BASE}/candidate/invitations/${TOKEN}`);
  }

  it('shows a loading state, then the full invitation summary', () => {
    fixture.detectChanges();
    expect(element().textContent).toContain('Verifying your invitation');

    resolveRequest().flush(publicInvitation());
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('Senior Backend Engineer');
    expect(text).toContain('Acadelys');
    expect(text).toContain('Jane Doe');
    expect(text).toContain('60 minutes');
    expect(text).toContain('5');
    expect(text).toContain('Accept invitation');
    expect(text).toContain('Before you begin');
  });

  it('accepts the invitation and offers the assessment handoff when ready', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation());
    fixture.detectChanges();

    (element().querySelector('.cinv__cta') as HTMLButtonElement).click();
    const accept = httpMock.expectOne(`${BASE}/candidate/invitations/${TOKEN}/accept`);
    expect(accept.request.method).toBe('POST');
    accept.flush({
      jobTitle: 'Senior Backend Engineer',
      organizationName: 'Acadelys',
      assessmentReady: true,
    });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain("You're all set");
    expect(text).toContain('Senior Backend Engineer');
    expect(text).toContain('Continue to your assessment');

    const router = TestBed.inject(Router);
    const navigate = spyOn(router, 'navigate').and.resolveTo(true);
    const cta = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Continue to your assessment'),
    );
    cta!.click();
    expect(navigate).toHaveBeenCalledWith(['/candidate/sessions', TOKEN]);
  });

  it('keeps the wait message when the assessment is not ready yet', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation());
    fixture.detectChanges();

    (element().querySelector('.cinv__cta') as HTMLButtonElement).click();
    httpMock.expectOne(`${BASE}/candidate/invitations/${TOKEN}/accept`).flush({
      jobTitle: 'Senior Backend Engineer',
      organizationName: 'Acadelys',
      assessmentReady: false,
    });
    fixture.detectChanges();

    const text = element().textContent ?? '';
    expect(text).toContain('You will be contacted when your assessment is ready');
    expect(text).not.toContain('Continue to your assessment');
  });

  it('shows the expired state without leaking internals', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation({ status: 'EXPIRED', assessment: null }));
    fixture.detectChanges();

    expect(element().textContent).toContain('This invitation has expired.');
    expect(element().querySelector('.cinv__cta')).toBeNull();
  });

  it('shows the revoked and already-used states', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation({ status: 'REVOKED' }));
    fixture.detectChanges();
    expect(element().textContent).toContain('This invitation is no longer active.');

    fixture.componentInstance.load();
    resolveRequest().flush(publicInvitation({ status: 'CONSUMED' }));
    fixture.detectChanges();
    expect(element().textContent).toContain('This invitation has already been used.');
  });

  it('shows a neutral not-available state for unknown tokens', () => {
    fixture.detectChanges();
    resolveRequest().flush(
      { error: { code: 'NOT_FOUND', message: 'Not found' } },
      { status: 404, statusText: 'Not Found' },
    );
    fixture.detectChanges();

    expect(element().textContent).toContain('That invitation is not available.');
  });

  it('offers retry on network errors', () => {
    fixture.detectChanges();
    resolveRequest().error(new ProgressEvent('error'));
    fixture.detectChanges();

    expect(element().textContent).toContain('Unable to verify this invitation.');
    const retry = Array.from(element().querySelectorAll('button')).find((button) =>
      button.textContent?.includes('Try again'),
    );
    retry!.click();
    resolveRequest().flush(publicInvitation());
    fixture.detectChanges();
    expect(element().textContent).toContain('Accept invitation');
  });

  it('maps acceptance conflicts to their terminal states', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation());
    fixture.detectChanges();

    (element().querySelector('.cinv__cta') as HTMLButtonElement).click();
    httpMock.expectOne(`${BASE}/candidate/invitations/${TOKEN}/accept`).flush(
      { error: { code: 'INVITATION_ALREADY_USED', message: 'Already used' } },
      { status: 410, statusText: 'Gone' },
    );
    fixture.detectChanges();

    expect(element().textContent).toContain('This invitation has already been used.');
  });

  it('offers to join the live room when the recruiter has opened it', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation({ status: 'CONSUMED' }));
    httpMock
      .expectOne(`${BASE}/candidate/live-interviews/current`)
      .flush({ interviewId: 'room-1', status: 'LOBBY', durationMinutes: 30 });
    fixture.detectChanges();

    expect(element().textContent).toContain('Join live interview');
  });

  it('says the room is scheduled, not joinable, before the lobby opens', () => {
    fixture.detectChanges();
    resolveRequest().flush(publicInvitation({ status: 'CONSUMED' }));
    httpMock
      .expectOne(`${BASE}/candidate/live-interviews/current`)
      .flush({ interviewId: 'room-1', status: 'SCHEDULED', durationMinutes: 30 });
    fixture.detectChanges();

    expect(element().textContent).toContain('Your live interview is scheduled');
    expect(element().textContent).not.toContain('Join live interview');
  });
});
