import React, { useCallback, useReducer, useState } from 'react';
import { KeyboardAvoidingView, Platform, Pressable, ScrollView, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { setBaseUrl } from '../api/baseUrl';
import { APP_ENV, API_BASE_URLS, REALM } from '../api/config';
import { withFailover } from '../api/failover';
import { validCedula } from '../api/registration';
import { isPreviewLogin, PREVIEW, PREVIEW_TOKEN } from '../api/preview';
import { RegistrationScreen } from './RegistrationScreen';
import { SignInFailure, signIn, type SignInResult } from '../api/session';
import { Icon } from '../components/atoms/Icon';
import { Logo } from '../components/atoms/Logo';
import { Typography } from '../components/atoms/Typography';
import { FooterLogos } from '../components/molecules/FooterLogos';
import { InputField } from '../components/molecules/InputField';
import { EntryButton } from '../components/molecules/EntryButton';
import { LanguagePill } from '../components/molecules/LanguagePill';
import { Notice } from '../components/molecules/Notice';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { log } from '../api/log';
import { useI18n, type TranslationKey } from '../i18n/I18nContext';
import { useTheme } from '../preferences/PreferencesContext';
import { contentMax, entrySize, radius, space } from '../theme/tokens';
import { BiometricScreen } from './BiometricScreen';
import { entryReducer, initialEntry } from './entry';
import { SplashScreen } from './SplashScreen';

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
  const [stage, dispatchStage] = useReducer(entryReducer, initialEntry);
  const [forgotShown, setForgotShown] = useState(false);
  const splashDone = useCallback(() => dispatchStage('splashDone'), []);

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

  if (stage === 'splash') return <SplashScreen onDone={splashDone} />;
  if (stage === 'biometric') {
    return (
      <>
        <BiometricScreen
          onUseFingerprint={() => dispatchStage('biometricTap')}
          onUsePassword={() => dispatchStage('usePassword')}
          onSettings={() => setSettingsOpen(true)}
        />
        {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
      </>
    );
  }

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: colors.bg }}>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', padding: space[4] }}>
        <Typography variant="label" tone="muted">
          {`${t('environment_label')}: ${APP_ENV ? APP_ENV.toUpperCase() : t('environment_local')}`}
        </Typography>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: space[3] }}>
          <LanguagePill />
          <Pressable accessibilityRole="button" accessibilityLabel={t('settings')} onPress={() => setSettingsOpen(true)} hitSlop={space[2]}>
            <Icon name="settings" color={colors.primary} />
          </Pressable>
        </View>
      </View>
      <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
        <ScrollView contentContainerStyle={{ flexGrow: 1, padding: space[5], alignItems: 'center', gap: space[4] }} keyboardShouldPersistTaps="handled">
          <Logo size={entrySize.loginLogo} />
          <View style={{ alignItems: 'center', gap: space[1] }}>
            <Typography variant="hero" tone="primary" align="center" accessibilityRole="header">{t('login_title')}</Typography>
            <Typography tone="muted" align="center">{t('login_subtitle')}</Typography>
          </View>
          <View
            style={{
              width: '100%',
              maxWidth: contentMax,
              backgroundColor: colors.surface,
              borderRadius: radius.xl,
              padding: space[5],
              gap: space[4],
              shadowColor: colors.shadow,
              shadowOpacity: 0.1,
              shadowRadius: space[3],
              elevation: 3,
            }}
          >
            {registered && <Notice tone="success">{t('registered')}</Notice>}
            <InputField plainLabel label={t('entry_cedula_label')} placeholder={t('entry_cedula_placeholder')} icon="idCard" value={cedula} onChangeText={setCedula} keyboardType="number-pad" maxLength={10} autoComplete="off" importantForAutofill="no" autoCorrect={false} />
            <InputField plainLabel label={t('login_secret_label')} placeholder={t('login_secret_placeholder')} icon="lock" isPassword value={password} onChangeText={setPassword} autoComplete="off" importantForAutofill="no" autoCapitalize="none" autoCorrect={false} onSubmitEditing={submit} />
            {error && <Notice tone="danger">{t(error)}</Notice>}
            <EntryButton title={t('login_button')} loading={loading} onPress={submit} />
            {(!APP_ENV || APP_ENV === 'qa') && (
              <EntryButton title={t('entry_create_account')} tone="muted" disabled={loading} onPress={() => {
                setPassword('');
                setError(null);
                setRegistered(false);
                setRegistering(true);
              }} />
            )}
            <Pressable accessibilityRole="link" disabled={loading} hitSlop={space[3]} style={{ alignSelf: 'center' }} onPress={() => {
              log('INFO', { operation: 'forgot_password_open', message: 'Password recovery requested, not available in this build' });
              setForgotShown(true);
            }}>
              <Typography tone="primary" style={{ textDecorationLine: 'underline' }}>{t('entry_forgot')}</Typography>
            </Pressable>
            {forgotShown && <Notice tone="warning">{t('entry_forgot_notice')}</Notice>}
          </View>
          <FooterLogos />
        </ScrollView>
      </KeyboardAvoidingView>
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </SafeAreaView>
  );
}
