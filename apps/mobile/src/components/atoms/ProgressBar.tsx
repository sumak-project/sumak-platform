import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';

/** Horizontal progress bar; `label` is read by screen readers (e.g. "Progreso 65%"). */
export function ProgressBar({ value, tone = 'brand', label }: { value: number; tone?: 'brand' | 'crimson'; label: string }) {
  const { colors } = useTheme();
  const percent = Math.min(100, Math.max(0, value));
  return (
    <View
      accessible
      accessibilityRole="progressbar"
      accessibilityLabel={label}
      accessibilityValue={{ min: 0, max: 100, now: percent }}
      style={{ height: space[2], borderRadius: radius.pill, backgroundColor: colors.tintGrey, overflow: 'hidden' }}
    >
      <View style={{ width: `${percent}%`, height: '100%', borderRadius: radius.pill, backgroundColor: tone === 'crimson' ? colors.crimson : colors.brand }} />
    </View>
  );
}
