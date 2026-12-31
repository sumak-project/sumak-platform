import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, mapHeight, radius, space, uploadCircle } from '../../theme/tokens';
import { ActivityIndicator } from 'react-native';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface LocationCardProps {
  /** Shown over the map placeholder, e.g. the accuracy once the point is known. */
  status?: string;
  actionLabel: string;
  onAction: () => void;
  loading?: boolean;
  disabled?: boolean;
}

/** Map placeholder with a pin and the "get current coordinates" action underneath (reference design). */
export function LocationCard({ status, actionLabel, onAction, loading, disabled }: LocationCardProps) {
  const { colors } = useTheme();
  return (
    <View style={{ borderColor: colors.border, borderWidth: 1, borderRadius: radius.lg, overflow: 'hidden', backgroundColor: colors.surface }}>
      <View style={{ height: mapHeight, backgroundColor: colors.tintBlue, alignItems: 'center', justifyContent: 'center', gap: space[1] }}>
        <Icon name="pin" color={colors.brandStrong} size={uploadCircle / 2} />
        {status ? <Typography variant="caption" tone="muted" align="center">{status}</Typography> : null}
      </View>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={actionLabel}
        accessibilityState={{ disabled: Boolean(disabled || loading), busy: Boolean(loading) }}
        disabled={disabled || loading}
        onPress={onAction}
        style={({ pressed }) => ({
          minHeight: controlHeight + space[2],
          flexDirection: 'row',
          alignItems: 'center',
          justifyContent: 'center',
          gap: space[2],
          borderTopColor: colors.border,
          borderTopWidth: 1,
          opacity: disabled ? 0.55 : pressed ? 0.85 : 1,
        })}
      >
        {loading ? <ActivityIndicator color={colors.brand} /> : <Icon name="locate" color={colors.brand} />}
        <Typography variant="body" style={{ color: colors.brand, fontWeight: '700' }}>{actionLabel}</Typography>
      </Pressable>
    </View>
  );
}
