import Module from 'node:module';
import { afterAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { registerBackgroundHandler, startPush, stopPush } from './push';

const platform = vi.hoisted(() => ({ OS: 'android' }));
const alert = vi.hoisted(() => vi.fn());
const storage = vi.hoisted(() => new Map<string, string>());
const api = vi.hoisted(() => ({ registerMyDevice: vi.fn(), revokeMyDevice: vi.fn() }));
vi.mock('react-native', () => ({ Platform: platform, Alert: { alert } }));
vi.mock('expo-crypto', () => ({ randomUUID: () => '00000000-0000-4000-8000-000000000001' }));
vi.mock('@react-native-async-storage/async-storage', () => ({
  default: {
    getItem: async (key: string) => storage.get(key) ?? null,
    setItem: async (key: string, value: string) => void storage.set(key, value),
  },
}));
vi.mock('../api/session', () => api);

/* The native module is loaded with a runtime require, so it is replaced at the loader. */
type Listener = (value: never) => void;
const listeners: Record<string, Listener> = {};
const stops = { token: vi.fn(), message: vi.fn() };
const fcm = {
  requestPermission: vi.fn(async () => 1),
  getToken: vi.fn(async () => 'fcm-value'),
  onTokenRefresh: (listener: Listener) => { listeners.token = listener; return stops.token; },
  onMessage: (listener: Listener) => { listeners.message = listener; return stops.message; },
  setBackgroundMessageHandler: vi.fn(),
};
let installed = true;
const loader = Module as unknown as { _load: (request: string, ...rest: unknown[]) => unknown };
const realLoad = loader._load;
loader._load = function load(this: unknown, request: string, ...rest: unknown[]) {
  if (request !== '@react-native-firebase/messaging') return realLoad.call(this, request, ...rest);
  if (!installed) throw new Error('native module missing');
  return { default: () => fcm };
};
afterAll(() => { loader._load = realLoad; });

beforeEach(() => {
  vi.clearAllMocks();
  storage.clear();
  platform.OS = 'android';
  installed = true;
  api.registerMyDevice.mockResolvedValue(undefined);
  api.revokeMyDevice.mockResolvedValue(undefined);
});

describe('push registration', () => {
  it('registers a stable random device and follows token rotation', async () => {
    const stop = await startPush('https://api.invalid', 'access');
    expect(api.registerMyDevice).toHaveBeenLastCalledWith(
      'https://api.invalid', 'access', expect.any(String), 'android-00000000-0000-4000-8000-000000000001', 'fcm-value');
    api.registerMyDevice.mockRejectedValueOnce(new Error('down'));
    listeners.token('rotated' as never);
    await vi.waitFor(() => expect(api.registerMyDevice).toHaveBeenCalledTimes(2));
    expect(api.registerMyDevice.mock.lastCall?.[4]).toBe('rotated');
    stop();
    expect(stops.token).toHaveBeenCalled();
    expect(stops.message).toHaveBeenCalled();
  });

  it('shows foreground messages that have a title', async () => {
    await startPush('https://api.invalid', 'access');
    listeners.message({ notification: { title: 'Aviso', body: 'Nueva regla' } } as never);
    listeners.message({ notification: { title: 'Solo titulo' } } as never);
    listeners.message({} as never);
    expect(alert.mock.calls).toEqual([['Aviso', 'Nueva regla'], ['Solo titulo', '']]);
  });

  it('stays silent without permission, on failure or without the native module', async () => {
    fcm.requestPermission.mockResolvedValueOnce(0);
    (await startPush('u', 't'))();
    fcm.getToken.mockRejectedValueOnce(new Error('no token'));
    (await startPush('u', 't'))();
    installed = false;
    (await startPush('u', 't'))();
    platform.OS = 'web';
    (await startPush('u', 't'))();
    await stopPush('u', 't');
    expect(api.registerMyDevice).not.toHaveBeenCalled();
    expect(api.revokeMyDevice).not.toHaveBeenCalled();
  });

  it('sets the background handler only where messaging exists', async () => {
    registerBackgroundHandler();
    const handler = fcm.setBackgroundMessageHandler.mock.calls[0][0] as () => Promise<void>;
    await expect(handler()).resolves.toBeUndefined();
    platform.OS = 'ios';
    registerBackgroundHandler();
    expect(fcm.setBackgroundMessageHandler).toHaveBeenCalledTimes(1);
  });

  it('revokes the stored device and never blocks logout on failure', async () => {
    storage.set('sumak.push.device-key', 'android-stored-key');
    await stopPush('u', 't');
    expect(api.revokeMyDevice).toHaveBeenCalledWith('u', 't', 'android-stored-key');
    api.revokeMyDevice.mockRejectedValueOnce(new Error('down'));
    await expect(stopPush('u', 't')).resolves.toBeUndefined();
  });
});
