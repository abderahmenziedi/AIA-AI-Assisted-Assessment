import { invitationTokenFrom } from './invitation-token';

describe('invitationTokenFrom', () => {
  const token = 'Xk3_qP9-LmN2oR7sT4uV8wYz0AbCdEfG';

  it('accepts a bare token', () => {
    expect(invitationTokenFrom(token)).toBe(token);
  });

  it('extracts the token from an invitation link', () => {
    expect(invitationTokenFrom(`https://aia.example/candidate/invitations/${token}`)).toBe(token);
  });

  it('ignores a query string, a fragment and trailing slashes', () => {
    expect(invitationTokenFrom(`https://aia.example/candidate/sessions/${token}/?from=mail#top`)).toBe(
      token,
    );
  });

  it('trims surrounding whitespace', () => {
    expect(invitationTokenFrom(`   ${token}  `)).toBe(token);
  });

  it('rejects empty and too-short input', () => {
    expect(invitationTokenFrom('')).toBeNull();
    expect(invitationTokenFrom('   ')).toBeNull();
    expect(invitationTokenFrom('https://aia.example/candidate/invitations/abc')).toBeNull();
  });

  it('rejects characters outside the base64url alphabet', () => {
    expect(invitationTokenFrom(`${token}!`)).toBeNull();
    expect(invitationTokenFrom(`https://aia.example/x/${token}=`)).toBeNull();
  });
});
