import type { Language } from '../i18n/translate';
import { TEXT_SIZES, THEMES } from '../theme/tokens';
import type { TextSize, ThemeName } from '../theme/tokens';

export interface Preferences {
  theme: ThemeName;
  language: Language;
  textSize: TextSize;
}

export const DEFAULT_PREFERENCES: Preferences = { theme: 'system', language: 'es', textSize: 'md' };

/** Reads a stored value defensively: anything unexpected falls back to the defaults. */
export function parsePreferences(raw: string | null): Preferences {
  if (!raw) return DEFAULT_PREFERENCES;
  try {
    const value = JSON.parse(raw) as Partial<Preferences>;
    return {
      theme: THEMES.includes(value.theme as ThemeName) ? (value.theme as ThemeName) : DEFAULT_PREFERENCES.theme,
      language: value.language === 'ki' ? 'ki' : 'es',
      textSize: TEXT_SIZES.includes(value.textSize as TextSize)
        ? (value.textSize as TextSize)
        : DEFAULT_PREFERENCES.textSize,
    };
  } catch {
    return DEFAULT_PREFERENCES;
  }
}
