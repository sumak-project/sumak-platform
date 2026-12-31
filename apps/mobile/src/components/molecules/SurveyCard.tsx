import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';

interface SurveyCardProps {
  tag: string;
  /** "3 días restantes" or "Finalizada". */
  status: string;
  title: string;
  description?: string;
  /** Pending cards have a button; closed ones show the grey bar instead. */
  actionLabel: string;
  urgent?: boolean;
  closed?: boolean;
  onAction?: () => void;
}

/** Survey card of the reference design: tag chip, time left, title, description and a full-width button. */
export function SurveyCard({ tag, status, title, description, actionLabel, urgent, closed, onAction }: SurveyCardProps) {
  const { colors } = useTheme();
  const tagFill = closed ? colors.disabled : urgent ? colors.crimson : colors.brand;
  const buttonFill = closed ? colors.tintGrey : urgent ? colors.crimson : colors.brandStrong;
  return (
    <View
      style={{
        backgroundColor: closed ? colors.tintGrey : colors.surface,
        borderColor: colors.border,
        borderWidth: 1,
        borderRadius: radius.xl,
        padding: space[5],
        gap: space[3],
        shadowColor: colors.shadow,
        shadowOpacity: closed ? 0 : 0.08,
        shadowRadius: 8,
        shadowOffset: { width: 0, height: 2 },
        elevation: closed ? 0 : 2,
      }}
    >
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: space[2] }}>
        <View style={{ backgroundColor: tagFill, borderRadius: radius.pill, paddingHorizontal: space[3], paddingVertical: space[1] }}>
          <Typography variant="label" style={{ color: colors.onBrand }}>{tag}</Typography>
        </View>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[1], flexShrink: 1 }}>
          {!closed && <Icon name="clock" color={colors.textMuted} size={16} />}
          <Typography variant="caption" tone="muted">{status}</Typography>
        </View>
      </View>
      <Typography variant="heading" accessibilityRole="header">{title}</Typography>
      {description ? <Typography tone="muted">{description}</Typography> : null}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`${actionLabel}. ${title}`}
        accessibilityState={{ disabled: Boolean(closed) }}
        disabled={closed}
        onPress={onAction}
        style={({ pressed }) => ({
          minHeight: controlHeight + space[2],
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: buttonFill,
          borderRadius: radius.md,
          opacity: pressed ? 0.85 : 1,
        })}
      >
        <Typography variant="heading" style={{ color: closed ? colors.textMuted : colors.onBrand, fontWeight: '700' }}>{actionLabel}</Typography>
      </Pressable>
    </View>
  );
}
