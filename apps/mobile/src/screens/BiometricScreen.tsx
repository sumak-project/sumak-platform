import React from 'react';
import { Pressable, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { log } from '../api/log';
import { Icon } from '../components/atoms/Icon';
import { Logo } from '../components/atoms/Logo';
import { Typography } from '../components/atoms/Typography';
import { EntryButton } from '../components/molecules/EntryButton';
import { Topbar } from '../components/organisms/Topbar';
import { useI18n } from '../i18n/I18nContext';
import { translate } from '../i18n/translate';
import { useTheme } from '../preferences/PreferencesContext';
import { contentMax, entrySize, radius, space } from '../theme/tokens';

interface BiometricScreenProps {
  onUseFingerprint: () => void;
  onUsePassword: () => void;
  onSettings: () => void;
}

/**
 * Reference biometric login. Visual only: the app has no native biometric module, so the sensor and the
 * button fall through to the password login (nothing is authenticated here).
 */
export function BiometricScreen({ onUseFingerprint, onUsePassword, onSettings }: BiometricScreenProps) {
  const { colors } = useTheme();
  const { t, language } = useI18n();
  const tap = () => {
    log('INFO', { operation: 'biometric_tap', message: 'Biometric not available, using password login' });
    onUseFingerprint();
  };
  return (
    <View style={{ flex: 1, backgroundColor: colors.bg }}>
      <Topbar title={t('login_title')} onSettings={onSettings} />
      <ScrollView contentContainerStyle={{ flexGrow: 1, alignItems: 'center', padding: space[4], gap: space[4] }}>
        <View style={{ alignItems: 'center', gap: space[1] }}>
          <Typography variant="hero" align="center" accessibilityRole="header">{t('entry_welcome')}</Typography>
          {language === 'es' && <Typography tone="muted" align="center">{translate('ki', 'entry_welcome')}</Typography>}
        </View>
        <Logo size={entrySize.loginLogo} frame="circle" />
        <View style={{ alignItems: 'center', gap: space[1] }}>
          <Typography variant="hero" tone="primary" align="center">{t('login_title')}</Typography>
          <Typography tone="muted" align="center">{t('login_subtitle')}</Typography>
        </View>
        <View
          style={{
            width: '100%',
            maxWidth: contentMax,
            backgroundColor: colors.surface,
            borderRadius: radius.xxl,
            padding: space[5],
            gap: space[5],
            alignItems: 'center',
            shadowColor: colors.shadow,
            shadowOpacity: 0.12,
            shadowRadius: space[4],
            elevation: 4,
          }}
        >
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('entry_biometric_cta')}
            onPress={tap}
            style={{
              width: entrySize.sensor,
              height: entrySize.sensor,
              borderRadius: radius.pill,
              backgroundColor: colors.brand,
              alignItems: 'center',
              justifyContent: 'center',
            }}
          >
            <Icon name="fingerprint" color={colors.onBrand} size={entrySize.sensor / 2} />
          </Pressable>
          <Typography variant="subtitle" tone="muted" align="center">{t('entry_sensor_hint')}</Typography>
          <View style={{ alignSelf: 'stretch' }}>
            <EntryButton title={t('entry_biometric_cta')} subtitle={language === 'es' ? translate('ki', 'entry_biometric_cta') : undefined} onPress={tap} />
          </View>
        </View>
        <Pressable accessibilityRole="link" onPress={onUsePassword} hitSlop={space[3]}>
          <Typography tone="primary" style={{ fontWeight: '500' }}>{t('entry_use_password')}</Typography>
        </Pressable>
      </ScrollView>
      <SafeAreaView edges={['bottom']} style={{ backgroundColor: colors.surface, borderTopColor: colors.border, borderTopWidth: 1 }}>
        <View style={{ alignItems: 'center', padding: space[4], gap: space[1] }}>
          <Typography variant="label" tone="muted" align="center">{t('entry_gad')}</Typography>
          <Typography variant="label" tone="primary" align="center">{t('entry_gad_name')}</Typography>
        </View>
      </SafeAreaView>
    </View>
  );
}
