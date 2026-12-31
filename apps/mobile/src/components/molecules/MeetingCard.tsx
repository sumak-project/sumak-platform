import React from 'react';
import { Pressable, View } from 'react-native';
import { useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { Icon } from '../atoms/Icon';
import { Typography } from '../atoms/Typography';
import { useI18n } from '../../i18n/I18nContext';

interface MeetingCardProps {
  tag: string;
  title: string;
  when: string;
  urgent?: boolean;
  attended?: boolean;
  onRegister: () => void;
}

/** Meeting card: urgent badge, title, time and place, and the green "Registrar Asistencia" button. */
export function MeetingCard({ tag, title, when, urgent, attended, onRegister }: MeetingCardProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  return (
    <View style={{ backgroundColor: colors.tintGrey, borderRadius: radius.xl, padding: space[4], gap: space[3] }}>
      <View style={{ alignSelf: 'flex-start', backgroundColor: urgent ? colors.alert : colors.brand, borderRadius: radius.pill, paddingHorizontal: space[3], paddingVertical: space[1] }}>
        <Typography variant="label" style={{ color: colors.onBrand }}>{tag}</Typography>
      </View>
      <Typography variant="heading" tone="primary" style={{ fontWeight: '700' }} accessibilityRole="header">{title}</Typography>
      <View style={{ flexDirection: 'row', gap: space[2] }}>
        <Icon name="clock" color={colors.textMuted} size={18} />
        <Typography tone="muted" style={{ flex: 1 }}>{when}</Typography>
      </View>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={`${t('assembly_register')}. ${title}`}
        accessibilityState={{ disabled: Boolean(attended) }}
        disabled={attended}
        onPress={onRegister}
        style={({ pressed }) => ({
          minHeight: controlHeight + space[2],
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: attended ? colors.disabled : colors.positive,
          borderRadius: radius.md,
          opacity: pressed ? 0.85 : 1,
        })}
      >
        <Typography variant="heading" style={{ color: colors.onPositive, fontWeight: '700' }}>{t(attended ? 'assembly_registered' : 'assembly_register')}</Typography>
      </Pressable>
    </View>
  );
}
