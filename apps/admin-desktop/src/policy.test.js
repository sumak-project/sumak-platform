import { createRequire } from 'node:module';
import { describe, expect, it } from 'vitest';

const require = createRequire(import.meta.url);
const policy = require('./policy.js');
const { createLogger } = require('./logger.js');

describe('environment selection', () => {
  it('prefers the variable, then --env, then the packaged one, then qa', () => {
    expect(policy.pickEnvironmentId({ envVar: 'DEV', argv: ['--env=qa'], packaged: 'prod' })).toBe('dev');
    expect(policy.pickEnvironmentId({ argv: ['x', '--env=prod'], packaged: 'dev' })).toBe('prod');
    expect(policy.pickEnvironmentId({ packaged: 'dev' })).toBe('dev');
    expect(policy.pickEnvironmentId({})).toBe('qa');
  });

  it('rejects an unknown environment and a non-https URL', () => {
    expect(() => policy.resolveEnvironment('staging')).toThrow(/SUMAK_ENV/);
    expect(() => policy.resolveEnvironment('prod', { prodUrl: 'http://x.example' })).toThrow(/https/);
  });

  it('prod is unavailable until a URL is supplied', () => {
    expect(policy.resolveEnvironment('prod').url).toBe('');
    expect(policy.resolveEnvironment('prod', { prodUrl: 'https://sumak.example/' }).origins).toEqual(['https://sumak.example']);
  });
});

describe('navigation policy', () => {
  const qa = policy.resolveEnvironment('qa');

  it('stays inside the environment origin', () => {
    expect(policy.isAllowedNavigation(`${qa.url}/login`, qa)).toBe(true);
    expect(policy.isAllowedNavigation('https://evil.example/', qa)).toBe(false);
    expect(policy.isAllowedNavigation(`${qa.url}.evil.example/`, qa)).toBe(false);
    expect(policy.isAllowedNavigation('http://alomotolenninqa1.distribuidauce.org/', qa)).toBe(false);
    expect(policy.isAllowedNavigation('not a url', qa)).toBe(false);
  });

  it('opens only plain https links externally', () => {
    expect(policy.isExternalOpenable('https://t.me/bot')).toBe(true);
    for (const bad of ['http://x.example', 'file:///etc/passwd', 'javascript:alert(1)', 'https://user:pw@x.example', 'tg://x', ''])
      expect(policy.isExternalOpenable(bad)).toBe(false);
  });
});

describe('self-signed trust (DEV only)', () => {
  const dev = policy.resolveEnvironment('dev');
  const qa = policy.resolveEnvironment('qa');
  const pem = '-----BEGIN CERTIFICATE-----\nAAAA\nBBBB\n-----END CERTIFICATE-----\n';
  const host = new URL(dev.url).hostname;

  it('trusts the configured certificate for the DEV host', () => {
    expect(policy.isTrustedSelfSigned({ hostname: host, certificatePem: pem.replace('\n', '\r\n'), environment: dev, trustedPem: pem })).toBe(true);
  });

  it('rejects another certificate, another host, no configured certificate and other environments', () => {
    const other = pem.replace('AAAA', 'CCCC');
    expect(policy.isTrustedSelfSigned({ hostname: host, certificatePem: other, environment: dev, trustedPem: pem })).toBe(false);
    expect(policy.isTrustedSelfSigned({ hostname: 'evil.example', certificatePem: pem, environment: dev, trustedPem: pem })).toBe(false);
    expect(policy.isTrustedSelfSigned({ hostname: host, certificatePem: pem, environment: dev, trustedPem: '' })).toBe(false);
    expect(policy.isTrustedSelfSigned({ hostname: new URL(qa.url).hostname, certificatePem: pem, environment: qa, trustedPem: pem })).toBe(false);
  });
});

describe('unavailable page and logger', () => {
  it('escapes text in the page', () => {
    expect(policy.unavailablePage({ name: '<b>x</b>' }, '"a"&')).not.toMatch(/<b>/);
  });

  it('logs JSON with the standard fields and hides DEBUG by default', () => {
    const lines = [];
    const log = createLogger({ service: 'admin-desktop', version: '1', environment: 'qa', write: (l) => lines.push(JSON.parse(l)) });
    log.debug('hidden');
    log.info('shown', { operation: 'x' });
    expect(lines).toHaveLength(1);
    expect(Object.keys(lines[0])).toEqual(
      expect.arrayContaining(['timestamp', 'level', 'service', 'version', 'environment', 'message', 'correlation_id', 'operation']),
    );
    expect(lines[0].level).toBe('INFO');
  });
});
