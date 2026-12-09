import { useCallback } from 'react';
import { usePreferences } from '../preferences/PreferencesContext';
import { translate, translateCode, type Params, type TranslationKey } from './translate';

/** Translation helpers bound to the language chosen in the preferences. */
export function useI18n() {
  const { prefs } = usePreferences();
  const language = prefs.language;
  const t = useCallback((key: TranslationKey, params?: Params) => translate(language, key, params), [language]);
  const code = useCallback((kind: string, value: string) => translateCode(language, kind, value), [language]);
  return { t, code, language };
}

export type { TranslationKey };
