import React from 'react';
import { View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { space } from '../../theme/tokens';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

/** List section title with a leading icon (Encuestas Pendientes, Encuestas Realizadas). */
export function SectionHeading({ icon, title, tone = 'text' }: { icon: IconName; title: string; tone?: 'text' | 'positive' | 'muted' }) {
  const { colors } = useTheme();
  const color = tone === 'positive' ? colors.positive : tone === 'muted' ? colors.textMuted : colors.text;
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[2], paddingTop: space[2] }}>
      <Icon name={icon} color={color} />
      <Typography variant="title" accessibilityRole="header">{title}</Typography>
    </View>
  );
}
