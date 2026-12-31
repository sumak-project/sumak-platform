import React from 'react';
import { Switch, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface ToggleRowProps {
  icon: IconName;
  title: string;
  hint: string;
  value: boolean;
  onChange: (value: boolean) => void;
}

/** Preference row: icon, title with hint and a switch. */
export function ToggleRow({ icon, title, hint, value, onChange }: ToggleRowProps) {
  const { colors } = useTheme();
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[3], padding: space[4] }}>
      <Icon name={icon} color={colors.textMuted} />
      <View style={{ flex: 1 }}>
        <Typography variant="subtitle">{title}</Typography>
        <Typography variant="caption" tone="muted">{hint}</Typography>
      </View>
      <Switch
        accessibilityLabel={title}
        value={value}
        onValueChange={onChange}
        trackColor={{ false: colors.borderStrong, true: colors.brand }}
        thumbColor={colors.surface}
      />
    </View>
  );
}
