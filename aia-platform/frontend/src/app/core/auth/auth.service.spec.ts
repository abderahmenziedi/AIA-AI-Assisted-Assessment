import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { environment } from '../../../environments/environment';
import { AuthResponse, CurrentUser } from './auth.models';
import { AuthService } from './auth.service';
import { TokenStore } from './token-store';

const BASE = environment.apiBaseUrl;

const AUTH_RESPONSE: AuthResponse = {
  accessToken: 'access-token-1',
  tokenType: 'Bearer',
  expiresInSeconds: 900,
  user: { id: 'u1', email: 'ada@example.com', fullName: 'Ada Lovelace', status: 'ACTIVE' },
};

const ME: CurrentUser = {
  id: 'u1',
  email: 'ada@example.com',
  fullName: 'Ada Lovelace',
  status: 'ACTIVE',
  organizations: [{ id: 'o1', name: "Ada's Workspace", role: 'OWNER' }],
};

/** Lets pending promise chains progress between HTTP flushes. */
function settle(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

describe('AuthService', () => {
  let service: AuthService;
  let tokenStore: TokenStore;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(AuthService);
    tokenStore = TestBed.inject(TokenStore);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  it('login stores the access token in memory and loads the current user', async () => {
    const pending = service.login('ada@example.com', 'password-10');

    const loginReq = httpMock.expectOne(`${BASE}/auth/login`);
    expect(loginReq.request.withCredentials).toBeTrue();
    loginReq.flush(AUTH_RESPONSE);
    await settle();

    httpMock.expectOne(`${BASE}/me`).flush(ME);
    await pending;

    expect(tokenStore.accessToken()).toBe('access-token-1');
    expect(service.currentUser()?.email).toBe('ada@example.com');
    expect(service.status()).toBe('authenticated');
  });

  it('restoreSession resumes from the refresh cookie and populates the user', async () => {
    const pending = service.restoreSession();

    httpMock.expectOne(`${BASE}/auth/refresh`).flush(AUTH_RESPONSE);
    await settle();
    httpMock.expectOne(`${BASE}/me`).flush(ME);
    await pending;

    expect(service.status()).toBe('authenticated');
    expect(service.currentUser()?.organizations[0].role).toBe('OWNER');
  });

  it('restoreSession falls back to guest when the refresh cookie is invalid', async () => {
    const pending = service.restoreSession();

    httpMock
      .expectOne(`${BASE}/auth/refresh`)
      .flush({ error: { code: 'INVALID_REFRESH_TOKEN' } }, { status: 401, statusText: 'Unauthorized' });
    await pending;

    expect(service.status()).toBe('guest');
    expect(service.currentUser()).toBeNull();
    expect(tokenStore.accessToken()).toBeNull();
  });

  it('concurrent refresh calls share one in-flight request (single-flight)', async () => {
    const first = service.refreshAccessToken();
    const second = service.refreshAccessToken();

    const requests = httpMock.match(`${BASE}/auth/refresh`);
    expect(requests.length).toBe(1);
    requests[0].flush(AUTH_RESPONSE);

    expect(await first).toBe('access-token-1');
    expect(await second).toBe('access-token-1');
  });

  it('logout clears local state even when the API call fails', async () => {
    tokenStore.set('stale-token');

    const pending = service.logout();
    httpMock
      .expectOne(`${BASE}/auth/logout`)
      .flush(null, { status: 500, statusText: 'Server Error' });
    await pending;

    expect(tokenStore.accessToken()).toBeNull();
    expect(service.status()).toBe('guest');
  });

  it('ssoProviders returns the providers advertised by the backend', async () => {
    const pending = service.ssoProviders();
    httpMock.expectOne(`${BASE}/auth/sso/providers`).flush(['google', 'microsoft']);
    await expectAsync(pending).toBeResolvedTo(['google', 'microsoft']);
  });

  it('ssoProviders surfaces an empty list when SSO is disabled', async () => {
    const pending = service.ssoProviders();
    httpMock.expectOne(`${BASE}/auth/sso/providers`).flush([]);
    await expectAsync(pending).toBeResolvedTo([]);
  });

  it('ssoAuthorizeUrl targets the backend origin (same as the SPA in production)', () => {
    expect(service.ssoAuthorizeUrl('google')).toBe(
      `${window.location.origin}/oauth2/authorization/google`,
    );
    expect(service.ssoAuthorizeUrl('microsoft')).toBe(
      `${window.location.origin}/oauth2/authorization/microsoft`,
    );
  });
});
