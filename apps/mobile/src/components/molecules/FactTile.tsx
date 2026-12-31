import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';

/** Grey tile with a small caps label and a bold value (MONTO ASIGNADO, PLAZO...). */
export function FactTile({ label, value }: { label: string; value: string }) {
  const { colors } = useTheme();
  return (
    <View accessible accessibilityLabel={`${label}: ${value}`} style={{ flex: 1, backgroundColor: colors.tintGrey, borderRadius: radius.lg, padding: space[3], gap: space[1] }}>
      <Typography variant="label" tone="muted">{label}</Typography>
      <Typography style={{ fontWeight: '700' }}>{value}</Typography>
    </View>
  );
}
