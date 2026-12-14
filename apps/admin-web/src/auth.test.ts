import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  AuthFailure, beginLogin, clearRedirectAttempt, completeLogin, hasStoredSession, logout,
  markRedirectAttempt, recentRedirectAttempt, refreshTokens, takeCallback,
} from './auth';
import type { RuntimeConfig } from './runtimeConfig';

const cfg: RuntimeConfig = { firebase: null, realm: 'sumak-test', clientId: 'sumak-test-cli', authUrl: 'https://id.invalid' };
const assign = vi.fn();
const granted = (extra: object = {}) =>
  new Response(JSON.stringify({ access_token: 'access', refresh_token: 'renew', id_token: 'identity', ...extra }));
const storedSession = () => sessionStorage.setItem('sumak.auth', JSON.stringify({ refreshToken: 'renew', idToken: 'identity' }));

beforeEach(() => {
  sessionStorage.clear();
  assign.mockReset();
  vi.stubGlobal('location', { origin: 'https://admin.invalid', pathname: '/', search: '', assign });
});

async function login(response: () => Promise<Response>) {
  sessionStorage.setItem('sumak.pkce', JSON.stringify({ verifier: 'v', state: 's' }));
  const fetchMock = vi.fn(response);
  vi.stubGlobal('fetch', fetchMock);
  return { fetchMock, result: completeLogin(cfg, 'code-1', 's') };
}

describe('authorization code with PKCE', () => {
  it('redirects with an S256 challenge of the stored verifier', async () => {
    await beginLogin(cfg);
    const url = new URL(assign.mock.calls[0][0]);
    const flow = JSON.parse(sessionStorage.getItem('sumak.pkce')!);
    expect(url.pathname).toBe('/realms/sumak-test/protocol/openid-connect/auth');
    expect(url.searchParams.get('state')).toBe(flow.state);
    expect(url.searchParams.get('code_challenge_method')).toBe('S256');
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(flow.verifier));
    const expected = Buffer.from(digest).toString('base64url');
    expect(url.searchParams.get('code_challenge')).toBe(expected);
  });

  it('exchanges the code once and keeps only refresh and ID tokens', async () => {
    const { fetchMock, result } = await login(async () => granted({ expires_in: 300 }));
    const tokens = await result;
    expect(tokens.accessToken).toBe('access');
    expect(tokens.expiresAt).toBeGreaterThan(Date.now() + 290_000);
    const body = (fetchMock.mock.calls[0] as unknown as [string, RequestInit])[1].body as URLSearchParams;
    expect(body.get('code_verifier')).toBe('v');
    expect(sessionStorage.getItem('sumak.pkce')).toBeNull();
    expect(sessionStorage.getItem('sumak.auth')).not.toContain('"access"');
    expect(hasStoredSession()).toBe(true);
  });

  it('assumes one minute when the lifetime is missing', async () => {
    const { result } = await login(async () => granted());
    expect((await result).expiresAt).toBeLessThanOrEqual(Date.now() + 60_000);
  });

  it.each([
    [400, 'error_credentials'],
    [401, 'error_credentials'],
    [503, 'error_network'],
    [404, 'error_unexpected'],
  ])('maps status %i to %s', async (status, code) => {
    const { result } = await login(async () => new Response('{}', { status }));
    await expect(result).rejects.toMatchObject({ code });
  });

  it('reports transport failures and unreadable grants', async () => {
    await expect((await login(async () => { throw new TypeError('offline'); })).result)
      .rejects.toMatchObject({ code: 'error_network' });
    await expect((await login(async () => new Response('not json'))).result)
      .rejects.toMatchObject({ code: 'error_unexpected' });
  });

  it('refuses a foreign state or a missing or corrupt flow', async () => {
    await expect(completeLogin(cfg, 'c', 's')).rejects.toBeInstanceOf(AuthFailure);
    sessionStorage.setItem('sumak.pkce', '{broken');
    await expect(completeLogin(cfg, 'c', 's')).rejects.toBeInstanceOf(AuthFailure);
    sessionStorage.setItem('sumak.pkce', JSON.stringify({ verifier: 'v', state: 'other' }));
    await expect(completeLogin(cfg, 'c', 's')).rejects.toBeInstanceOf(AuthFailure);
  });
});

describe('session renewal and logout', () => {
  it('returns null without a stored session, also when storage is corrupt', async () => {
    await expect(refreshTokens(cfg)).resolves.toBeNull();
    sessionStorage.setItem('sumak.auth', '{broken');
    expect(hasStoredSession()).toBe(false);
  });

  it('clears an expired session but keeps it on transient failures', async () => {
    storedSession();
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 502 })));
    await expect(refreshTokens(cfg)).rejects.toMatchObject({ code: 'error_network' });
    expect(hasStoredSession()).toBe(true);
    vi.stubGlobal('fetch', vi.fn(async () => new Response('', { status: 400 })));
    await expect(refreshTokens(cfg)).resolves.toBeNull();
    expect(hasStoredSession()).toBe(false);
  });

  it('ends the identity session with the ID token hint', () => {
    storedSession();
    markRedirectAttempt();
    logout(cfg);
    const url = new URL(assign.mock.calls[0][0]);
    expect(url.pathname).toBe('/realms/sumak-test/protocol/openid-connect/logout');
    expect(url.searchParams.get('id_token_hint')).toBe('identity');
    expect(hasStoredSession()).toBe(false);
    expect(recentRedirectAttempt()).toBe(false);
    logout(cfg);
    expect(new URL(assign.mock.calls[1][0]).searchParams.has('id_token_hint')).toBe(false);
  });

  it('remembers a redirect for a short window only', () => {
    vi.spyOn(Date, 'now').mockReturnValue(1_000_000);
    markRedirectAttempt();
    expect(recentRedirectAttempt()).toBe(true);
    vi.spyOn(Date, 'now').mockReturnValue(1_020_000);
    expect(recentRedirectAttempt()).toBe(false);
    clearRedirectAttempt();
    expect(recentRedirectAttempt()).toBe(false);
  });
});

describe('callback parameters', () => {
  it.each([
    ['', null],
    ['?code=c&state=s', { code: 'c', state: 's' }],
    ['?error=access_denied', { error: true, cancelled: true }],
    ['?error=server_error', { error: true, cancelled: false }],
    ['?code=c', { error: true, cancelled: false }],
  ])('reads "%s" and cleans the address bar', (search, expected) => {
    const replace = vi.spyOn(window.history, 'replaceState').mockImplementation(() => undefined);
    vi.stubGlobal('location', { origin: 'https://admin.invalid', pathname: '/', search, assign });
    expect(takeCallback()).toEqual(expected);
    expect(replace).toHaveBeenCalledTimes(expected ? 1 : 0);
  });
});
