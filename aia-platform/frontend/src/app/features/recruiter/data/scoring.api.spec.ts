import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../../environments/environment';
import { ScoringApiService } from './scoring.api';

const BASE = environment.apiBaseUrl;
const ORG = '01HZZZZZZZZZZZZZZZZZZZZZZZ';
const APP = '01APPAAAAAAAAAAAAAAAAAAAAA';

describe('ScoringApiService', () => {
  let api: ScoringApiService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(ScoringApiService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  it('reads the latest score of an application', () => {
    api.getScore(ORG, APP).subscribe();
    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`);
    expect(request.request.method).toBe('GET');
    request.flush({ state: 'NOT_STARTED' });
  });

  it('calculates the first score with an empty POST', () => {
    api.calculate(ORG, APP).subscribe();
    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score`);
    expect(request.request.method).toBe('POST');
    request.flush({ state: 'COMPLETED' });
  });

  it('recalculates with explicit, attributed penalties only', () => {
    api
      .recalculate(ORG, APP, { penalties: [{ reason: 'Invalid submission', points: 10 }] })
      .subscribe();
    const request = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/score/recalculate`,
    );
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({
      penalties: [{ reason: 'Invalid submission', points: 10 }],
    });
    request.flush({ state: 'COMPLETED' });
  });

  it('loads the evidence drill-down', () => {
    api.getEvidence(ORG, APP).subscribe();
    const request = httpMock.expectOne(`${BASE}/orgs/${ORG}/applications/${APP}/score/evidence`);
    expect(request.request.method).toBe('GET');
    request.flush({ resultId: 'R1', questions: [] });
  });

  it('saves a manual rubric evaluation for one question', () => {
    api
      .submitManualEvaluation(ORG, APP, 'Q1', {
        criteria: [{ id: 'correctness', score: 8, note: 'Good' }],
        overallNote: 'Solid',
      })
      .subscribe();
    const request = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/questions/Q1/manual-evaluation`,
    );
    expect(request.request.method).toBe('PUT');
    expect(request.request.body.criteria[0].id).toBe('correctness');
    request.flush({ evaluationId: 'E1' });
  });

  it('records a verdict override with its mandatory reason', () => {
    api.override(ORG, APP, { verdict: 'HIRE', reason: 'Strong referral' }).subscribe();
    const request = httpMock.expectOne(
      `${BASE}/orgs/${ORG}/applications/${APP}/score/override`,
    );
    expect(request.request.method).toBe('POST');
    expect(request.request.body).toEqual({ verdict: 'HIRE', reason: 'Strong referral' });
    request.flush({ state: 'COMPLETED' });
  });
});
