import { es, type TranslationKey } from './es';
import { ki } from './ki';

export type { TranslationKey };
export type Language = 'es' | 'ki';
export const LANGUAGES: Language[] = ['es', 'ki'];

const dictionaries: Record<Language, Partial<Record<TranslationKey, string>>> = { es, ki };

export type Params = Record<string, string | number>;

/** Selected language, then Spanish; `{name}` placeholders are replaced from params. */
export function translate(language: Language, key: TranslationKey, params?: Params): string {
  const text: string = dictionaries[language][key] ?? es[key];
  return params ? text.replace(/\{(\w+)\}/g, (match, name) => String(params[name] ?? match)) : text;
}

/** Server codes (role, status, scope, action): translated by prefix, raw code when unknown. */
export function translateCode(language: Language, kind: string, value: string): string {
  const key = `${kind}_${value}`;
  return key in es ? translate(language, key as TranslationKey) : value;
}
