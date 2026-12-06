/**
 * Pulls the invitation token out of whatever the candidate pasted: the bare
 * token, or a full invitation or assessment link (with or without a query
 * string or trailing slash). Returns null when nothing token-shaped is found.
 *
 * Tokens are 32 random bytes encoded in base64url, so they are long and use
 * only the URL-safe alphabet; anything else is rejected before any request.
 */
export function invitationTokenFrom(input: string): string | null {
  const trimmed = input.trim();
  if (!trimmed) {
    return null;
  }
  const path = trimmed.split(/[?#]/)[0].replace(/\/+$/, '');
  const candidate = path.split('/').pop() ?? '';
  return /^[A-Za-z0-9_-]{20,}$/.test(candidate) ? candidate : null;
}
