import { describe, expect, it } from 'vitest';
import { es } from './es';
import { hasKey, translate, translateCode } from './index';
import { ki } from './ki';

const placeholders = (text: string) => [...text.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();

describe('translate', () => {
  it('returns Spanish for es', () => {
    expect(translate('es', 'nav_home')).toBe(es.nav_home);
  });

  it('returns Kichwa when the key exists', () => {
    expect(translate('ki', 'nav_home')).toBe(ki.nav_home);
    expect(ki.nav_home).not.toBe(es.nav_home);
  });

  it('falls back to Spanish when the Kichwa key is missing', () => {
    const missing = (Object.keys(es) as (keyof typeof es)[]).find((key) => !(key in ki));
    expect(missing, 'ki.ts is complete, so the fallback cannot be exercised with real keys').toBeDefined();
    expect(translate('ki', missing!)).toBe(es[missing!]);
  });

  it('interpolates {name} and keeps unknown placeholders visible', () => {
    expect(translate('es', 'telegram_greeting_named', { name: 'Ana' })).toBe('Hola, Ana.');
    expect(translate('es', 'telegram_greeting_named', {})).toBe('Hola, {name}.');
    expect(translate('es', 'users_count', { count: 3 })).toBe('3 usuarios');
  });
});

describe('translateCode', () => {
  it('returns the label of a known server code', () => {
    expect(translateCode('es', 'status', 'ACTIVE')).toBe(es.status_ACTIVE);
    expect(translateCode('ki', 'status', 'ACTIVE')).toBe(ki.status_ACTIVE);
  });

  it('returns the raw code when unknown', () => {
    expect(translateCode('es', 'status', 'BRAND_NEW')).toBe('BRAND_NEW');
    expect(hasKey('status_BRAND_NEW')).toBe(false);
  });
});

describe('dictionary consistency', () => {
  const kiEntries = Object.entries(ki) as [string, string][];

  it('every Kichwa key exists in the Spanish source', () => {
    const orphans = kiEntries.map(([key]) => key).filter((key) => !(key in es));
    expect(orphans).toEqual([]);
  });

  it('every placeholder of a Kichwa entry exists in the Spanish entry', () => {
    const bad = kiEntries
      .map(([key, text]) => ({ key, extra: placeholders(text).filter((p) => !placeholders((es as Record<string, string>)[key] ?? '').includes(p)) }))
      .filter((entry) => entry.extra.length > 0);
    expect(bad).toEqual([]);
  });

  it('no entry is empty', () => {
    expect(Object.entries(es).filter(([, v]) => !v.trim())).toEqual([]);
    expect(kiEntries.filter(([, v]) => !v.trim())).toEqual([]);
  });
});
