export interface RuntimeConfig {
  realm: string;
  /** Browser-facing Keycloak base URL used for the authorization and logout redirects. */
  authUrl: string;
}

/**
 * The gateway that serves the bundle publishes the realm (and optionally the Keycloak URL) of its
 * environment. The development server has no such file, so the build-time values apply there.
 */
export async function resolveConfig(): Promise<RuntimeConfig> {
  let realm = __SUMAK_REALM__;
  let authUrl = __SUMAK_AUTH_URL__;
  try {
    const response = await fetch('/app-config.json', { signal: AbortSignal.timeout(5000) });
    const config: Record<string, unknown> | undefined = response.ok ? await response.json() : undefined;
    if (typeof config?.realm === 'string' && config.realm) realm = config.realm;
    if (typeof config?.authUrl === 'string' && config.authUrl) authUrl = config.authUrl;
  } catch {
    // Not served by the gateway.
  }
  return { realm, authUrl: (authUrl || window.location.origin).replace(/\/+$/, '') };
}
