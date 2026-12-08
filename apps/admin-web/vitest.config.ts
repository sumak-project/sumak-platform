import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';

/** Separate from vite.config.ts so the dev proxy logic is not evaluated by the tests. */
export default defineConfig({
  plugins: [react()],
  define: {
    __SUMAK_FIREBASE__: JSON.stringify({}),
    __SUMAK_REALM__: JSON.stringify('sumak-test'),
    __SUMAK_CLIENT_ID__: JSON.stringify('sumak-test-cli'),
    __SUMAK_AUTH_URL__: JSON.stringify(''),
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
    css: { modules: { classNameStrategy: 'non-scoped' } },
    restoreMocks: true,
    unstubGlobals: true,
  },
});
