import { createRequire } from 'node:module';
import { afterEach, describe, expect, it } from 'vitest';

const require = createRequire(__filename);
const load = () => {
  delete require.cache[require.resolve('../../environments.js')];
  return require('../../environments.js') as { environment: (id: string) => { apiBaseUrls: string[] } };
};

afterEach(() => {
  delete process.env.SUMAK_QA_FALLBACK_URL;
  delete process.env.SUMAK_QA_API_URL;
  delete process.env.SUMAK_PROD_API_URL;
  delete process.env.SUMAK_PROD_FALLBACK_URL;
});

describe('environments', () => {
  it('QA is the DNS name alone until a fallback is injected, then DNS first', () => {
    expect(load().environment('qa').apiBaseUrls).toEqual(['https://qa.184-192-217-29.sslip.io']);
    process.env.SUMAK_QA_FALLBACK_URL = 'https://qa-alb.example.com/';
    expect(load().environment('qa').apiBaseUrls).toEqual(['https://qa.184-192-217-29.sslip.io', 'https://qa-alb.example.com']);
  });

  it('allows the QA API URL to be overridden', () => {
    process.env.SUMAK_QA_API_URL = 'https://qa-api.example.com/';
    expect(load().environment('qa').apiBaseUrls).toEqual(['https://qa-api.example.com']);
  });

  it('PROD defaults to the QA name with qa replaced by prod, overridable', () => {
    expect(load().environment('prod').apiBaseUrls).toEqual(['https://alomotolenninprod1.distribuidauce.org']);
    process.env.SUMAK_PROD_API_URL = 'https://real.example.com';
    process.env.SUMAK_PROD_FALLBACK_URL = 'https://real.example.com';
    expect(load().environment('prod').apiBaseUrls).toEqual(['https://real.example.com']);
  });

  it('rejects a non-https address', () => {
    process.env.SUMAK_QA_FALLBACK_URL = 'http://insecure.example.com';
    expect(() => load().environment('qa')).toThrow(/https/);
  });
});
