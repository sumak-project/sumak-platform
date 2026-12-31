import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface FieldCardProps {
  label: string;
  value: string;
  icon?: IconName;
}

/** Read-only data field: caps label over the value, optional trailing icon. */
export function FieldCard({ label, value, icon }: FieldCardProps) {
  const { colors } = useTheme();
  return (
    <View
      accessible
      accessibilityLabel={`${label}: ${value}`}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        justifyContent: 'space-between',
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.lg,
        padding: space[4],
      }}
    >
      <View style={{ flexShrink: 1, gap: space[1] }}>
        <Typography variant="label" tone="muted">{label}</Typography>
        <Typography variant="subtitle">{value}</Typography>
      </View>
      {icon && <Icon name={icon} color={colors.textMuted} />}
    </View>
  );
}
