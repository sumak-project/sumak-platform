import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

/** Tappable menu row: round icon, title, one-line description and a chevron (reference design). */
export type CardTint = 'blue' | 'lilac' | 'pink' | 'grey';

export function ActionCard({ title, subtitle, icon, onPress, tint }: { title: string; subtitle: string; icon: IconName; onPress: () => void; tint?: CardTint }) {
  const { colors } = useTheme();
  const tints = { blue: colors.tintBlue, lilac: colors.tintLilac, pink: colors.tintPink, grey: colors.tintGrey };
  const circleBg = tint ? tints[tint] : colors.navActiveBg;
  const circleFg = tint ? colors.brand : colors.navActiveText;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${title}. ${subtitle}`}
      onPress={onPress}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[3],
        minHeight: controlHeight + space[4],
        padding: space[3],
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.xl,
        opacity: pressed ? 0.85 : 1,
      })}
    >
      <View
        style={{
          width: controlHeight,
          height: controlHeight,
          borderRadius: radius.pill,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: circleBg,
        }}
      >
        <Icon name={icon} color={circleFg} />
      </View>
      <View style={{ flex: 1, gap: space[1] }}>
        <Typography variant="body" style={{ fontWeight: '600' }}>{title}</Typography>
        <Typography variant="caption" tone="muted">{subtitle}</Typography>
      </View>
      <Icon name="chevronRight" color={colors.textMuted} />
    </Pressable>
  );
}
