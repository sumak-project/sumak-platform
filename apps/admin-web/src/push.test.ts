import { beforeEach, describe, expect, it, vi } from 'vitest';
import { deviceKey, enablePush, listenForeground, pushState, revokePush } from './push';
import type { FirebaseWebConfig } from './runtimeConfig';
import { mockGraphql } from './test/helpers';

const firebase = vi.hoisted(() => ({
  supported: vi.fn(async () => true),
  getToken: vi.fn(async () => 'fcm-value'),
  initializeApp: vi.fn(() => ({ name: 'new' })),
  getApps: vi.fn((): object[] => []),
}));
vi.mock('firebase/app', () => ({ initializeApp: firebase.initializeApp, getApps: firebase.getApps }));
vi.mock('firebase/messaging', () => ({
  getMessaging: (app: object) => app, getToken: firebase.getToken, isSupported: firebase.supported,
}));

const config: FirebaseWebConfig = {
  apiKey: 'public', authDomain: 'd', projectId: 'p', messagingSenderId: '1', appId: 'a', vapidKey: 'v',
};
const worker = Object.assign(new EventTarget(), { register: vi.fn(async () => ({})), ready: Promise.resolve() });
let permission = 'granted';

function supportPush(current = 'default') {
  Object.defineProperty(navigator, 'serviceWorker', { value: worker, configurable: true });
  vi.stubGlobal('PushManager', class {});
  vi.stubGlobal('Notification', { permission: current, requestPermission: vi.fn(async () => permission) });
}

beforeEach(() => {
  permission = 'granted';
  Reflect.deleteProperty(navigator, 'serviceWorker');
  firebase.supported.mockResolvedValue(true);
  firebase.getToken.mockResolvedValue('fcm-value');
});

describe('push state', () => {
  it('is disabled without configuration and unsupported without browser APIs', () => {
    expect(pushState(null)).toBe('disabled');
    expect(pushState(config)).toBe('unsupported');
    expect(listenForeground(vi.fn())()).toBeUndefined();
  });

  it('follows permission and the local opt-in', () => {
    supportPush('denied');
    expect(pushState(config)).toBe('blocked');
    supportPush('granted');
    expect(pushState(config)).toBe('available');
    localStorage.setItem('sumak.push.enabled', 'true');
    expect(pushState(config)).toBe('enabled');
  });

  it('keeps one random device key and replaces invalid ones', () => {
    const first = deviceKey();
    expect(first).toMatch(/^web-/);
    expect(deviceKey()).toBe(first);
    localStorage.setItem('sumak.push.device-key', 'bad key');
    expect(deviceKey()).not.toBe('bad key');
  });
});

describe('enable and revoke', () => {
  it('registers the token with the backend and remembers the opt-in', async () => {
    supportPush();
    const fetchMock = mockGraphql(() => ({ registerMyDevice: { status: 'REGISTERED' } }));
    await expect(enablePush(config, 'access')).resolves.toBe('enabled');
    expect(String(fetchMock.mock.calls[0][1]?.body)).toContain('fcm-value');
    expect(worker.register).toHaveBeenCalledWith('/firebase-messaging-sw.js');
    expect(firebase.initializeApp).toHaveBeenCalledWith(expect.not.objectContaining({ vapidKey: 'v' }));
    expect(localStorage.getItem('sumak.push.enabled')).toBe('true');
  });

  it('stops without a token, permission or support', async () => {
    supportPush();
    firebase.getApps.mockReturnValueOnce([{}]);
    firebase.getToken.mockResolvedValueOnce('');
    await expect(enablePush(config, 'access')).resolves.toBe('available');
    permission = 'denied';
    await expect(enablePush(config, 'access')).resolves.toBe('blocked');
    permission = 'default';
    await expect(enablePush(config, 'access')).resolves.toBe('available');
    firebase.supported.mockResolvedValueOnce(false);
    await expect(enablePush(config, 'access')).resolves.toBe('unsupported');
    expect(localStorage.getItem('sumak.push.enabled')).toBeNull();
  });

  it('revokes only an enabled device and never blocks logout', async () => {
    const fetchMock = mockGraphql(() => ({ revokeMyDevice: { status: 'REVOKED' } }));
    await revokePush('access');
    expect(fetchMock).not.toHaveBeenCalled();
    localStorage.setItem('sumak.push.enabled', 'true');
    await revokePush('access');
    expect(fetchMock).toHaveBeenCalledTimes(1);
    localStorage.setItem('sumak.push.enabled', 'true');
    mockGraphql(() => new Response('', { status: 500 }));
    await expect(revokePush('access')).resolves.toBeUndefined();
    expect(localStorage.getItem('sumak.push.enabled')).toBeNull();
  });

  it('forwards only push messages from the service worker', () => {
    supportPush();
    const received = vi.fn();
    const stop = listenForeground(received);
    worker.dispatchEvent(new MessageEvent('message', { data: { type: 'other' } }));
    worker.dispatchEvent(new MessageEvent('message', { data: { type: 'sumak-push', title: 'Aviso' } }));
    stop();
    worker.dispatchEvent(new MessageEvent('message', { data: { type: 'sumak-push' } }));
    expect(received.mock.calls).toEqual([[{ title: 'Aviso', body: '' }]]);
  });
});
