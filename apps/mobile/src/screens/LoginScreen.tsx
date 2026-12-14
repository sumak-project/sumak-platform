import React, { useState } from 'react';
import { KeyboardAvoidingView, Platform, Pressable, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { setBaseUrl } from '../api/baseUrl';
import { APP_ENV, API_BASE_URLS, REALM } from '../api/config';
import { withFailover } from '../api/failover';
import { SignInFailure, signIn, type SignInResult } from '../api/session';
import { Button } from '../components/atoms/Button';
import { Icon } from '../components/atoms/Icon';
import { Logo } from '../components/atoms/Logo';
import { Typography } from '../components/atoms/Typography';
import { FooterLogos } from '../components/molecules/FooterLogos';
import { InputField } from '../components/molecules/InputField';
import { Notice } from '../components/molecules/Notice';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { useI18n, type TranslationKey } from '../i18n/I18nContext';
import { useTheme } from '../preferences/PreferencesContext';
import { contentMax, radius, space } from '../theme/tokens';

export function LoginScreen({ onSignedIn }: { onSignedIn: (username: string, result: SignInResult) => void }) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<TranslationKey | null>(null);
  const [loading, setLoading] = useState(false);
  const [settingsOpen, setSettingsOpen] = useState(false);

  const submit = async () => {
    if (loading) return;
    if (API_BASE_URLS.length === 0) return setError('error_unavailable');
    if (!username.trim() || !password) return setError('error_missing');
    setError(null);
    setLoading(true);
    try {
      const { baseUrl, result } = await withFailover(API_BASE_URLS, (base) => signIn(base, REALM, username.trim(), password));
      setBaseUrl(baseUrl);
      onSignedIn(username.trim(), result);
    } catch (failure) {
      if (failure instanceof SignInFailure && failure.code === 'error_citizen_only') setPassword('');
      setError(failure instanceof SignInFailure ? failure.code : 'error_unexpected');
      setLoading(false);
    }
  };

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: colors.bg }}>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', padding: space[4] }}>
        <Typography variant="label" tone="muted">
          {`${t('environment_label')}: ${APP_ENV ? APP_ENV.toUpperCase() : t('environment_local')}`}
        </Typography>
        <Pressable accessibilityRole="button" accessibilityLabel={t('settings')} onPress={() => setSettingsOpen(true)} hitSlop={space[2]}>
          <Icon name="settings" color={colors.textMuted} />
        </Pressable>
      </View>
      <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
        <ScrollView contentContainerStyle={{ flexGrow: 1, padding: space[5], alignItems: 'center', gap: space[4] }} keyboardShouldPersistTaps="handled">
          <Logo size={120} />
          <View style={{ alignItems: 'center', gap: space[1] }}>
            <Typography variant="title" tone="primary" align="center" accessibilityRole="header">{t('login_title')}</Typography>
            <Typography tone="muted" align="center">{t('login_subtitle')}</Typography>
          </View>
          <View
            style={{
              width: '100%',
              maxWidth: contentMax,
              backgroundColor: colors.surface,
              borderColor: colors.border,
              borderWidth: 1,
              borderRadius: radius.lg,
              padding: space[5],
              gap: space[4],
            }}
          >
            <InputField label={t('login_username_label')} placeholder={t('login_username_placeholder')} icon="person" value={username} onChangeText={setUsername} autoCapitalize="none" autoCorrect={false} />
            <InputField label={t('login_password_label')} placeholder={t('login_password_placeholder')} icon="lock" isPassword value={password} onChangeText={setPassword} autoCapitalize="none" autoCorrect={false} onSubmitEditing={submit} />
            {error && <Notice tone="danger">{t(error)}</Notice>}
            <Button title={t('login_button')} loading={loading} onPress={submit} />
          </View>
          <FooterLogos />
        </ScrollView>
      </KeyboardAvoidingView>
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </SafeAreaView>
  );
}
