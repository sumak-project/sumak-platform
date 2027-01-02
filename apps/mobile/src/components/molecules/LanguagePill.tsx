import React from 'react';
import { Pressable } from 'react-native';
import { log } from '../../api/log';
import { useI18n } from '../../i18n/I18nContext';
import { languagePill, nextLanguage } from '../../screens/entry';
import { usePreferences, useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';

/** "ES / Kichwa" pill of the reference app bar: one tap switches the language (same preference as Settings). */
export function LanguagePill() {
  const { colors } = useTheme();
  const { t, language } = useI18n();
  const { update } = usePreferences();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('entry_language_toggle')}
      onPress={() => {
        log('INFO', { operation: 'language_toggle', message: 'Language switched from the app bar' });
        update({ language: nextLanguage(language) });
      }}
      hitSlop={space[2]}
      style={{
        backgroundColor: colors.surfaceSunken,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.pill,
        paddingHorizontal: space[3],
        paddingVertical: space[2],
      }}
    >
      <Typography variant="body" tone="primary" style={{ fontWeight: '700' }}>{languagePill(language)}</Typography>
    </Pressable>
  );
}
