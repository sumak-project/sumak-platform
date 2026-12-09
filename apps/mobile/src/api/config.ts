import Constants from 'expo-constants';
import { Platform } from 'react-native';
import { parseUrls } from './failover';

// Port of the development proxy served by apps/admin-web.
const PROXY_PORT = 5173;

function defaultBaseUrl(): string {
  // On a device, the proxy runs on the same laptop that serves the Metro bundle.
  const metroHost = Constants.expoConfig?.hostUri?.split(':')[0];
  const host = Platform.OS === 'web' || !metroHost ? 'localhost' : metroHost;
  return `http://${host}:${PROXY_PORT}`;
}

// Set by app.config.js when APP_ENV is used; undefined in the local proxy setup.
export const APP_ENV = process.env.EXPO_PUBLIC_APP_ENV;

// Ordered base URLs: the environment DNS name first, then an optional fallback (see failover.ts).
// With APP_ENV the gateway is called directly; an empty list means the environment is not available.
export const API_BASE_URLS: string[] = APP_ENV
  ? parseUrls(process.env.EXPO_PUBLIC_API_BASE_URLS)
  : [process.env.EXPO_PUBLIC_API_BASE_URL || defaultBaseUrl()];
export const REALM = process.env.EXPO_PUBLIC_REALM || 'sumak-dev';
