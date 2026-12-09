import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { Typography } from './Typography';

export type Tone = 'neutral' | 'success' | 'warning' | 'danger';

export function Chip({ tone = 'neutral', children }: { tone?: Tone; children: string }) {
  const { colors } = useTheme();
  const palette = {
    neutral: { bg: colors.surfaceSunken, fg: colors.textMuted },
    success: { bg: colors.successBg, fg: colors.successText },
    warning: { bg: colors.warningBg, fg: colors.warningText },
    danger: { bg: colors.dangerBg, fg: colors.dangerText },
  }[tone];
  return (
    <View
      style={{
        backgroundColor: palette.bg,
        borderRadius: radius.pill,
        paddingHorizontal: space[3],
        paddingVertical: space[1],
        alignSelf: 'flex-start',
      }}
    >
      <Typography variant="caption" style={{ color: palette.fg, fontWeight: '600' }}>
        {children}
      </Typography>
    </View>
  );
}
