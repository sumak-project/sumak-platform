import React from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Typography } from '../atoms/Typography';

interface EntryButtonProps {
  title: string;
  onPress: () => void;
  /** Kichwa line under the Spanish title (reference design). */
  subtitle?: string;
  /** deep navy (primary action) or the muted blue-grey secondary action. */
  tone?: 'strong' | 'muted';
  loading?: boolean;
  disabled?: boolean;
}

/** Full-width entry button of the reference login screens. */
export function EntryButton({ title, onPress, subtitle, tone = 'strong', loading, disabled }: EntryButtonProps) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={title}
      accessibilityState={{ disabled: Boolean(disabled || loading), busy: Boolean(loading) }}
      disabled={disabled || loading}
      onPress={onPress}
      style={({ pressed }) => ({
        minHeight: controlHeight + space[2],
        borderRadius: radius.md,
        paddingHorizontal: space[4],
        paddingVertical: space[2],
        alignItems: 'center',
        justifyContent: 'center',
        backgroundColor: tone === 'strong' ? colors.brandStrong : colors.disabled,
        opacity: disabled ? 0.55 : pressed ? 0.85 : 1,
      })}
    >
      {loading ? (
        <ActivityIndicator color={colors.onBrand} />
      ) : (
        <View style={{ alignItems: 'center' }}>
          <Typography variant="heading" align="center" style={{ color: colors.onBrand, fontWeight: '700' }}>{title}</Typography>
          {subtitle && <Typography variant="caption" align="center" style={{ color: colors.onBrand }}>{subtitle}</Typography>}
        </View>
      )}
    </Pressable>
  );
}
