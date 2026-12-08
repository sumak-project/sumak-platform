import { createContext, useContext } from 'react';
import { translate, translateCode, type Language, type Translator } from './index';

export interface I18n {
  language: Language;
  t: Translator;
  /** Translates a server code such as a role or a status; falls back to the code itself. */
  code: (prefix: string, value: string) => string;
}

export const makeI18n = (language: Language): I18n => ({
  language,
  t: (key, params) => translate(language, key, params),
  code: (prefix, value) => translateCode(language, prefix, value),
});

export const I18nContext = createContext<I18n>(makeI18n('es'));

export const useI18n = (): I18n => useContext(I18nContext);
export const useT = (): Translator => useContext(I18nContext).t;
