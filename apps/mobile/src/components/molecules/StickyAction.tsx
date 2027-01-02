import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';

interface StickyActionProps {
  label: string;
  onPress: () => void;
  disabled?: boolean;
}

/** Bottom call-to-action bar of the vote flow: hairline on top and a full-width deep-navy pill. */
export function StickyAction({ label, onPress, disabled }: StickyActionProps) {
  const { colors } = useTheme();
  return (
    <View
      style={{
        backgroundColor: colors.surface,
        borderTopColor: colors.border,
        borderTopWidth: 1,
        paddingHorizontal: space[4],
        paddingVertical: space[3],
      }}
    >
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={label}
        accessibilityState={{ disabled: Boolean(disabled) }}
        disabled={disabled}
        onPress={onPress}
        style={({ pressed }) => ({
          minHeight: controlHeight + space[2],
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: disabled ? colors.disabled : colors.brandStrong,
          borderRadius: radius.pill,
          opacity: pressed ? 0.85 : 1,
        })}
      >
        <Typography variant="heading" style={{ color: colors.onBrand, fontWeight: '700' }}>{label}</Typography>
      </Pressable>
    </View>
  );
}
