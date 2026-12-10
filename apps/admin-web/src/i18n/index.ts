import { es, type TranslationKey } from './es';
import { ki } from './ki';

export type { TranslationKey } from './es';

/** Languages available in the interface. Add one here, its dictionary file and its label key. */
export const LANGUAGES = ['es', 'ki'] as const;
export type Language = (typeof LANGUAGES)[number];

const dictionaries: Record<Language, Partial<Record<TranslationKey, string>>> = { es, ki };

export type Params = Record<string, string | number>;
export type Translator = (key: TranslationKey, params?: Params) => string;

const interpolate = (text: string, params?: Params): string =>
  params ? text.replace(/\{(\w+)\}/g, (match, name: string) => String(params[name] ?? match)) : text;

export function translate(language: Language, key: TranslationKey, params?: Params): string {
  return interpolate(dictionaries[language][key] ?? es[key], params);
}

export const hasKey = (key: string): key is TranslationKey => key in es;

/**
 * Label for a server-provided code (role, status, scope, action): translated when the dictionary knows
 * `<prefix>_<code>`, otherwise the raw code, so a new backend value never breaks or blanks the screen.
 */
export function translateCode(language: Language, prefix: string, code: string): string {
  const key = `${prefix}_${code}`;
  return hasKey(key) ? translate(language, key) : code;
}
