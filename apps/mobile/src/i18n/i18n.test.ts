import { describe, expect, it } from 'vitest';
import { es } from './es';
import { ki } from './ki';
import { translate, type TranslationKey } from './translate';

describe('i18n', () => {
  it('every Kichwa key exists in the Spanish source', () => {
    expect(Object.keys(ki).filter((key) => !(key in es))).toEqual([]);
  });

  it('falls back to Spanish for a key without Kichwa', () => {
    const missing = (Object.keys(es) as TranslationKey[]).find((key) => !(key in ki))!;
    expect(translate('ki', missing)).toBe(es[missing]);
  });

  it('uses Kichwa when present', () => {
    expect(translate('ki', 'logout')).toBe('Llukshina');
  });

  it('replaces placeholders and keeps unknown ones', () => {
    expect(translate('es', 'home_welcome', { name: 'Ana' })).toBe('Hola, Ana');
    expect(translate('es', 'home_welcome', {})).toBe('Hola, {name}');
  });

  it('provides the citizen-only sign-in error in Spanish and Kichwa', () => {
    expect(translate('es', 'error_citizen_only')).toBeTruthy();
    expect(ki.error_citizen_only).toBeTruthy();
  });
});
