import AsyncStorage from '@react-native-async-storage/async-storage';
import * as Crypto from 'expo-crypto';
import { Alert, Platform } from 'react-native';
import { registerMyDevice, revokeMyDevice } from '../api/session';

const DEVICE_KEY = 'sumak.push.device-key';
const DEVICE_KEY_PATTERN = /^[A-Za-z0-9._:-]{8,64}$/;

/** Minimal slice of @react-native-firebase/messaging used here. */
interface Messaging {
  requestPermission: () => Promise<number>;
  getToken: () => Promise<string>;
  deleteToken: () => Promise<void>;
  onTokenRefresh: (listener: (token: string) => void) => () => void;
  onMessage: (listener: (message: { notification?: { title?: string; body?: string } }) => void) => () => void;
  setBackgroundMessageHandler: (handler: () => Promise<void>) => void;
}

/**
 * Firebase exists only in builds made with a google-services.json (see app.config.js and README).
 * Expo Go, web and builds without the file have no native module: push is then silently disabled.
 */
function messaging(): Messaging | null {
  if (Platform.OS !== 'android') return null;
  try {
    // eslint-disable-next-line @typescript-eslint/no-var-requires
    return require('@react-native-firebase/messaging').default() as Messaging;
  } catch {
    return null;
  }
}

/** Stable per-installation id: random once, kept in storage; never derived from user data. */
async function deviceKey(): Promise<string> {
  const stored = await AsyncStorage.getItem(DEVICE_KEY);
  if (stored && DEVICE_KEY_PATTERN.test(stored)) return stored;
  const created = `android-${Crypto.randomUUID()}`;
  await AsyncStorage.setItem(DEVICE_KEY, created);
  return created;
}

/** Notifications that arrive in the background are shown by the system; this only silences a warning. */
export function registerBackgroundHandler(): void {
  messaging()?.setBackgroundMessageHandler(async () => undefined);
}

/**
 * Asks for the notification permission, registers the FCM token and keeps it fresh while signed in.
 * Best effort: never throws. Returns the function that stops listening.
 */
export async function startPush(baseUrl: string, accessToken: string): Promise<() => void> {
  const fcm = messaging();
  if (!fcm) return () => undefined;
  try {
    // 1 = authorized, 2 = provisional; Android below 13 always reports authorized.
    if ((await fcm.requestPermission()) < 1) return () => undefined;
    const key = await deviceKey();
    const register = async (token: string) => {
      await registerMyDevice(baseUrl, accessToken, Crypto.randomUUID(), key, token);
    };
    await register(await fcm.getToken());
    const stopRefresh = fcm.onTokenRefresh((token) => void register(token).catch(() => undefined));
    const stopMessages = fcm.onMessage((message) => {
      const title = message.notification?.title;
      if (title) Alert.alert(title, message.notification?.body ?? '');
    });
    return () => {
      stopRefresh();
      stopMessages();
    };
  } catch {
    // The token and the error text are never logged: the next sign-in tries again.
    return () => undefined;
  }
}

/** Best effort with a bounded wait so logout is never blocked. */
export async function stopPush(baseUrl: string, accessToken: string): Promise<void> {
  if (!messaging()) return;
  try {
    await Promise.race([
      deviceKey().then((key) => revokeMyDevice(baseUrl, accessToken, key)),
      new Promise((resolve) => setTimeout(resolve, 3000)),
    ]);
  } catch {
    // The destination stays until it is rotated or revoked later.
  }
}
