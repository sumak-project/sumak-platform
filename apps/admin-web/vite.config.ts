import { readFileSync } from 'node:fs';
import { Agent } from 'node:https';
import { homedir } from 'node:os';
import react from '@vitejs/plugin-react';
import { defineConfig, loadEnv, type ProxyOptions } from 'vite';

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

  return {
    plugins: [react()],
    define: { __SUMAK_REALM__: JSON.stringify(realm) },
    server: {
      port: 5173,
      strictPort: true,
      // true lets a phone on the same network use this proxy (plain HTTP).
      host: env.SUMAK_PROXY_LAN === 'true' ? true : 'localhost',
      proxy: command === 'serve' ? gatewayProxy(env, realm) : undefined,
    },
  };
});
