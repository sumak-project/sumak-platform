import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

/** Single choice among options too long for a SegmentedControl. */
export function OptionList<T extends string>({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: T | null;
  options: { value: T; label: string }[];
  onChange: (value: T) => void;
}) {
  const { colors } = useTheme();
  return (
    <View accessibilityRole="radiogroup" style={{ gap: space[1] }}>
      <Typography variant="label" tone="muted">{label}</Typography>
      {options.map((option) => {
        const selected = option.value === value;
        return (
          <Pressable
            key={option.value}
            accessibilityRole="radio"
            accessibilityState={{ selected }}
            onPress={() => onChange(option.value)}
            style={{
              flexDirection: 'row',
              alignItems: 'center',
              minHeight: controlHeight,
              paddingHorizontal: space[3],
              gap: space[2],
              borderWidth: 1,
              borderRadius: radius.md,
              borderColor: selected ? colors.primary : colors.border,
              backgroundColor: selected ? colors.surfaceSunken : colors.surface,
            }}
          >
            <Typography style={{ flex: 1 }} tone={selected ? 'primary' : 'text'}>{option.label}</Typography>
            {selected && <Icon name="check" color={colors.primary} />}
          </Pressable>
        );
      })}
    </View>
  );
}
