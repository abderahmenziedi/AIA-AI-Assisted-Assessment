/**
 * Authentication API contracts (mirror of the backend DTOs).
 * The refresh token never appears here: it lives in an HttpOnly cookie
 * that JavaScript cannot read.
 */

export interface AuthUser {
  /** Public ULID of the user. */
  id: string;
  email: string;
  fullName: string;
  status: 'ACTIVE' | 'SUSPENDED' | 'DISABLED';
}

export interface OrganizationSummary {
  /** Public ULID of the organization. */
  id: string;
  name: string;
  role: string;
}

/** Response of POST /auth/login, /auth/register and /auth/refresh. */
export interface AuthResponse {
  accessToken: string;
  tokenType: 'Bearer';
  expiresInSeconds: number;
  user: AuthUser;
}

/** Response of GET /me. */
export interface CurrentUser extends AuthUser {
  organizations: OrganizationSummary[];
}

export type AuthStatus = 'unknown' | 'authenticated' | 'guest';

/** Backend-registered SSO sign-in providers (B4). */
export type SsoProvider = 'google' | 'microsoft';
