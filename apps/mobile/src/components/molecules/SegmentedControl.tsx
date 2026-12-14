import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface Option<T extends string> {
  value: T;
  label: string;
  icon?: IconName;
}

export function SegmentedControl<T extends string>({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: T;
  options: Option<T>[];
  onChange: (value: T) => void;
}) {
  const { colors } = useTheme();
  return (
    <View style={{ gap: space[2] }}>
      <Typography variant="label" tone="muted">{label}</Typography>
      <View
        accessibilityRole="radiogroup"
        style={{ flexDirection: 'row', backgroundColor: colors.surfaceSunken, borderRadius: radius.md, padding: space[1] }}
      >
        {options.map((option) => {
          const selected = option.value === value;
          return (
            <Pressable
              key={option.value}
              accessibilityRole="radio"
              accessibilityState={{ selected }}
              onPress={() => onChange(option.value)}
              style={{
                flex: 1,
                minHeight: controlHeight - space[2],
                alignItems: 'center',
                justifyContent: 'center',
                flexDirection: 'row',
                gap: space[1],
                borderRadius: radius.sm,
                backgroundColor: selected ? colors.surface : 'transparent',
              }}
            >
              {option.icon && <Icon name={option.icon} size={16} color={selected ? colors.primary : colors.textMuted} />}
              <Typography variant="caption" style={{ color: selected ? colors.primary : colors.textMuted, fontWeight: selected ? '600' : '400' }}>
                {option.label}
              </Typography>
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
