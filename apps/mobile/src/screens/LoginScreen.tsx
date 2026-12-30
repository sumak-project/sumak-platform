import React, { useState } from 'react';
import { KeyboardAvoidingView, Platform, Pressable, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { setBaseUrl } from '../api/baseUrl';
import { APP_ENV, API_BASE_URLS, REALM } from '../api/config';
import { withFailover } from '../api/failover';
import { validCedula } from '../api/registration';
import { isPreviewLogin, PREVIEW, PREVIEW_TOKEN } from '../api/preview';
import { RegistrationScreen } from './RegistrationScreen';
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

export function LoginScreen({ onSignedIn }: { onSignedIn: (result: SignInResult) => void }) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const [cedula, setCedula] = useState('');
  const [registering, setRegistering] = useState(false);
  const [registered, setRegistered] = useState(false);
  const [password, setPassword] = useState('');
  const [error, setError] = useState<TranslationKey | null>(null);
  const [loading, setLoading] = useState(false);
  const [settingsOpen, setSettingsOpen] = useState(false);

  const submit = async () => {
    if (loading) return;
    if (isPreviewLogin(cedula, password, PREVIEW)) return onSignedIn({ accessToken: PREVIEW_TOKEN });
    if (API_BASE_URLS.length === 0) return setError('error_unavailable');
    setRegistered(false);
    if (!validCedula(cedula)) return setError('error_cedula');
    if (!password) return setError('error_missing');
    setError(null);
    setLoading(true);
    try {
      const { baseUrl, result } = await withFailover(API_BASE_URLS, (base) => signIn(base, REALM, cedula, password));
      setBaseUrl(baseUrl);
      onSignedIn(result);
    } catch (failure) {
      if (failure instanceof SignInFailure && failure.code === 'error_citizen_only') setPassword('');
      setError(failure instanceof SignInFailure ? failure.code : 'error_unexpected');
      setLoading(false);
    }
  };

  if (registering) {
    return <RegistrationScreen onBack={() => setRegistering(false)} onSuccess={(id) => {
      setCedula(id);
      setRegistered(true);
      setRegistering(false);
    }} />;
  }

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
            {registered && <Notice tone="success">{t('registered')}</Notice>}
            <InputField label={t('cedula')} placeholder={t('cedula_hint')} icon="person" value={cedula} onChangeText={setCedula} keyboardType="number-pad" maxLength={10} autoComplete="off" importantForAutofill="no" autoCorrect={false} />
            <InputField label={t('login_secret_label')} placeholder={t('login_secret_placeholder')} icon="lock" isPassword value={password} onChangeText={setPassword} autoComplete="off" importantForAutofill="no" autoCapitalize="none" autoCorrect={false} onSubmitEditing={submit} />
            {error && <Notice tone="danger">{t(error)}</Notice>}
            <Button title={t('login_button')} loading={loading} onPress={submit} />
            {(!APP_ENV || APP_ENV === 'qa') && (
              <Button title={t('login_no_account')} variant="link" disabled={loading} onPress={() => {
                setPassword('');
                setError(null);
                setRegistered(false);
                setRegistering(true);
              }} />
            )}
          </View>
          <FooterLogos />
        </ScrollView>
      </KeyboardAvoidingView>
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </SafeAreaView>
  );
}
