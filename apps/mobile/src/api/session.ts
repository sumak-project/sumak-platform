export interface AdminIdentity {
  accountRef: string;
  roles: { role: string; scope: string }[];
  effectiveActions: string[];
  scopes: string[];
  version: number;
}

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

export interface SignInResult {
  identity: AdminIdentity;
  accessToken: string;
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
 * The access token is returned to the caller, which keeps it in memory only (never stored or logged)
 * to register the push device.
 */
export async function signIn(
  baseUrl: string,
  realm: string,
  username: string,
  password: string,
): Promise<SignInResult> {
  const form = Object.entries({
    grant_type: 'password',
    client_id: `${realm}-cli`,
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
