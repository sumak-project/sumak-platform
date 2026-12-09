import { defineConfig } from 'vitest/config';

// Pure-logic tests only (tokens, i18n, preferences, sections): nothing here imports react-native.
export default defineConfig({ test: { environment: 'node', include: ['src/**/*.test.ts'] } });
