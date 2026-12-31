import type { Language } from '../i18n/translate';

/** Entry sequence before sign-in: splash, then the biometric screen, then the password login. */
export type EntryStage = 'splash' | 'biometric' | 'password';
export type EntryEvent = 'splashDone' | 'usePassword' | 'biometricTap';

export const initialEntry: EntryStage = 'splash';
/** Time the splash stays on screen. */
export const SPLASH_MS = 1800;

/**
 * Pure stage machine. There is no native biometric module, so tapping the sensor falls through to the
 * password login instead of pretending to authenticate.
 */
export function entryReducer(stage: EntryStage, event: EntryEvent): EntryStage {
  if (stage === 'splash' && event === 'splashDone') return 'biometric';
  if (stage === 'biometric' && (event === 'usePassword' || event === 'biometricTap')) return 'password';
  return stage;
}

/** Label of the language pill: the active language first. */
export const languagePill = (language: Language): string => (language === 'es' ? 'ES / Kichwa' : 'Kichwa / ES');

export const nextLanguage = (language: Language): Language => (language === 'es' ? 'ki' : 'es');
