import React from 'react';
import { View } from 'react-native';
import { Icon } from '../components/atoms/Icon';
import { Typography } from '../components/atoms/Typography';
import { useI18n } from '../i18n/I18nContext';
import type { TranslationKey } from '../i18n/translate';
import { useTheme } from '../preferences/PreferencesContext';
import { radius, space } from '../theme/tokens';

/** Honest placeholder for a feature that is not built yet: never fakes a result. The return action is the layout footer. */
export function UnderConstructionScreen({ body = 'under_construction_body' }: { body?: TranslationKey } = {}) {
  const { t } = useI18n();
  const { colors } = useTheme();
  return (
    <View style={{ flex: 1, justifyContent: 'center', alignItems: 'center', gap: space[4], paddingVertical: space[7] }}>
      <View
        style={{
          width: space[8] * 2,
          height: space[8] * 2,
          borderRadius: radius.pill,
          backgroundColor: colors.tintGrey,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Icon name="wrench" color={colors.brand} size={space[8]} />
      </View>
      <Typography variant="display" tone="primary" align="center" accessibilityRole="header">{t('under_construction_title')}</Typography>
      <Typography tone="muted" align="center">{t(body)}</Typography>
    </View>
  );
}
