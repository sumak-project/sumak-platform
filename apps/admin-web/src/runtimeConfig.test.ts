import { afterEach, describe, expect, it, vi } from 'vitest';
import { resolveConfig } from './runtimeConfig';

describe('resolveConfig', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('retains the build-time client ID for QA realm unless QA browser mode is enabled', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ realm: 'sumak-qa' }),
      }),
    );

    const config = await resolveConfig();
    expect(config.realm).toBe('sumak-qa');
    expect(config.clientId).toBe('sumak-test-cli');
  });

  it('uses same-origin authentication for the QA browser only when explicitly enabled for sumak-qa', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ realm: 'sumak-qa', qaBrowser: true, authUrl: 'https://keycloak.example.test/' }),
      }),
    );
    vi.stubGlobal('window', { location: { origin: 'https://admin.example.test' } });

    const config = await resolveConfig();

    expect(config.realm).toBe('sumak-qa');
    expect(config.clientId).toBe('sumak-qa-web');
    expect(config.authUrl).toBe('https://admin.example.test');
  });

  it.each([
    { realm: 'sumak-qa', qaBrowser: false },
    { realm: 'sumak-dev', qaBrowser: true },
  ])('does not enable QA browser behavior for runtime config $realm/$qaBrowser', async (runtimeConfig) => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ ...runtimeConfig, authUrl: 'https://keycloak.example.test/' }),
      }),
    );

    const config = await resolveConfig();

    expect(config.clientId).toBe('sumak-test-cli');
    expect(config.authUrl).toBe('https://keycloak.example.test');
  });

  it('retains the build-time client ID when the gateway has no runtime config', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        json: async () => {
          throw new Error('Runtime config is unavailable');
        },
      }),
    );

    const config = await resolveConfig();
    expect(config.realm).toBe('sumak-test');
    expect(config.clientId).toBe('sumak-test-cli');
  });
});
