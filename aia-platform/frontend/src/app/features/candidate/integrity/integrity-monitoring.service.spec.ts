import { TestBed } from '@angular/core/testing';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { HttpTestingController } from '@angular/common/http/testing';
import { provideHttpClient } from '@angular/common/http';
import { environment } from '../../../../environments/environment';
import { IntegrityMonitoringService } from './integrity-monitoring.service';

const BASE = environment.apiBaseUrl;
const TOKEN = 'raw-session-token';

describe('IntegrityMonitoringService', () => {
  let service: IntegrityMonitoringService;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(IntegrityMonitoringService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    service.stop();
    httpMock.verify();
  });

  it('activates monitoring and batches queued signals on flush', () => {
    service.start(TOKEN, () => 1);

    // status probe decides whether monitoring is active
    const statusReq = httpMock.expectOne(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-status`,
    );
    expect(statusReq.request.method).toBe('GET');
    statusReq.flush({ monitoringActive: true });

    service.record('PASTE', 1);
    service.record('WINDOW_BLUR', 2);
    service.flushPending();

    const reqs = httpMock.match(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-signals`,
    );
    expect(reqs.length).toBe(1);
    expect(reqs[0].request.method).toBe('POST');
    expect(reqs[0].request.body).toEqual({
      signals: [
        jasmine.objectContaining({ type: 'PASTE', stepOrder: 1 }),
        jasmine.objectContaining({ type: 'WINDOW_BLUR', stepOrder: 2 }),
      ],
    });
    reqs[0].flush(null);
  });

  it('does not send anything when monitoring is inactive', () => {
    service.start(TOKEN, () => null);
    const statusReq = httpMock.expectOne(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-status`,
    );
    statusReq.flush({ monitoringActive: false });

    service.record('COPY', 1);
    httpMock.expectNone(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-signals`,
    );
  });

  it('never starts monitoring when the status probe fails', () => {
    service.start(TOKEN, () => null);
    const statusReq = httpMock.expectOne(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-status`,
    );
    statusReq.error(new ErrorEvent('network'), { status: 500 });

    service.record('PASTE');
    httpMock.expectNone(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-signals`,
    );
  });

  it('clears the queue on stop without sending after token removal', () => {
    service.start(TOKEN, () => 1);
    const statusReq = httpMock.expectOne(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-status`,
    );
    statusReq.flush({ monitoringActive: true });

    service.stop();
    service.record('PASTE');
    service.flushPending();
    httpMock.expectNone(
      `${BASE}/candidate/sessions/${encodeURIComponent(TOKEN)}/integrity-signals`,
    );
  });
});
