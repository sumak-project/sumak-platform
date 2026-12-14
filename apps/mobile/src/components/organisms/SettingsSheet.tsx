import React from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { LANGUAGES } from '../../i18n/translate';
import { usePreferences } from '../../preferences/PreferencesContext';
import { TEXT_SIZES, THEMES } from '../../theme/tokens';
import { Button } from '../atoms/Button';
import { Typography } from '../atoms/Typography';
import { SegmentedControl } from '../molecules/SegmentedControl';
import { Sheet } from '../molecules/Sheet';

const THEME_ICONS = { system: 'system', light: 'sun', dark: 'moon' } as const;

/** Theme, language and text size; available before and after sign-in. */
export function SettingsSheet({ onClose }: { onClose: () => void }) {
  const { t } = useI18n();
  const { prefs, update } = usePreferences();
  return (
    <Sheet onDismiss={onClose}>
      <Typography variant="title">{t('settings')}</Typography>
      <SegmentedControl
        label={t('settings_theme')}
        value={prefs.theme}
        onChange={(theme) => update({ theme })}
        options={THEMES.map((value) => ({ value, icon: THEME_ICONS[value], label: t(`settings_theme_${value}` as const) }))}
      />
      <SegmentedControl
        label={t('settings_language')}
        value={prefs.language}
        onChange={(language) => update({ language })}
        options={LANGUAGES.map((value) => ({ value, label: t(`settings_language_${value}` as const) }))}
      />
      <SegmentedControl
        label={t('settings_text_size')}
        value={prefs.textSize}
        onChange={(textSize) => update({ textSize })}
        options={TEXT_SIZES.map((value) => ({ value, label: t(`settings_text_size_${value}` as const) }))}
      />
      <Typography variant="caption" tone="muted">{t('settings_note')}</Typography>
      <Button title={t('close')} variant="secondary" onPress={onClose} />
    </Sheet>
  );
}
