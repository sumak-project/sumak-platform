import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { I18nContext, makeI18n } from '../i18n/I18nContext';
import { LANGUAGES, type Language } from '../i18n';

/** Option lists drive both the validation of stored values and the settings menu. */
export const THEMES = ['system', 'light', 'dark'] as const;
export const TEXT_SIZES = ['sm', 'md', 'lg', 'xl'] as const;
export type ThemeChoice = (typeof THEMES)[number];
export type TextSize = (typeof TEXT_SIZES)[number];

interface Preferences {
  theme: ThemeChoice;
  language: Language;
  textSize: TextSize;
}

const STORAGE_KEY = 'sumak.preferences';
const DEFAULTS: Preferences = { theme: 'system', language: 'es', textSize: 'md' };

const oneOf = <T extends string>(options: readonly T[], value: unknown, fallback: T): T =>
  options.includes(value as T) ? (value as T) : fallback;

function load(): Preferences {
  try {
    const raw = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '{}') as Partial<Preferences>;
    return {
      theme: oneOf(THEMES, raw.theme, DEFAULTS.theme),
      language: oneOf(LANGUAGES, raw.language, DEFAULTS.language),
      textSize: oneOf(TEXT_SIZES, raw.textSize, DEFAULTS.textSize),
    };
  } catch {
    return DEFAULTS;
  }
}

const darkQuery = '(prefers-color-scheme: dark)';
const resolveTheme = (choice: ThemeChoice): 'light' | 'dark' =>
  choice === 'system' ? (window.matchMedia(darkQuery).matches ? 'dark' : 'light') : choice;

/** Applies the stored theme and size to <html> before React renders, so there is no flash. */
export function applyPreferences({ theme, textSize, language }: Preferences = load()): void {
  const root = document.documentElement;
  root.dataset.theme = resolveTheme(theme);
  root.dataset.textSize = textSize;
  root.lang = language === 'ki' ? 'qu' : language;
}

interface PreferencesApi extends Preferences {
  setTheme: (theme: ThemeChoice) => void;
  setLanguage: (language: Language) => void;
  setTextSize: (size: TextSize) => void;
}

const PreferencesContext = createContext<PreferencesApi | null>(null);

export function PreferencesProvider({ children }: { children: ReactNode }) {
  const [preferences, setPreferences] = useState<Preferences>(load);

  useEffect(() => {
    applyPreferences(preferences);
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(preferences));
    } catch {
      /* Storage blocked: the preference lasts for this visit only. */
    }
  }, [preferences]);

  // "System" follows the operating system while the page is open.
  useEffect(() => {
    if (preferences.theme !== 'system') return;
    const query = window.matchMedia(darkQuery);
    const onChange = () => applyPreferences(preferences);
    query.addEventListener('change', onChange);
    return () => query.removeEventListener('change', onChange);
  }, [preferences]);

  const patch = useCallback((change: Partial<Preferences>) => setPreferences((p) => ({ ...p, ...change })), []);
  const api = useMemo<PreferencesApi>(
    () => ({
      ...preferences,
      setTheme: (theme) => patch({ theme }),
      setLanguage: (language) => patch({ language }),
      setTextSize: (textSize) => patch({ textSize }),
    }),
    [preferences, patch],
  );
  const i18n = useMemo(() => makeI18n(preferences.language), [preferences.language]);

  return (
    <PreferencesContext.Provider value={api}>
      <I18nContext.Provider value={i18n}>{children}</I18nContext.Provider>
    </PreferencesContext.Provider>
  );
}

export function usePreferences(): PreferencesApi {
  const context = useContext(PreferencesContext);
  if (!context) throw new Error('usePreferences outside PreferencesProvider');
  return context;
}
