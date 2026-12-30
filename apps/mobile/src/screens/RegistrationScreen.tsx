import * as Crypto from 'expo-crypto';
import React, { useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, View, type TextInputProps } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { API_BASE_URLS } from '../api/config';
import { draftErrors, type DraftErrors, emptyDraft, passwordChecks, toRegistrationForm, type DraftField, type RegistrationDraft } from '../api/registration';
import { registerCitizen } from '../api/session';
import { Icon } from '../components/atoms/Icon';
import { Button } from '../components/atoms/Button';
import { Typography } from '../components/atoms/Typography';
import { BirthDateField } from '../components/molecules/BirthDateField';
import { Card } from '../components/molecules/Card';
import { InputField } from '../components/molecules/InputField';
import { Notice } from '../components/molecules/Notice';
import { useI18n, type TranslationKey } from '../i18n/I18nContext';
import { useTheme } from '../preferences/PreferencesContext';
import { contentMax, space } from '../theme/tokens';

const RULES = [
  ['length', 'password_rule_length'], ['lower', 'password_rule_lower'], ['upper', 'password_rule_upper'],
  ['digit', 'password_rule_digit'], ['symbol', 'password_rule_symbol'],
] as const;

export function RegistrationScreen({ onBack, onSuccess }: { onBack: () => void; onSuccess: (id: string) => void }) {
  const { colors } = useTheme();
  const { t } = useI18n();
  const [draft, setDraft] = useState<RegistrationDraft>(emptyDraft);
  const [error, setError] = useState<TranslationKey | null>(null);
  const [attempted, setAttempted] = useState(false);
  const [loading, setLoading] = useState(false);
  // Field messages appear after the first submit and then follow every edit, so a fixed field clears at once.
  const errors: DraftErrors = attempted ? draftErrors(draft) : {};
  const checks = passwordChecks(draft.password);

  async function submit() {
    if (loading) return;
    setAttempted(true);
    if (Object.keys(draftErrors(draft)).length) return setError('form_fix_errors');
    if (!API_BASE_URLS.length) return setError('error_unavailable');
    setLoading(true);
    setError(null);
    const form = toRegistrationForm(draft);
    try {
      await registerCitizen(API_BASE_URLS[0], Crypto.randomUUID(), form);
      onSuccess(form.cedula);
    } catch {
      // The entered data stays on screen so the person can correct it and retry.
      setError('error_registration');
      setLoading(false);
    }
  }

  function field(key: Exclude<keyof RegistrationDraft, 'birthDay' | 'birthMonth' | 'birthYear'>, label: TranslationKey,
    errorKey: DraftField, props: TextInputProps & { helper?: TranslationKey } = {}) {
    const { helper, ...inputProps } = props;
    return <InputField label={t(label)} value={draft[key]} editable={!loading}
      helper={helper ? t(helper) : undefined} error={errors[errorKey] ? t(errors[errorKey]!) : undefined}
      onChangeText={value => setDraft(previous => ({ ...previous, [key]: value }))}
      autoComplete="off" importantForAutofill="no" textContentType="none" autoCorrect={false}
      autoCapitalize="none" isPassword={key === 'password' || key === 'confirmation'} {...inputProps} />;
  }

  return (
    <SafeAreaView style={{ flex: 1, backgroundColor: colors.bg }}>
      <KeyboardAvoidingView style={{ flex: 1 }} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
        <ScrollView keyboardShouldPersistTaps="handled" contentContainerStyle={{ padding: space[4], alignItems: 'center' }}>
          <View style={{ width: '100%', maxWidth: contentMax, gap: space[3] }}>
            <Typography variant="title" tone="primary" accessibilityRole="header">{t('register')}</Typography>
            <Notice>{t('synthetic_only')}</Notice>
            <Card>
              {field('cedula', 'cedula', 'cedula', { keyboardType: 'number-pad', maxLength: 10, helper: 'cedula_help' })}
              {field('firstName', 'first_name', 'firstName', { autoCapitalize: 'words', maxLength: 100 })}
              {field('secondName', 'second_name', 'secondName', { autoCapitalize: 'words', maxLength: 100, helper: 'second_name_help' })}
              {field('firstSurname', 'first_surname', 'firstSurname', { autoCapitalize: 'words', maxLength: 100 })}
              {field('secondSurname', 'second_surname', 'secondSurname', { autoCapitalize: 'words', maxLength: 100, helper: 'second_surname_help' })}
              <BirthDateField disabled={loading} error={errors.birthDate ? t(errors.birthDate) : undefined}
                value={{ day: draft.birthDay, month: draft.birthMonth, year: draft.birthYear }}
                onChange={next => setDraft(previous => ({ ...previous, birthDay: next.day, birthMonth: next.month, birthYear: next.year }))} />
              {field('email', 'email', 'email', { keyboardType: 'email-address', maxLength: 254, helper: 'email_help' })}
              {field('phone', 'phone', 'phone', { keyboardType: 'phone-pad', maxLength: 16, helper: 'phone_help' })}
              {field('password', 'login_secret_label', 'password')}
              <View accessibilityRole="list" style={{ gap: space[1] }}>
                <Typography variant="caption" tone="muted">{t('password_rules_title')}</Typography>
                {RULES.map(([rule, key]) => (
                  <View key={rule} accessible accessibilityLabel={`${t(key)}: ${t(checks[rule] ? 'password_rule_met' : 'password_rule_unmet')}`}
                    style={{ flexDirection: 'row', alignItems: 'center', gap: space[2] }}>
                    <Icon name={checks[rule] ? 'check' : 'circleOutline'} color={checks[rule] ? colors.successText : colors.textMuted} />
                    <Typography variant="caption" tone={checks[rule] ? 'success' : 'muted'}>{t(key)}</Typography>
                  </View>
                ))}
              </View>
              {field('confirmation', 'confirm_password', 'confirmation', { onSubmitEditing: submit, helper: 'confirm_password_help' })}
              {error && <Notice tone="danger">{t(error)}</Notice>}
              <Button title={t('register')} loading={loading} onPress={submit} />
              {loading && <Typography variant="caption" tone="muted" align="center" accessibilityLiveRegion="polite">{t('registering')}</Typography>}
              <Button title={t('back_login')} variant="ghost" disabled={loading} onPress={onBack} />
            </Card>
          </View>
        </ScrollView>
      </KeyboardAvoidingView>
    </SafeAreaView>
  );
}
