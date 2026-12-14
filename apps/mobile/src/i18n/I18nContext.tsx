import { useCallback } from 'react';
import { usePreferences } from '../preferences/PreferencesContext';
import { translate, type Params, type TranslationKey } from './translate';

/** Translation helpers bound to the language chosen in the preferences. */
export function useI18n() {
  const { prefs } = usePreferences();
  const language = prefs.language;
  const t = useCallback((key: TranslationKey, params?: Params) => translate(language, key, params), [language]);
  return { t, language };
}

export type { TranslationKey };
