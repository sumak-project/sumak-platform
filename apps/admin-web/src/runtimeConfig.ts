/** Public Firebase web identifiers plus the VAPID public key; none is a secret. */
export interface FirebaseWebConfig {
  apiKey: string;
  authDomain: string;
  projectId: string;
  messagingSenderId: string;
  appId: string;
  vapidKey: string;
}

const FIREBASE_KEYS = ['apiKey', 'authDomain', 'projectId', 'messagingSenderId', 'appId', 'vapidKey'] as const;

/** Returns the configuration only when every field is present; otherwise push is disabled. */
function completeFirebase(...sources: Array<Record<string, unknown> | undefined>): FirebaseWebConfig | null {
  const merged: Record<string, string> = {};
  for (const key of FIREBASE_KEYS) {
    for (const source of sources) {
      const value = source?.[key];
      if (typeof value === 'string' && value.trim()) {
        merged[key] = value.trim();
        break;
      }
    }
    if (!merged[key]) return null;
  }
  return merged as unknown as FirebaseWebConfig;
}

export interface RuntimeConfig {
  /** Firebase web configuration for push notifications; null disables the feature. */
  firebase: FirebaseWebConfig | null;
  realm: string;
  clientId: string;
  /** Browser-facing Keycloak base URL used for the authorization and logout redirects. */
  authUrl: string;
}

/** Linear-time removal of trailing slashes. */
function trimTrailingSlashes(value: string): string {
  let end = value.length;
  while (end > 0 && value[end - 1] === '/') end -= 1;
  return value.slice(0, end);
}

/**
 * The gateway that serves the bundle publishes the realm (and optionally the Keycloak URL) of its
 * environment. The development server has no such file, so the build-time values apply there.
 */
export async function resolveConfig(): Promise<RuntimeConfig> {
  let realm = __SUMAK_REALM__;
  let qaBrowser = false;
  let authUrl = __SUMAK_AUTH_URL__;
  let served: Record<string, unknown> | undefined;
  try {
    const response = await fetch('/app-config.json', { signal: AbortSignal.timeout(5000) });
    const config: Record<string, unknown> | undefined = response.ok ? await response.json() : undefined;
    const firebase = config?.firebase;
    if (firebase && typeof firebase === 'object') served = firebase as Record<string, unknown>;
    if (typeof config?.realm === 'string' && config.realm) realm = config.realm;
    qaBrowser = config?.qaBrowser === true && config.realm === 'sumak-qa';
    if (typeof config?.authUrl === 'string' && config.authUrl) authUrl = config.authUrl;
  } catch {
    // Not served by the gateway.
  }
  return {
    firebase: completeFirebase(served, __SUMAK_FIREBASE__),
    realm,
    clientId: qaBrowser ? `${realm}-web` : __SUMAK_CLIENT_ID__ || `${realm}-cli`,
    authUrl: trimTrailingSlashes(qaBrowser ? window.location.origin : authUrl || window.location.origin),
  };
}
