import AsyncStorage from '@react-native-async-storage/async-storage';
import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { useColorScheme } from 'react-native';
import { DEFAULT_PREFERENCES, parsePreferences, type Preferences } from './parse';
import { themes, textScale, fontSize as sizes } from '../theme/tokens';
import type { FontSize, ThemeColors } from '../theme/tokens';

const STORAGE_KEY = 'sumak.preferences';

interface PreferencesValue {
  prefs: Preferences;
  update: (patch: Partial<Preferences>) => void;
  mode: 'light' | 'dark';
  colors: ThemeColors;
  /** Font size in dp for a token, multiplied by the user's text-size preference. */
  fs: (size: FontSize) => number;
}

const PreferencesContext = createContext<PreferencesValue | null>(null);

/** Theme, language and text size, persisted on the device (no personal data) and applied app-wide. */
export function PreferencesProvider({ children }: { children: React.ReactNode }) {
  const [prefs, setPrefs] = useState<Preferences>(DEFAULT_PREFERENCES);
  const system = useColorScheme();

  useEffect(() => {
    let active = true;
    AsyncStorage.getItem(STORAGE_KEY)
      .then((raw) => active && setPrefs(parsePreferences(raw)))
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  const update = useCallback((patch: Partial<Preferences>) => {
    setPrefs((current) => {
      const next = { ...current, ...patch };
      AsyncStorage.setItem(STORAGE_KEY, JSON.stringify(next)).catch(() => undefined);
      return next;
    });
  }, []);

  const value = useMemo<PreferencesValue>(() => {
    const mode = prefs.theme === 'system' ? (system === 'dark' ? 'dark' : 'light') : prefs.theme;
    const scale = textScale[prefs.textSize];
    return { prefs, update, mode, colors: themes[mode], fs: (size) => Math.round(sizes[size] * scale) };
  }, [prefs, system, update]);

  return <PreferencesContext.Provider value={value}>{children}</PreferencesContext.Provider>;
}

export function usePreferences(): PreferencesValue {
  const value = useContext(PreferencesContext);
  if (!value) throw new Error('PreferencesProvider is missing');
  return value;
}

/** Shortcut for components: the active colors and the scaled font size. */
export function useTheme() {
  const { colors, fs, mode } = usePreferences();
  return { colors, fs, mode };
}
