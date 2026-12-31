import { describe, expect, it } from 'vitest';
import { es } from '../i18n/es';
import { ki } from '../i18n/ki';
import { entryReducer, initialEntry, languagePill, nextLanguage, SPLASH_MS } from './entry';

describe('entry sequence (SCRUM-435)', () => {
  it('starts on the splash and shows it for a short, bounded time', () => {
    expect(initialEntry).toBe('splash');
    expect(SPLASH_MS).toBeGreaterThan(0);
    expect(SPLASH_MS).toBeLessThanOrEqual(3000);
  });

  it('goes splash -> biometric -> password', () => {
    expect(entryReducer('splash', 'splashDone')).toBe('biometric');
    expect(entryReducer('biometric', 'usePassword')).toBe('password');
  });

  it('falls through to the password login when no biometric module exists', () => {
    expect(entryReducer('biometric', 'biometricTap')).toBe('password');
  });

  it('ignores events that do not apply to the current stage', () => {
    expect(entryReducer('password', 'splashDone')).toBe('password');
    expect(entryReducer('splash', 'usePassword')).toBe('splash');
    expect(entryReducer('password', 'biometricTap')).toBe('password');
  });

  it('shows the language pill as the reference does', () => {
    expect(languagePill('es')).toBe('ES / Kichwa');
    expect(languagePill('ki')).toBe('Kichwa / ES');
  });

  it('toggles the language', () => {
    expect(nextLanguage('es')).toBe('ki');
    expect(nextLanguage('ki')).toBe('es');
  });

  it('has Spanish and Kichwa text for every entry string', () => {
    const keys = Object.keys(es).filter((key) => key.startsWith('entry_')) as Array<keyof typeof es>;
    expect(keys.length).toBeGreaterThan(8);
    for (const key of keys) expect(ki[key], key).toBeTruthy();
  });
});
