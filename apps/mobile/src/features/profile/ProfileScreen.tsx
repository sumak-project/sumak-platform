import React, { useState } from 'react';
import { Pressable, View } from 'react-native';
import { log } from '../../api/log';
import { Avatar } from '../../components/atoms/Avatar';
import { Button } from '../../components/atoms/Button';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { FieldCard } from '../../components/molecules/FieldCard';
import { StatTile } from '../../components/molecules/StatTile';
import { ToggleRow } from '../../components/molecules/ToggleRow';
import { useI18n } from '../../i18n/I18nContext';
import { usePreferences, useTheme } from '../../preferences/PreferencesContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import type { ProfileData } from './profileRepository';

interface ProfileScreenProps {
  profile: ProfileData;
  /** Synthetic preview data: shows a short notice so nobody takes it for a real account. */
  preview: boolean;
  onSettings: () => void;
  onLogout: () => void;
}

/** Mi Perfil: identity card, personal data, activity, preferences (language switch, notifications) and logout. */
export function ProfileScreen({ profile, preview, onSettings, onLogout }: ProfileScreenProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const { prefs, update } = usePreferences();
  // Mock preference: there is no notification backend yet, so the switch only lives on the screen.
  const [notifications, setNotifications] = useState(true);
  const na = t('profile_not_available');
  const identifier = profile.userId ?? profile.maskedCedula;
  return (
    <>
      <Typography variant="display" tone="primary" align="center" accessibilityRole="header">{t('profile_title')}</Typography>
      <View
        style={{
          alignItems: 'center',
          gap: space[2],
          backgroundColor: colors.surface,
          borderColor: colors.border,
          borderWidth: 1,
          borderRadius: radius.xl,
          padding: space[5],
        }}
      >
        <Avatar initials={profile.initials} editable />
        <Typography variant="title" tone="primary" style={{ fontWeight: '700' }}>{profile.name ?? t('profile_name_unknown')}</Typography>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[2] }}>
          <Icon name="idCard" color={colors.textMuted} size={18} />
          <Typography tone="muted">{identifier}</Typography>
        </View>
      </View>
      {preview && <Typography variant="caption" tone="muted" align="center">{t('profile_mock_notice')}</Typography>}

      <Typography variant="title" tone="primary" accessibilityRole="header">{t('profile_personal')}</Typography>
      <FieldCard label={t('profile_email')} value={profile.email ?? na} />
      <FieldCard label={t('profile_phone')} value={profile.phone ?? na} />
      <FieldCard label={t('profile_parish')} value={profile.parish ?? na} icon="location" />

      <Typography variant="title" tone="primary" accessibilityRole="header">{t('profile_activity')}</Typography>
      <View style={{ flexDirection: 'row', gap: space[3] }}>
        <StatTile fill="brand" icon="ballot" label={t('profile_votes')} value={profile.activity ? String(profile.activity.votes) : '-'} />
        <StatTile fill="plum" icon="warning" label={t('profile_reports')} value={profile.activity ? String(profile.activity.reports) : '-'} />
      </View>
      <View
        accessible
        accessibilityLabel={`${t('profile_surveys')}: ${profile.activity ? profile.activity.surveys : na}`}
        style={{ flexDirection: 'row', alignItems: 'center', gap: space[3], backgroundColor: colors.surfaceSunken, borderRadius: radius.lg, padding: space[4] }}
      >
        <View style={{ backgroundColor: colors.tintGrey, borderRadius: radius.md, padding: space[2] }}>
          <Icon name="checkAll" color={colors.textMuted} />
        </View>
        <Typography tone="muted" style={{ flex: 1 }}>{t('profile_surveys')}</Typography>
        <Typography variant="title" tone="primary" style={{ fontWeight: '700' }}>{profile.activity ? String(profile.activity.surveys) : '-'}</Typography>
      </View>

      <Typography variant="title" tone="primary" accessibilityRole="header">{t('profile_prefs')}</Typography>
      <View style={{ backgroundColor: colors.surface, borderColor: colors.border, borderWidth: 1, borderRadius: radius.lg }}>
        <ToggleRow
          icon="globe"
          title={t('profile_language')}
          hint={t('profile_language_hint')}
          value={prefs.language === 'ki'}
          onChange={(isKichwa) => {
            log('INFO', { operation: 'profile_language', message: 'Language switched from profile' });
            update({ language: isKichwa ? 'ki' : 'es' });
          }}
        />
        <View style={{ height: 1, backgroundColor: colors.border, marginLeft: space[7] }} />
        <ToggleRow
          icon="bell"
          title={t('profile_notifications')}
          hint={t('profile_notifications_hint')}
          value={notifications}
          onChange={setNotifications}
        />
      </View>
      <Button title={t('settings')} variant="secondary" icon="settings" onPress={onSettings} />
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={t('logout')}
        onPress={onLogout}
        style={({ pressed }) => ({
          minHeight: controlHeight,
          alignItems: 'center',
          justifyContent: 'center',
          backgroundColor: colors.tintPink,
          borderColor: colors.alert,
          borderWidth: 1,
          borderRadius: radius.lg,
          opacity: pressed ? 0.85 : 1,
        })}
      >
        <Typography variant="heading" tone="primary" style={{ fontWeight: '700' }}>{t('logout')}</Typography>
      </Pressable>
    </>
  );
}
