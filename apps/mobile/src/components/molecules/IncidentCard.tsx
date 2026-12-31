import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Chip, type Tone } from '../atoms/Chip';
import { Icon, type IconName } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface IncidentCardProps {
  title: string;
  meta: string;
  icon: IconName;
  status: string;
  tone: Tone;
  onPress: () => void;
}

/** Report row: round category icon, title, meta line, status chip and chevron (reference design). */
export function IncidentCard({ title, meta, icon, status, tone, onPress }: IncidentCardProps) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${title}. ${status}. ${meta}`}
      onPress={onPress}
      style={({ pressed }) => ({
        flexDirection: 'row',
        alignItems: 'center',
        gap: space[3],
        padding: space[3],
        backgroundColor: colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.xl,
        opacity: pressed ? 0.85 : 1,
      })}
    >
      <View style={{ width: controlHeight, height: controlHeight, borderRadius: radius.pill, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.tintPink }}>
        <Icon name={icon} color={colors.brand} />
      </View>
      <View style={{ flex: 1, gap: space[1] }}>
        <Typography variant="body" style={{ fontWeight: '700' }}>{title}</Typography>
        {meta ? <Typography variant="caption" tone="muted">{meta}</Typography> : null}
        <Chip tone={tone}>{status}</Chip>
      </View>
      <Icon name="chevronRight" color={colors.textMuted} />
    </Pressable>
  );
}
