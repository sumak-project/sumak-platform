export interface AdminIdentity {
  accountRef: string;
  roles: { role: string; scope: string }[];
  effectiveActions: string[];
  scopes: string[];
  version: number;
}

export interface SignedIn {
  identity: AdminIdentity;
  /** Kept in React state only (memory); never persisted or logged. */
  accessToken: string;
}

export type TelegramState = 'LINKED' | 'PENDING' | 'NOT_LINKED';

export type SignInError =
  | 'error_credentials'
  | 'error_forbidden'
  | 'error_network'
  | 'error_unexpected';

export class SignInFailure extends Error {
  constructor(readonly code: SignInError) {
    super(code);
  }
}

const IDENTITY_QUERY =
  '{ myAdminIdentity { accountRef roles { role scope } effectiveActions scopes version } }';
const TIMEOUT_MS = 15000;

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

/**
 * Keycloak password grant (demonstration flow) followed by myAdminIdentity.
 * The access token is returned to the caller to hold in memory; it is never stored or logged.
 */
export async function signIn(
  baseUrl: string,
  realm: string,
  username: string,
  password: string,
): Promise<SignedIn> {
  const form = Object.entries({
    grant_type: 'password',
    client_id: __SUMAK_CLIENT_ID__ || `${realm}-cli`,
    username,
    password,
  })
    .map(([key, value]) => `${key}=${encodeURIComponent(value)}`)
    .join('&');

  const tokenResponse = await post(
    `${baseUrl}/realms/${encodeURIComponent(realm)}/protocol/openid-connect/token`,
    { 'Content-Type': 'application/x-www-form-urlencoded' },
    form,
  );
  if (tokenResponse.status === 400 || tokenResponse.status === 401) {
    throw new SignInFailure('error_credentials');
  }
  if (!tokenResponse.ok) throw failureFor(tokenResponse.status);
  const token: unknown = (await tokenResponse.json().catch(() => null))?.access_token;
  if (typeof token !== 'string') throw new SignInFailure('error_unexpected');

  const response = await post(
    `${baseUrl}/graphql`,
    { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
    JSON.stringify({ query: IDENTITY_QUERY }),
  );
  if (response.status === 401) throw new SignInFailure('error_forbidden');
  if (!response.ok) throw failureFor(response.status);
  const result = await response.json().catch(() => null);
  const identity: AdminIdentity | undefined = result?.data?.myAdminIdentity;
  if (!identity) {
    throw new SignInFailure(
      result?.errors?.length ? 'error_forbidden' : 'error_unexpected',
    );
  }
  return { identity, accessToken: token };
}

async function graphql(accessToken: string, query: string, variables?: object) {
  const response = await post(
    '/graphql',
    { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
    JSON.stringify({ query, variables }),
  );
  if (!response.ok) throw new Error('graphql_status');
  const result = await response.json().catch(() => null);
  if (!result || result.errors?.length) throw new Error('graphql_errors');
  return result.data;
}

/** Returns null when the backend has no notification service or the call fails. */
export async function fetchTelegramState(accessToken: string): Promise<TelegramState | null> {
  try {
    const state = (await graphql(accessToken, '{ myTelegramLink { state } }'))?.myTelegramLink?.state;
    return state === 'LINKED' || state === 'PENDING' || state === 'NOT_LINKED' ? state : null;
  } catch {
    return null;
  }
}

/** Creates a one-time deep link; commandId is a fresh UUID per press. */
export async function createTelegramLink(
  accessToken: string,
): Promise<{ deepLink: string; expiresAt: string }> {
  const data = await graphql(
    accessToken,
    'mutation($id: ID!) { createTelegramLink(commandId: $id) { deepLink expiresAt } }',
    { id: crypto.randomUUID() },
  );
  const link = data?.createTelegramLink;
  if (typeof link?.deepLink !== 'string') throw new Error('no_link');
  return link;
}

/** Display-only first name from the access token; the token is not verified here. */
export function firstNameFromToken(accessToken: string): string | null {
  try {
    const payload = accessToken.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const bytes = Uint8Array.from(atob(payload), (c) => c.charCodeAt(0));
    const claims = JSON.parse(new TextDecoder().decode(bytes));
    const name = String(claims.given_name || claims.name || '').trim().split(/\s+/)[0];
    return name || null;
  } catch {
    return null;
  }
}
