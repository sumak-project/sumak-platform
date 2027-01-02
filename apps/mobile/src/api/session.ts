import { version } from '../../package.json';
import type { RegistrationForm } from './registration';
import { trimTrailing } from './trimTrailing';

export type SignInError =
  | 'error_registration'
  | 'error_citizen_only'
  | 'error_credentials'
  | 'error_forbidden'
  | 'error_network'
  | 'error_unexpected';

export class SignInFailure extends Error {
  constructor(readonly code: SignInError) {
    super(code);
  }
}

export interface SignInResult {
  accessToken: string;
}

const TIMEOUT_MS = 15000;
const FORM_HEADERS = { 'Content-Type': 'application/x-www-form-urlencoded' };

function form(fields: Record<string, string>): string {
  return Object.entries(fields).map(([key, value]) => `${key}=${encodeURIComponent(value)}`).join('&');
}

async function post(url: string, headers: Record<string, string>, body: string) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMEOUT_MS);
  try {
    return await fetch(url, { method: 'POST', headers, body, signal: controller.signal });
  } catch {
    throw new SignInFailure('error_network');
  } finally {
    clearTimeout(timer);
  }
}

function failureFor(status: number): SignInFailure {
  if (status === 403) return new SignInFailure('error_forbidden');
  // The development proxy answers 5xx when it cannot reach the gateway.
  if (status >= 500) return new SignInFailure('error_network');
  return new SignInFailure('error_unexpected');
}

/** Demo password grant. Only the accepted access token reaches the in-memory session and push. */
export async function signIn(
  baseUrl: string,
  realm: string,
  username: string,
  password: string,
): Promise<SignInResult> {
  const oidc = `${baseUrl}/realms/${encodeURIComponent(realm)}/protocol/openid-connect`;
  const client_id = `${realm}-cli`;
  const tokenResponse = await post(
    `${oidc}/token`,
    FORM_HEADERS,
    form({ grant_type: 'password', client_id, username, password }),
  );
  if (tokenResponse.status === 400 || tokenResponse.status === 401) {
    throw new SignInFailure('error_credentials');
  }
  if (!tokenResponse.ok) throw failureFor(tokenResponse.status);
  const grant = await tokenResponse.json().catch(() => null);
  const token: unknown = grant?.access_token;
  if (typeof token !== 'string' || !token) throw new SignInFailure('error_unexpected');

  // UI gate on the direct Keycloak response only. APIs must independently verify and authorize tokens.
  const roles: unknown = tokenClaims(token)?.realm_access?.roles;
  if (!Array.isArray(roles) || !roles.includes('CITIZEN')) {
    const refresh = grant.refresh_token;
    // Remote cleanup is best effort. Never let a logout error retry credentials on another host.
    const closed = typeof refresh === 'string' && refresh.length > 0 &&
      await post(`${oidc}/logout`, FORM_HEADERS, form({ client_id, refresh_token: refresh }))
        .then((response) => response.ok, () => false);
    console.warn(JSON.stringify({
      timestamp: new Date().toISOString(), level: 'WARN', service: 'mobile', version,
      correlation_id: null, trace_id: null, span_id: null,
      environment: process.env.EXPO_PUBLIC_APP_ENV ?? 'local', operation: 'sign_in',
      message: 'Mobile session refused', error_code: 'error_citizen_only', remote_logout_confirmed: closed,
    }));
    throw new SignInFailure('error_citizen_only');
  }
  return { accessToken: token };
}

/** Anonymous, single attempt: a timed-out write may already have succeeded. */
export async function registerCitizen(baseUrl: string, commandId: string, form: RegistrationForm): Promise<void> {
  const { cedula, firstNames, lastNames, email, password } = form;
  const input = { commandId, cedula, firstNames: firstNames.trim(), lastNames: lastNames.trim(), email: email.trim(), password };
  const query = 'mutation RegisterCitizen($input: RegisterCitizenInput!) { registerCitizen(input: $input) }';
  let accepted = false;
  try {
    const response = await post(`${baseUrl}/graphql`, { 'Content-Type': 'application/json' },
      JSON.stringify({ query, variables: { input } }));
    const result = response.ok ? await response.json().catch(() => null) : null;
    accepted = result?.data?.registerCitizen === true && !result.errors?.length;
  } catch {
    // Never expose transport details or replay credentials after an uncertain write.
    throw new SignInFailure('error_registration');
  } finally {
    const log = accepted ? console.info : console.warn;
    log(JSON.stringify({
      timestamp: new Date().toISOString(), level: accepted ? 'INFO' : 'WARN', service: 'mobile', version,
      correlation_id: null, trace_id: null, span_id: null, environment: process.env.EXPO_PUBLIC_APP_ENV ?? 'local',
      operation: 'register_citizen', message: accepted ? 'Registration accepted' : 'Registration not confirmed',
    }));
  }
  if (!accepted) throw new SignInFailure('error_registration');
}

