export interface AdminIdentity {
  accountRef: string;
  roles: { role: string; scope: string }[];
  effectiveActions: string[];
  scopes: string[];
  version: number;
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

/** Loads myAdminIdentity with the access token obtained through the PKCE flow. */
export async function loadIdentity(accessToken: string): Promise<AdminIdentity> {
  const response = await post(
    '/graphql',
    { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
    JSON.stringify({ query: IDENTITY_QUERY }),
  );
  if (response.status === 401) throw new SignInFailure('error_forbidden');
  if (!response.ok) throw failureFor(response.status);
  const result = await response.json().catch(() => null);
  const identity: AdminIdentity | undefined = result?.data?.myAdminIdentity;
  if (!identity) {
    throw new SignInFailure(result?.errors?.length ? 'error_forbidden' : 'error_unexpected');
  }
  return identity;
}

export interface UserSummary {
  accountRef: string;
  status: string;
  roles: { role: string; scope: string }[];
  version: number;
}

/** First page of institutional accounts, optionally filtered by status. Throws on failure. */
export async function fetchUsers(accessToken: string, status: string | null): Promise<UserSummary[]> {
  const data = await graphql(
    accessToken,
    `query($status: InstitutionalUserStatus) {
      institutionalUsers(status: $status, first: 50) {
        edges { node { accountRef status roles { role scope } version } }
      }
    }`,
    { status },
  );
  return (data?.institutionalUsers?.edges ?? []).map((edge: { node: UserSummary }) => edge.node);
}

/** A GraphQL error response; `code` is the BFF error classification (for example CONFLICT) when present. */
export class GraphqlFailure extends Error {
  constructor(readonly code?: string) {
    super('graphql_errors');
  }
}

export async function graphql(accessToken: string, query: string, variables?: object) {
  const response = await post(
    '/graphql',
    { 'Content-Type': 'application/json', Authorization: `Bearer ${accessToken}` },
    JSON.stringify({ query, variables }),
  );
  if (!response.ok) throw new Error('graphql_status');
  const result = await response.json().catch(() => null);
  if (!result || result.errors?.length) throw new GraphqlFailure(result?.errors?.[0]?.extensions?.code);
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

function claimsOf(accessToken: string): Record<string, unknown> {
  try {
    const payload = accessToken.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const bytes = Uint8Array.from(atob(payload), (c) => c.charCodeAt(0));
    return JSON.parse(new TextDecoder().decode(bytes));
  } catch {
    return {};
  }
}

/** Display-only user name from the access token; the token is not verified here. */
export function usernameFromToken(accessToken: string): string {
  return String(claimsOf(accessToken).preferred_username ?? '');
}

/** Display-only first name from the access token; the token is not verified here. */
export function firstNameFromToken(accessToken: string): string | null {
  try {
    const claims = claimsOf(accessToken);
    const name = String(claims.given_name || claims.name || '').trim().split(/\s+/)[0];
    return name || null;
  } catch {
    return null;
  }
}

export type DeviceRegistrationStatus = 'REGISTERED' | 'UNCHANGED';

/** Registers this browser as a push destination; the FCM token is sent once and never logged. */
export async function registerMyDevice(
  accessToken: string,
  deviceKey: string,
  fcmToken: string,
): Promise<DeviceRegistrationStatus> {
  const data = await graphql(
    accessToken,
    `mutation($id: ID!, $key: String!, $token: String!) {
      registerMyDevice(commandId: $id, deviceKey: $key, platform: WEB, fcmToken: $token) { status }
    }`,
    { id: crypto.randomUUID(), key: deviceKey, token: fcmToken },
  );
  const status = data?.registerMyDevice?.status;
  if (status !== 'REGISTERED' && status !== 'UNCHANGED') throw new Error('no_status');
  return status;
}

/** Deactivates this browser as a push destination; idempotent. */
export async function revokeMyDevice(accessToken: string, deviceKey: string): Promise<void> {
  await graphql(accessToken, 'mutation($key: String!) { revokeMyDevice(deviceKey: $key) { status } }', {
    key: deviceKey,
  });
}
