/**
 * The gateway that serves the bundle publishes the realm of its environment. The
 * development server has no such file, so the build-time realm applies there.
 */
export async function resolveRealm(): Promise<string> {
  try {
    const response = await fetch('/app-config.json', { signal: AbortSignal.timeout(5000) });
    const realm: unknown = response.ok ? (await response.json())?.realm : undefined;
    if (typeof realm === 'string' && realm) return realm;
  } catch {
    // Not served by the gateway.
  }
  return __SUMAK_REALM__;
}