async function mutate(baseUrl: string, accessToken: string, query: string, variables: object) {
  const response = await post(
    `${baseUrl}/graphql`,
    { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
    JSON.stringify({ query, variables }),
  );
  if (!response.ok) throw failureFor(response.status);
  const result = await response.json().catch(() => null);
  if (!result || result.errors?.length) throw new SignInFailure('error_unexpected');
  return result.data;
}

/** Registers this device as an FCM destination; the token is sent once and never logged. */
export async function registerMyDevice(
  baseUrl: string,
  accessToken: string,
  commandId: string,
  deviceKey: string,
  fcmToken: string,
): Promise<void> {
  const data = await mutate(
    baseUrl,
    accessToken,
    `mutation($id: ID!, $key: String!, $token: String!) {
      registerMyDevice(commandId: $id, deviceKey: $key, platform: ANDROID, fcmToken: $token) { status }
    }`,
    { id: commandId, key: deviceKey, token: fcmToken },
  );
  const status = data?.registerMyDevice?.status;
  if (status !== 'REGISTERED' && status !== 'UNCHANGED') throw new SignInFailure('error_unexpected');
}

/** Deactivates this device as an FCM destination; idempotent. */
export async function revokeMyDevice(baseUrl: string, accessToken: string, deviceKey: string): Promise<void> {
  await mutate(baseUrl, accessToken, 'mutation($key: String!) { revokeMyDevice(deviceKey: $key) { status } }', {
    key: deviceKey,
  });
}

export type TelegramState = 'LINKED' | 'PENDING' | 'NOT_LINKED';

/** Null when the backend has no notification service or the call fails: nothing is shown then. */
export async function fetchTelegramState(baseUrl: string, accessToken: string): Promise<TelegramState | null> {
  try {
    const data = await mutate(baseUrl, accessToken, '{ myTelegramLink { state } }', {});
    const state = data?.myTelegramLink?.state;
    return state === 'LINKED' || state === 'PENDING' || state === 'NOT_LINKED' ? state : null;
  } catch {
    return null;
  }
}

/** One-time deep link; commandId is a fresh id per press. */
export async function createTelegramLink(
  baseUrl: string,
  accessToken: string,
  commandId: string,
): Promise<{ deepLink: string; expiresAt: string }> {
  const data = await mutate(
    baseUrl,
    accessToken,
    'mutation($id: ID!) { createTelegramLink(commandId: $id) { deepLink expiresAt } }',
    { id: commandId },
  );
  const link = data?.createTelegramLink;
  if (typeof link?.deepLink !== 'string') throw new SignInFailure('error_unexpected');
  return link;
}

const BASE64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

function decodeBase64Url(input: string): string {
  const clean = trimTrailing(input.replace(/-/g, '+').replace(/_/g, '/'), '=');
  let bits = 0;
  let value = 0;
  let out = '';
  for (const char of clean) {
    value = (value << 6) | BASE64.indexOf(char);
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      out += `%${((value >> bits) & 0xff).toString(16).padStart(2, '0')}`;
    }
  }
  return decodeURIComponent(out);
}

function tokenClaims(accessToken: string) {
  try {
    const parts = accessToken.split('.');
    if (parts.length !== 3 || !parts.every((part) => /^[\w-]+$/.test(part))) return null;
    return JSON.parse(decodeBase64Url(parts[1]));
  } catch {
    return null;
  }
}

/** Display-only first name from the access token claims; the token is not verified here. */
export function firstNameFromToken(accessToken: string): string | null {
  const claims = tokenClaims(accessToken);
  const name = claims?.given_name || claims?.name;
  return typeof name === 'string' ? name.trim().split(/\s+/)[0] || null : null;
}

/** Display-only identifier claim (the Keycloak username is the cedula); never logged, shown masked. */
export function usernameFromToken(accessToken: string): string | null {
  const username = tokenClaims(accessToken)?.preferred_username;
  return typeof username === 'string' && username.trim() ? username.trim() : null;
}
