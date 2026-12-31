import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space, uploadCircle } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface UploadBoxProps {
  title: string;
  hint: string;
  onPress: () => void;
  disabled?: boolean;
}

/** Dashed drop area with a round camera button (reference design). */
export function UploadBox({ title, hint, onPress, disabled }: UploadBoxProps) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${title}. ${hint}`}
      accessibilityState={{ disabled: Boolean(disabled) }}
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => ({
        alignItems: 'center',
        gap: space[2],
        padding: space[5],
        borderColor: colors.borderStrong,
        borderStyle: 'dashed',
        borderWidth: 2,
        borderRadius: radius.lg,
        backgroundColor: colors.surface,
        opacity: disabled ? 0.55 : pressed ? 0.85 : 1,
      })}
    >
      <View style={{ width: uploadCircle, height: uploadCircle, borderRadius: radius.pill, backgroundColor: colors.tintGrey, alignItems: 'center', justifyContent: 'center' }}>
        <Icon name="camera" color={colors.textMuted} size={uploadCircle / 2} />
      </View>
      <Typography variant="heading" style={{ fontWeight: '700' }}>{title}</Typography>
      <Typography variant="caption" tone="muted" align="center">{hint}</Typography>
    </Pressable>
  );
}
