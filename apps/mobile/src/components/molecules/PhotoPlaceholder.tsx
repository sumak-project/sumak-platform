import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { heroHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface PhotoPlaceholderProps {
  /** Pill drawn over the picture (project status, ANTES, PROGRESO). */
  pill?: string;
  pillTone?: 'light' | 'brand' | 'grey';
  icon?: IconName;
  height?: number;
  width?: number;
}

/** No real photos or map before the media service exists: a tinted block with an icon and an optional pill. */
export function PhotoPlaceholder({ pill, pillTone = 'light', icon = 'image', height = heroHeight, width }: PhotoPlaceholderProps) {
  const { colors } = useTheme();
  const fill = pillTone === 'brand' ? colors.brand : pillTone === 'grey' ? colors.disabled : colors.surface;
  const text = pillTone === 'light' ? colors.text : colors.onBrand;
  return (
    <View
      accessibilityElementsHidden={!pill}
      style={{ height, width, backgroundColor: colors.tintGrey, borderRadius: radius.xl, alignItems: 'center', justifyContent: 'center', overflow: 'hidden' }}
    >
      <Icon name={icon} color={colors.textMuted} size={height / 3} />
      {pill ? (
        <View style={{ position: 'absolute', left: space[3], top: space[3], backgroundColor: fill, borderRadius: radius.pill, paddingHorizontal: space[3], paddingVertical: space[1] }}>
          <Typography variant="label" style={{ color: text }}>{pill}</Typography>
        </View>
      ) : null}
    </View>
  );
}
