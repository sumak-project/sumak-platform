import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

/** Single-choice answer row: round radio, label and a brand border when selected. */
export function OptionRadio({ label, selected, onPress }: { label: string; selected: boolean; onPress: () => void }) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="radio"
      accessibilityLabel={label}
      accessibilityState={{ selected }}
      onPress={onPress}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[3],
        minHeight: controlHeight + space[2],
        padding: space[3],
        backgroundColor: selected ? colors.tintBlue : colors.surface,
        borderColor: selected ? colors.brand : colors.border,
        borderWidth: 2,
        borderRadius: radius.xl,
        opacity: pressed ? 0.85 : 1,
      })}
    >
      <View
        style={{
          width: space[5],
          height: space[5],
          borderRadius: radius.pill,
          borderWidth: 2,
          borderColor: selected ? colors.brand : colors.borderStrong,
          backgroundColor: selected ? colors.brand : 'transparent',
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        {selected && <Icon name="check" color={colors.onBrand} size={space[3]} />}
      </View>
      <Typography style={{ flex: 1, fontWeight: selected ? '600' : '400' }}>{label}</Typography>
    </Pressable>
  );
}
