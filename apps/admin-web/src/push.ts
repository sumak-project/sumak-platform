import { initializeApp, getApps } from 'firebase/app';
import { getMessaging, getToken, isSupported } from 'firebase/messaging';
import type { FirebaseWebConfig } from './runtimeConfig';
import { registerMyDevice, revokeMyDevice } from './session';

const DEVICE_KEY = 'sumak.push.device-key';
const ENABLED = 'sumak.push.enabled';
const DEVICE_KEY_PATTERN = /^[A-Za-z0-9._:-]{8,64}$/;
const SERVICE_WORKER = '/firebase-messaging-sw.js';

export type PushState = 'unsupported' | 'disabled' | 'blocked' | 'available' | 'enabled';

export interface PushMessage {
  title: string;
  body: string;
}

/** Stable per-browser id: random once, kept in localStorage; never derived from user data. */
export function deviceKey(): string {
  const stored = localStorage.getItem(DEVICE_KEY);
  if (stored && DEVICE_KEY_PATTERN.test(stored)) return stored;
  const created = `web-${crypto.randomUUID()}`;
  localStorage.setItem(DEVICE_KEY, created);
  return created;
}

/** Cheap state for the UI; does not touch Firebase. */
export function pushState(firebase: FirebaseWebConfig | null): PushState {
  if (!firebase) return 'disabled';
  if (!('serviceWorker' in navigator) || !('Notification' in window) || !('PushManager' in window)) {
    return 'unsupported';
  }
  if (Notification.permission === 'denied') return 'blocked';
  return Notification.permission === 'granted' && localStorage.getItem(ENABLED) === 'true'
    ? 'enabled'
    : 'available';
}

/**
 * Asks for permission (must be called from a user click), gets the FCM token and registers it.
 * Returns the resulting state; the token never leaves this function except to the BFF.
 */
export async function enablePush(firebase: FirebaseWebConfig, accessToken: string): Promise<PushState> {
  if (!(await isSupported())) return 'unsupported';
  const permission = await Notification.requestPermission();
  if (permission !== 'granted') return permission === 'denied' ? 'blocked' : 'available';
  const registration = await navigator.serviceWorker.register(SERVICE_WORKER);
  await navigator.serviceWorker.ready;
  const { vapidKey, ...options } = firebase;
  const app = getApps()[0] ?? initializeApp(options);
  const token = await getToken(getMessaging(app), { vapidKey, serviceWorkerRegistration: registration });
  if (!token) return 'available';
  await registerMyDevice(accessToken, deviceKey(), token);
  localStorage.setItem(ENABLED, 'true');
  return 'enabled';
}

/** Best effort: bounded wait, never throws, so logout is never blocked. */
export async function revokePush(accessToken: string): Promise<void> {
  if (localStorage.getItem(ENABLED) !== 'true') return;
  try {
    await Promise.race([
      revokeMyDevice(accessToken, deviceKey()),
      new Promise((resolve) => setTimeout(resolve, 3000)),
    ]);
  } catch {
    // The destination stays until it is rotated or revoked later.
  } finally {
    localStorage.removeItem(ENABLED);
  }
}

/** Foreground messages come from the service worker (see public/firebase-messaging-sw.js). */
export function listenForeground(onMessage: (message: PushMessage) => void): () => void {
  if (!('serviceWorker' in navigator)) return () => undefined;
  const handler = (event: MessageEvent) => {
    const data = event.data;
    if (data?.type === 'sumak-push') {
      onMessage({ title: String(data.title ?? ''), body: String(data.body ?? '') });
    }
  };
  navigator.serviceWorker.addEventListener('message', handler);
  return () => navigator.serviceWorker.removeEventListener('message', handler);
}
