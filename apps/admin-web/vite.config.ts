import { readFileSync } from 'node:fs';
import { Agent } from 'node:https';
import { homedir } from 'node:os';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv, type ProxyOptions } from 'vite';

/** Local stack: plain HTTP to Keycloak and the gateway, no CA, no Host override. */
function localProxy(env: Record<string, string>, realm: string): Record<string, ProxyOptions> {
  const keycloak = env.SUMAK_KEYCLOAK_TARGET;
  const gateway = env.SUMAK_GATEWAY_TARGET;
  if (!gateway) throw new Error('Missing SUMAK_GATEWAY_TARGET (local mode, see README.md)');
  const base: ProxyOptions = {
    changeOrigin: false,
    timeout: 15000,
    proxyTimeout: 15000,
    // Same as the gateway mode: the BFF keeps CORS closed, so browser context is not forwarded.
    configure: (proxy) => {
      proxy.on('proxyReq', (request) => {
        for (const header of ['origin', 'referer', 'cookie']) request.removeHeader(header);
      });
    },
  };
  return {
    // Keycloak derives the token issuer from Host: send the one the services validate (http://localhost:18080).
    [`^/realms/${realm}/protocol/openid-connect/token$`]: {
      ...base,
      target: keycloak,
      headers: { host: new URL(keycloak).host.replace(/^127\.0\.0\.1/, 'localhost') },
    },
    '^/graphql$': { ...base, target: gateway },
  };
}

function gatewayProxy(env: Record<string, string>, realm: string): Record<string, ProxyOptions> {
  const required = (name: string) => {
    const value = env[name];
    if (!value) throw new Error(`Missing ${name}: copy .env.example to .env.local (see README.md)`);
    return value;
  };
  const target = required('SUMAK_GATEWAY_TARGET');
  const host = required('SUMAK_GATEWAY_HOST');
  const ca = readFileSync(required('SUMAK_GATEWAY_CA').replace(/^~(?=\/)/, homedir()));

  const options: ProxyOptions = {
    target,
    secure: true,
    changeOrigin: false,
    // The ALB name differs from the certificate name: send Host and SNI explicitly.
    headers: { host },
    agent: new Agent({ ca, servername: host, rejectUnauthorized: true, keepAlive: true }),
    timeout: 15000,
    proxyTimeout: 15000,
    configure: (proxy) => {
      // The gateway serves non-browser clients; do not forward browser context.
      proxy.on('proxyReq', (request) => {
        for (const header of ['origin', 'referer', 'cookie']) request.removeHeader(header);
      });
    },
  };

  // Only the two routes the demo needs, matched exactly.
  return {
    [`^/realms/${realm}/protocol/openid-connect/token$`]: options,
    '^/graphql$': options,
  };
}

export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, import.meta.dirname, 'SUMAK_');
  const realm = env.SUMAK_REALM || 'sumak-dev';
  if (!/^[a-z0-9-]+$/.test(realm)) throw new Error('Invalid SUMAK_REALM');

  const clientId = env.SUMAK_CLIENT_ID || `${realm}-cli`;
  if (!/^[A-Za-z0-9._-]+$/.test(clientId)) throw new Error('Invalid SUMAK_CLIENT_ID');
  const local = Boolean(env.SUMAK_KEYCLOAK_TARGET);

  // Public Firebase web identifiers (not secrets); push stays disabled while any is missing.
  const firebase = {
    apiKey: env.SUMAK_FIREBASE_API_KEY || '',
    authDomain: env.SUMAK_FIREBASE_AUTH_DOMAIN || '',
    projectId: env.SUMAK_FIREBASE_PROJECT_ID || '',
    messagingSenderId: env.SUMAK_FIREBASE_MESSAGING_SENDER_ID || '',
    appId: env.SUMAK_FIREBASE_APP_ID || '',
    vapidKey: env.SUMAK_FIREBASE_VAPID_KEY || '',
  };

  return {
    plugins: [react()],
    define: {
      __SUMAK_FIREBASE__: JSON.stringify(firebase),
      __SUMAK_REALM__: JSON.stringify(realm),
      __SUMAK_CLIENT_ID__: JSON.stringify(clientId),
      // Browser-facing Keycloak URL for the login redirect; empty means the page origin.
      __SUMAK_AUTH_URL__: JSON.stringify(env.SUMAK_AUTH_URL || ''),
    },
    server: {
      port: 5173,
      strictPort: true,
      // true lets a phone on the same network use this proxy (plain HTTP).
      host: env.SUMAK_PROXY_LAN === 'true' ? true : 'localhost',
      proxy: command !== 'serve' ? undefined : local ? localProxy(env, realm) : gatewayProxy(env, realm),
    },
  };
});
