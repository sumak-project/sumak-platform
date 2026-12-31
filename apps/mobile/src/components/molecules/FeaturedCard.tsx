import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface FeaturedCardProps {
  chip: string;
  title: string;
  description: string;
  actionLabel: string;
  onAction: () => void;
  /** Grey, not pressable (the citizen already voted). */
  disabled?: boolean;
}

/** Highlighted call to action (active vote): dashed card, green chip and a green pill button. */
export function FeaturedCard({ chip, title, description, actionLabel, onAction, disabled }: FeaturedCardProps) {
  const { colors } = useTheme();
  return (
    <View
      style={{
        backgroundColor: colors.surface,
        borderColor: colors.borderStrong,
        borderStyle: 'dashed',
        borderWidth: 2,
        borderRadius: radius.xl,
        padding: space[5],
        gap: space[3],
      }}
    >
      <View
        style={{
          flexDirection: 'row',
          alignItems: 'center',
          alignSelf: 'flex-start',
          gap: space[1],
          backgroundColor: colors.positiveSoft,
          borderRadius: radius.pill,
          paddingHorizontal: space[3],
          paddingVertical: space[1],
        }}
      >
        <Icon name="flame" color={colors.positive} size={16} />
        <Typography variant="label" style={{ color: colors.positive }}>{chip}</Typography>
      </View>
      <Typography variant="title" accessibilityRole="header">{title}</Typography>
      <Typography tone="muted">{description}</Typography>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={actionLabel}
        disabled={disabled}
        accessibilityState={{ disabled: Boolean(disabled) }}
        onPress={onAction}
        style={({ pressed }) => ({
          minHeight: controlHeight,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: disabled ? colors.disabled : colors.positive,
          borderRadius: radius.pill,
          paddingHorizontal: space[5],
          opacity: pressed ? 0.85 : 1,
        })}
      >
        <Typography style={{ color: disabled ? colors.onBrand : colors.onPositive, fontWeight: '700' }}>{actionLabel}</Typography>
      </Pressable>
    </View>
  );
}
