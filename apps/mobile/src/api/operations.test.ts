import { afterEach, describe, expect, it, vi } from 'vitest';
import { createTelegramLink, fetchTelegramState, registerMyDevice, revokeMyDevice, signIn } from './session';

const reply = (body: unknown, status = 200) => {
  const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => new Response(JSON.stringify(body), { status }));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
};
const BASE = 'https://api.invalid';

afterEach(() => vi.unstubAllGlobals());

describe('authenticated mobile operations', () => {
  it('registers the Android device with the bearer token', async () => {
    const fetchMock = reply({ data: { registerMyDevice: { status: 'REGISTERED' } } });
    await registerMyDevice(BASE, 'access', 'cmd', 'key', 'fcm');
    const init = fetchMock.mock.calls[0][1];
    expect(init?.headers).toMatchObject({ Authorization: 'Bearer access' });
    expect(JSON.parse(String(init?.body)).variables).toEqual({ id: 'cmd', key: 'key', token: 'fcm' });
    reply({ data: { registerMyDevice: { status: 'OTHER' } } });
    await expect(registerMyDevice(BASE, 'a', 'c', 'k', 'f')).rejects.toMatchObject({ code: 'error_unexpected' });
  });

  it.each([
    [{}, 403, 'error_forbidden'],
    [{}, 503, 'error_network'],
    [{}, 404, 'error_unexpected'],
    [{ errors: [{}] }, 200, 'error_unexpected'],
  ])('maps %j with status %i to %s', async (body, status, code) => {
    reply(body, status);
    await expect(revokeMyDevice(BASE, 'access', 'key')).rejects.toMatchObject({ code });
  });

  it('reads the Telegram state and hides unknown or failed answers', async () => {
    reply({ data: { myTelegramLink: { state: 'LINKED' } } });
    await expect(fetchTelegramState(BASE, 'a')).resolves.toBe('LINKED');
    reply({ data: {} });
    await expect(fetchTelegramState(BASE, 'a')).resolves.toBeNull();
    reply({}, 500);
    await expect(fetchTelegramState(BASE, 'a')).resolves.toBeNull();
  });

  it('returns the one-time link or fails', async () => {
    const link = { deepLink: 'https://t.me/bot?start=x', expiresAt: '2030-01-01T00:00:00Z' };
    reply({ data: { createTelegramLink: link } });
    await expect(createTelegramLink(BASE, 'a', 'c')).resolves.toEqual(link);
    reply({ data: {} });
    await expect(createTelegramLink(BASE, 'a', 'c')).rejects.toMatchObject({ code: 'error_unexpected' });
  });

  it.each([
    [() => reply({}, 401), 'error_credentials'],
    [() => reply({}, 500), 'error_network'],
    [() => reply({}), 'error_unexpected'],
    [() => vi.stubGlobal('fetch', vi.fn(async () => { throw new TypeError('offline'); })), 'error_network'],
  ])('reports sign-in failures (case %#)', async (arrange, code) => {
    arrange();
    await expect(signIn(BASE, 'realm', 'demo', 'synthetic')).rejects.toMatchObject({ code });
  });
});
