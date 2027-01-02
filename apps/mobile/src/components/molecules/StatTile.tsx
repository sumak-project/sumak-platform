import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { fontSize, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface StatTileProps {
  value: string;
  label: string;
  icon: IconName;
  /** Which theme color fills the tile. */
  fill: 'brand' | 'plum';
}

/** Coloured activity tile: big number, label and a faint icon watermark. */
export function StatTile({ value, label, icon, fill }: StatTileProps) {
  const { colors } = useTheme();
  return (
    <View
      accessible
      accessibilityLabel={`${label}: ${value}`}
      style={{
        flex: 1,
        backgroundColor: fill === 'brand' ? colors.brand : colors.plum,
        borderRadius: radius.xl,
        padding: space[4],
        gap: space[2],
        overflow: 'hidden',
      }}
    >
      <View style={{ position: 'absolute', right: space[3], bottom: space[3], opacity: 0.25 }}>
        <Icon name={icon} color={colors.onBrand} size={fontSize['2xl'] * 2} />
      </View>
      <Typography variant="display" style={{ color: colors.onBrand, fontWeight: '700' }}>{value}</Typography>
      <Typography variant="subtitle" style={{ color: colors.onBrand }}>{label}</Typography>
    </View>
  );
}
