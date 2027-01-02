import React from 'react';
import { View } from 'react-native';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import type { TranslationKey } from '../../i18n/translate';
import { radius, space } from '../../theme/tokens';

/** Thank-you screen (vote by default, surveys pass their own text): concentric rings around a check, the action bar to return to the menu is the layout footer. */
export function ThanksScreen({ body = 'vote_thanks_body' }: { body?: TranslationKey } = {}) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const ring = (size: number, bg: string, children?: React.ReactNode) => (
    <View style={{ width: size, height: size, borderRadius: radius.pill, backgroundColor: bg, alignItems: 'center', justifyContent: 'center' }}>
      {children}
    </View>
  );
  return (
    <View style={{ flex: 1, justifyContent: 'center', gap: space[5], paddingVertical: space[7] }}>
      <View style={{ alignItems: 'center' }}>
        {ring(space[8] * 3, colors.tintBlue,
          ring(space[8] * 2, colors.tintGrey,
            ring(space[8] + space[5], colors.brand, <Icon name="check" color={colors.onBrand} size={space[7]} />)))}
      </View>
      <Typography variant="display" tone="primary" align="center" accessibilityRole="header">{t('vote_thanks_title')}</Typography>
      <Typography tone="muted" align="center">{t(body)}</Typography>
    </View>
  );
}
