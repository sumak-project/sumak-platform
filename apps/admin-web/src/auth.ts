import type { RuntimeConfig } from './runtimeConfig';

/**
 * Authorization Code + PKCE (S256) against Keycloak with a public client.
 * The access token stays in memory. The refresh and ID tokens live in sessionStorage so a reload
 * keeps the session; they are removed on logout and vanish when the tab closes. Nothing is logged.
 */
const STORE = 'sumak.auth';
const FLOW = 'sumak.pkce';
const LOGGED_OUT = 'sumak.loggedOut';
const ATTEMPT = 'sumak.redirectAt';
const ATTEMPT_WINDOW_MS = 15000;
const TIMEOUT_MS = 15000;

export interface Tokens {
  accessToken: string;
  /** Epoch milliseconds at which the access token expires. */
  expiresAt: number;
}

export type AuthFailureCode = 'error_credentials' | 'error_network' | 'error_unexpected';

export class AuthFailure extends Error {
  constructor(readonly code: AuthFailureCode) {
    super(code);
  }
}

interface Stored {
  refreshToken: string;
  idToken?: string;
}

const clientId = (cfg: RuntimeConfig) => __SUMAK_CLIENT_ID__ || `${cfg.realm}-cli`;
const realmPath = (cfg: RuntimeConfig) => `/realms/${encodeURIComponent(cfg.realm)}/protocol/openid-connect`;
const redirectUri = () => `${window.location.origin}/`;

function base64Url(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function randomString(byteLength: number): string {
  return base64Url(crypto.getRandomValues(new Uint8Array(byteLength)));
}

async function challengeFor(verifier: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
  return base64Url(new Uint8Array(digest));
}

function readStored(): Stored | null {
  try {
    const value = JSON.parse(sessionStorage.getItem(STORE) ?? 'null');
    return typeof value?.refreshToken === 'string' ? value : null;
  } catch {
    return null;
  }
}

export const hasStoredSession = () => readStored() !== null;

export function clearStored(): void {
  sessionStorage.removeItem(STORE);
  sessionStorage.removeItem(FLOW);
}

/** Remembers that an automatic redirect to Keycloak just started (loop guard). */
export const markRedirectAttempt = () => sessionStorage.setItem(ATTEMPT, String(Date.now()));
export const clearRedirectAttempt = () => sessionStorage.removeItem(ATTEMPT);

/** True when an automatic redirect started moments ago and no callback came back. */
export function recentRedirectAttempt(): boolean {
  const at = Number(sessionStorage.getItem(ATTEMPT));
  return at > 0 && Date.now() - at < ATTEMPT_WINDOW_MS;
}

/** Returns true once after a logout so the app does not redirect again by itself. */
export function consumeLoggedOut(): boolean {
  const flag = sessionStorage.getItem(LOGGED_OUT) !== null;
  sessionStorage.removeItem(LOGGED_OUT);
  return flag;
}

/** Redirects the browser to the Keycloak login page. */
export async function beginLogin(cfg: RuntimeConfig): Promise<void> {
  const verifier = randomString(48);
  const state = randomString(16);
  sessionStorage.setItem(FLOW, JSON.stringify({ verifier, state }));
  const query = new URLSearchParams({
    response_type: 'code',
    client_id: clientId(cfg),
    redirect_uri: redirectUri(),
    scope: 'openid',
    state,
    code_challenge: await challengeFor(verifier),
    code_challenge_method: 'S256',
  });
  window.location.assign(`${cfg.authUrl}${realmPath(cfg)}/auth?${query}`);
}

export type CallbackResult = { code: string; state: string } | { error: true } | null;

/** Reads the redirect parameters and removes them from the address bar. */
export function takeCallback(): CallbackResult {
  const params = new URLSearchParams(window.location.search);
  const code = params.get('code');
  const state = params.get('state');
  const failed = params.has('error');
  if (!code && !failed) return null;
  window.history.replaceState(null, '', window.location.pathname);
  return code && state ? { code, state } : { error: true };
}

async function tokenRequest(cfg: RuntimeConfig, body: Record<string, string>): Promise<Tokens> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  let response: Response;
  try {
    response = await fetch(`${realmPath(cfg)}/token`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ client_id: clientId(cfg), ...body }),
      signal: controller.signal,
    });
  } catch {
    throw new AuthFailure('error_network');
  } finally {
    clearTimeout(timer);
  }
  if (response.status === 400 || response.status === 401) throw new AuthFailure('error_credentials');
  if (response.status >= 500) throw new AuthFailure('error_network');
  const json = response.ok ? await response.json().catch(() => null) : null;
  if (typeof json?.access_token !== 'string' || typeof json?.refresh_token !== 'string') {
    throw new AuthFailure('error_unexpected');
  }
  sessionStorage.setItem(
    STORE,
    JSON.stringify({ refreshToken: json.refresh_token, idToken: json.id_token } satisfies Stored),
  );
  const seconds = Number(json.expires_in) > 0 ? Number(json.expires_in) : 60;
  return { accessToken: json.access_token, expiresAt: Date.now() + seconds * 1000 };
}

/** Exchanges the authorization code; the state must match the one stored before the redirect. */
export async function completeLogin(cfg: RuntimeConfig, code: string, state: string): Promise<Tokens> {
  let flow: { verifier?: string; state?: string } = {};
  try {
    flow = JSON.parse(sessionStorage.getItem(FLOW) ?? '{}');
  } catch {
    // Treated as a missing flow below.
  }
  sessionStorage.removeItem(FLOW);
  if (!flow.verifier || flow.state !== state) throw new AuthFailure('error_unexpected');
  return tokenRequest(cfg, {
    grant_type: 'authorization_code',
    code,
    redirect_uri: redirectUri(),
    code_verifier: flow.verifier,
  });
}

/** Renews the access token. Resolves null (and clears storage) when the session is no longer valid. */
export async function refreshTokens(cfg: RuntimeConfig): Promise<Tokens | null> {
  const stored = readStored();
  if (!stored) return null;
  try {
    return await tokenRequest(cfg, { grant_type: 'refresh_token', refresh_token: stored.refreshToken });
  } catch (failure) {
    if (failure instanceof AuthFailure && failure.code === 'error_credentials') {
      clearStored();
      return null;
    }
    throw failure;
  }
}

/** Clears the local session and ends the Keycloak one by redirecting to its logout endpoint. */
export function logout(cfg: RuntimeConfig): void {
  const idToken = readStored()?.idToken;
  clearStored();
  clearRedirectAttempt();
  sessionStorage.setItem(LOGGED_OUT, '1');
  const query = new URLSearchParams({ client_id: clientId(cfg), post_logout_redirect_uri: redirectUri() });
  if (idToken) query.set('id_token_hint', idToken);
  window.location.assign(`${cfg.authUrl}${realmPath(cfg)}/logout?${query}`);
}
