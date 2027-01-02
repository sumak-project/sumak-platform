import React from 'react';
import { Image, View } from 'react-native';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';

interface FooterLogosProps {
  /** Heading above the logos (default: the joint-initiative label). */
  label?: string;
  /** Line under the logos. */
  caption?: string;
  /** Text drawn over the navy splash instead of the page background. */
  onSplash?: boolean;
}

export function FooterLogos({ label, caption, onSplash }: FooterLogosProps = {}) {
  const { t } = useI18n();
  const { colors } = useTheme();
  return (
    <View style={{ alignItems: 'center', paddingVertical: space[4], gap: space[2] }}>
      <Typography variant="label" tone="muted" style={onSplash ? { color: colors.onSplash } : undefined}>{label ?? t('footer_initiative')}</Typography>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[4], backgroundColor: colors.logoTile, borderRadius: radius.md, padding: space[2] }}>
        <Image source={require('../../../assets/logo_uce.jpeg')} style={{ width: 50, height: 50 }} resizeMode="contain" accessibilityIgnoresInvertColors />
        <Image source={require('../../../assets/logoPedroMoncayo.jpeg')} style={{ width: 60, height: 40 }} resizeMode="contain" accessibilityIgnoresInvertColors />
      </View>
      {caption && <Typography variant="caption" align="center" style={{ color: colors.onSplashSoft }}>{caption}</Typography>}
    </View>
  );
}
