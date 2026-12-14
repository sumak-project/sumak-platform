import { afterEach, describe, expect, it, vi } from 'vitest';
import { firstNameFromToken, SignInFailure, signIn } from './session';
import { withFailover } from './failover';
import { isTelegramLink } from '../features/telegram/telegramLink';

const token = (claims: object) =>
  `h.${Buffer.from(JSON.stringify(claims)).toString('base64url')}.s`;

const CITIZEN = 'CITIZEN';
const confirmedInstitutionalRoles = [
  'SUPER_ADMINISTRATOR',
  'WORKS_AND_FINANCE_ADMINISTRATOR',
  'INCIDENTS_AND_COMPLAINTS_OPERATOR',
  'SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION',
  'SUPERADMIN',
  'OPERATOR',
];

const jwt = (roles?: string[]) =>
  token(roles === undefined ? {} : { realm_access: { roles } });
const tokenResponse = (accessToken: string, refreshToken?: string) =>
  new Response(JSON.stringify({ access_token: accessToken, refresh_token: refreshToken }), {
    status: 200,
    headers: { 'Content-Type': 'application/json' },
  });

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('firstNameFromToken', () => {
  it('reads given_name, then name', () => {
    expect(firstNameFromToken(token({ given_name: 'María José' }))).toBe('María');
    expect(firstNameFromToken(token({ name: 'Luis Pérez' }))).toBe('Luis');
  });

  it('returns null for missing claims or a malformed token', () => {
    expect(firstNameFromToken(token({}))).toBeNull();
    expect(firstNameFromToken('garbage')).toBeNull();
  });
});

describe('signIn citizen-only authorization', () => {
  it('accepts an explicit CITIZEN role and returns only the access token', async () => {
    const accessToken = jwt([CITIZEN]);
    const fetchMock = vi.fn().mockResolvedValue(tokenResponse(accessToken));
    vi.stubGlobal('fetch', fetchMock);

    await expect(signIn('https://kc.example', 'sumak', 'user', 'password')).resolves.toEqual({
      accessToken,
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toContain('/protocol/openid-connect/token');
  });

  it('accepts CITIZEN alongside confirmed institutional and local roles', async () => {
    const accessToken = jwt([...confirmedInstitutionalRoles, CITIZEN]);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(tokenResponse(accessToken)));

    await expect(signIn('https://kc.example', 'sumak', 'user', 'password')).resolves.toEqual({
      accessToken,
    });
  });

  it.each<[string, string[] | undefined]>([
    ['institutional roles only', confirmedInstitutionalRoles],
    ['unknown roles only', ['UNKNOWN_ROLE']],
    ['roles absent', undefined],
    ['roles empty', []],
  ])('refuses %s with the citizen-only error', async (_label, roles) => {
    const accessToken = jwt(roles);
    const fetchMock = vi.fn().mockResolvedValue(tokenResponse(accessToken));
    vi.stubGlobal('fetch', fetchMock);

    await expect(signIn('https://kc.example', 'sumak', 'user', 'password')).rejects.toMatchObject({
      code: 'error_citizen_only',
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('logs out a refused session with a POST form containing its refresh token', async () => {
    const refreshToken = 'refresh-token-value';
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(tokenResponse(jwt(confirmedInstitutionalRoles), refreshToken))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(signIn('https://kc.example', 'sumak', 'user', 'password')).rejects.toMatchObject({
      code: 'error_citizen_only',
    });

    expect(fetchMock).toHaveBeenCalledTimes(2);
    const [logoutUrl, logoutRequest] = fetchMock.mock.calls[1];
    expect(logoutUrl).toContain('/protocol/openid-connect/logout');
    expect(logoutRequest.method).toBe('POST');
    expect(logoutRequest.headers['Content-Type']).toBe('application/x-www-form-urlencoded');
    expect(logoutRequest.body).toContain(`refresh_token=${encodeURIComponent(refreshToken)}`);
  });

  it('logs out a malformed-token session when a refresh token is supplied', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(tokenResponse('not-a-jwt', 'refresh-token-value'))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetchMock);

    await expect(signIn('https://kc.example', 'sumak', 'user', 'password'))
      .rejects.toBeInstanceOf(SignInFailure);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchMock.mock.calls[0][0]).toContain('/protocol/openid-connect/token');
    expect(fetchMock.mock.calls[1][1].body).toContain('refresh_token=refresh-token-value');
  });

  it('does not fail over when logout is unreachable after citizen authorization refusal', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(tokenResponse(jwt(confirmedInstitutionalRoles), 'refresh-token-value'))
      .mockRejectedValueOnce(new Error('logout unavailable'));
    vi.stubGlobal('fetch', fetchMock);
    const run = vi.fn((baseUrl: string) => signIn(baseUrl, 'sumak', 'user', 'password'));

    await expect(withFailover(['https://kc-primary', 'https://kc-secondary'], run))
      .rejects.toMatchObject({ code: 'error_citizen_only' });
    expect(run).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});

describe('isTelegramLink', () => {
  it('accepts only Telegram links', () => {
    expect(isTelegramLink('https://t.me/bot?start=abc')).toBe(true);
    expect(isTelegramLink('tg://resolve?domain=bot')).toBe(true);
    expect(isTelegramLink('https://evil.example/t.me/')).toBe(false);
    expect(isTelegramLink('javascript:alert(1)')).toBe(false);
  });
});
