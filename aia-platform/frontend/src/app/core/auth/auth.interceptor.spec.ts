import { TestBed } from '@angular/core/testing';
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { authInterceptor } from './auth.interceptor';
import { AuthService } from './auth.service';
import { TokenStore } from './token-store';

const BASE = environment.apiBaseUrl;

function settle(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

describe('authInterceptor', () => {
  let http: HttpClient;
  let httpMock: HttpTestingController;
  let tokenStore: TokenStore;
  let authService: AuthService;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        provideRouter([]),
      ],
    });
    http = TestBed.inject(HttpClient);
    httpMock = TestBed.inject(HttpTestingController);
    tokenStore = TestBed.inject(TokenStore);
    authService = TestBed.inject(AuthService);
  });

  afterEach(() => httpMock.verify());

  it('attaches the Bearer token to API requests', async () => {
    tokenStore.set('token-abc');

    const pending = firstValueFrom(http.get(`${BASE}/orgs/x/members`));
    const request = httpMock.expectOne(`${BASE}/orgs/x/members`);

    expect(request.request.headers.get('Authorization')).toBe('Bearer token-abc');
    request.flush([]);
    await pending;
  });

  it('does not attach the token to auth endpoints', async () => {
    tokenStore.set('token-abc');

    const pending = firstValueFrom(http.post(`${BASE}/auth/refresh`, null));
    const request = httpMock.expectOne(`${BASE}/auth/refresh`);

    expect(request.request.headers.has('Authorization')).toBeFalse();
    request.flush({});
    await pending;
  });

  it('on a 401 it refreshes once and retries the request with the new token', async () => {
    tokenStore.set('expired-token');

    const pending = firstValueFrom(http.get(`${BASE}/me`));
    httpMock
      .expectOne(`${BASE}/me`)
      .flush(null, { status: 401, statusText: 'Unauthorized' });
    await settle();

    httpMock.expectOne(`${BASE}/auth/refresh`).flush({
      accessToken: 'fresh-token',
      tokenType: 'Bearer',
      expiresInSeconds: 900,
      user: { id: 'u1', email: 'a@b.c', fullName: 'A', status: 'ACTIVE' },
    });
    await settle();

    const retried = httpMock.expectOne(`${BASE}/me`);
    expect(retried.request.headers.get('Authorization')).toBe('Bearer fresh-token');
    retried.flush({ id: 'u1' });

    expect(await pending).toEqual({ id: 'u1' });
  });

  it('when the refresh fails the session is cleared and no retry loop occurs', async () => {
    tokenStore.set('expired-token');
    spyOn(authService, 'clearSession').and.callThrough();

    const pending = firstValueFrom(http.get(`${BASE}/me`)).catch((error: unknown) => error);
    httpMock.expectOne(`${BASE}/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await settle();

    httpMock
      .expectOne(`${BASE}/auth/refresh`)
      .flush(null, { status: 401, statusText: 'Unauthorized' });
    await pending;

    expect(authService.clearSession).toHaveBeenCalled();
    // No additional requests were fired (verify() in afterEach confirms).
  });
});
