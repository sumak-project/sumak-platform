import { describe, expect, it } from 'vitest';
import { es } from './es';
import { ki } from './ki';
import { translate, translateCode, type TranslationKey } from './translate';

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
    expect(translate('es', 'users_count', { count: 3 })).toBe('3 usuarios');
    expect(translate('es', 'home_welcome', {})).toBe('Hola, {name}');
  });

  it('translates server codes and falls back to the raw code', () => {
    expect(translateCode('es', 'status', 'ACTIVE')).toBe('Activo');
    expect(translateCode('es', 'role', 'NEW_ROLE')).toBe('NEW_ROLE');
  });
});
