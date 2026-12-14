import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';
import type { Tone } from '../atoms/Chip';

export function Notice({ tone = 'neutral', children }: { tone?: Tone; children: string }) {
  const { colors } = useTheme();
  const palette = {
    neutral: { bg: colors.surfaceSunken, fg: colors.text },
    success: { bg: colors.successBg, fg: colors.successText },
    warning: { bg: colors.warningBg, fg: colors.warningText },
    danger: { bg: colors.dangerBg, fg: colors.dangerText },
  }[tone];
  return (
    <View
      accessibilityLiveRegion={tone === 'danger' ? 'assertive' : 'polite'}
      style={{ backgroundColor: palette.bg, borderRadius: radius.md, padding: space[3] }}
    >
      <Typography variant="caption" style={{ color: palette.fg }}>
        {children}
      </Typography>
    </View>
  );
}
