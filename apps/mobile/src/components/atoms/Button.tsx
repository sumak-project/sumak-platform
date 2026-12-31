import React from 'react';
import { ActivityIndicator, Pressable, StyleSheet, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon, type IconName } from './Icon';
import { Typography } from './Typography';

interface ButtonProps {
  title: string;
  onPress: () => void;
  variant?: 'primary' | 'secondary' | 'ghost' | 'link';
  icon?: IconName;
  loading?: boolean;
  disabled?: boolean;
  /** Reference-design call to action: deep-navy block with a larger radius. */
  brand?: boolean;
}

export function Button({ title, onPress, variant = 'primary', icon, loading, disabled, brand }: ButtonProps) {
  const { colors } = useTheme();
  const filled = variant === 'primary';
  const foreground = brand ? colors.onBrand : filled ? colors.onPrimary : variant === 'link' ? colors.link : colors.primary;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled: Boolean(disabled || loading), busy: Boolean(loading) }}
      disabled={disabled || loading}
      onPress={onPress}
      style={({ pressed }) => [
        styles.base,
        {
          backgroundColor: brand ? colors.brandStrong : filled ? colors.primary : 'transparent',
          borderRadius: brand ? radius.lg : radius.md,
          borderColor: variant === 'secondary' ? colors.borderStrong : 'transparent',
          opacity: disabled ? 0.55 : pressed ? 0.85 : 1,
        },
      ]}
    >
      {loading ? (
        <ActivityIndicator color={foreground} />
      ) : (
        <View style={styles.row}>
          {icon && <Icon name={icon} color={foreground} />}
          <Typography variant="body" tone={filled && !brand ? 'onPrimary' : 'primary'}
            style={variant === 'link'
              ? { color: foreground, fontWeight: '500', textDecorationLine: 'underline' }
              : { fontWeight: '600', ...(brand ? { color: foreground } : {}) }}>
            {title}
          </Typography>
        </View>
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  base: {
    minHeight: controlHeight,
    borderRadius: radius.md,
    borderWidth: 1,
    paddingHorizontal: space[4],
    justifyContent: 'center',
    alignItems: 'center',
  },
  row: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
});
