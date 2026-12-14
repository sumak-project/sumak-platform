import * as Crypto from 'expo-crypto';
import React, { useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, View, type TextInputProps } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { API_BASE_URLS } from '../api/config';
import { registrationError, type RegistrationForm } from '../api/registration';
import { registerCitizen } from '../api/session';
import { Button } from '../components/atoms/Button';
import { Typography } from '../components/atoms/Typography';
import { Card } from '../components/molecules/Card';
import { InputField } from '../components/molecules/InputField';
import { Notice } from '../components/molecules/Notice';
import { useI18n, type TranslationKey } from '../i18n/I18nContext';
import { useTheme } from '../preferences/PreferencesContext';
import { contentMax, space } from '../theme/tokens';

const empty: RegistrationForm = {
  cedula: '', firstNames: '', lastNames: '', birthDate: '', email: '', phone: '', password: '', confirmation: '',
};

export function RegistrationScreen({ onBack, onSuccess }: { onBack: () => void; onSuccess: (id: string) => void }) {
  const { colors } = useTheme();
  const { t } = useI18n();
  const [form, setForm] = useState(empty);
  const [error, setError] = useState<TranslationKey | null>(null);
  const [loading, setLoading] = useState(false);

  async function submit() {
    if (loading) return;
    const problem = registrationError(form);
    if (problem) return setError(problem);
    if (!API_BASE_URLS.length) return setError('error_unavailable');
    setLoading(true);
    setError(null);
    try {
      await registerCitizen(API_BASE_URLS[0], Crypto.randomUUID(), form);
      onSuccess(form.cedula);
    } catch {
      setError('error_registration');
      setLoading(false);
    }
  }

  function field(key: keyof RegistrationForm, label: TranslationKey, props: TextInputProps = {}) {
    return <InputField label={t(label)} value={form[key]} editable={!loading}
      onChangeText={value => setForm(previous => ({ ...previous, [key]: value }))}
      autoComplete="off" importantForAutofill="no" textContentType="none" autoCorrect={false}
      autoCapitalize="none" isPassword={key === 'password' || key === 'confirmation'} {...props} />;
  }

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: colors.bg }}>
      <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
        <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: space[4], alignItems: 'center' }}>
          <View style={{ width: '100%', maxWidth: contentMax, gap: space[3] }}>
            <Typography variant="title" tone="primary" accessibilityRole="header">{t('register')}</Typography>
            <Notice>{t('synthetic_only')}</Notice>
            <Card>
              {field('cedula', 'cedula', { keyboardType: 'number-pad', maxLength: 10, placeholder: t('cedula_hint') })}
              {field('firstNames', 'first_names', { autoCapitalize: 'words', maxLength: 100 })}
              {field('lastNames', 'last_names', { autoCapitalize: 'words', maxLength: 100 })}
              {field('birthDate', 'birth_date', { maxLength: 10, placeholder: t('date_format') })}
              {field('email', 'email', { keyboardType: 'email-address', maxLength: 254 })}
              {field('phone', 'phone', { keyboardType: 'phone-pad', maxLength: 16 })}
              {field('password', 'login_password_label')}
              <Typography variant="caption" tone="muted">{t('password_policy')}</Typography>
              {field('confirmation', 'confirm_password', { onSubmitEditing: submit })}
              {error && <Notice tone="danger">{t(error)}</Notice>}
              <Button title={t('register')} loading={loading} onPress={submit} />
              <Button title={t('back_login')} variant="ghost" disabled={loading} onPress={onBack} />
            </Card>
          </View>
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}
