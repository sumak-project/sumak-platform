import React, { useState } from 'react';
import { View, StyleSheet } from 'react-native';
import { InputField } from '../molecules/InputField';
import { Button } from '../atoms/Button';
import { Typography } from '../atoms/Typography';
import { useLanguage } from '../../i18n/LanguageContext';
import { TranslationKey } from '../../i18n/translations';
import { API_BASE_URL, REALM } from '../../api/config';
import { AdminIdentity, SignInFailure, signIn } from '../../api/session';
import { colors } from '../../theme/colors';

interface LoginFormProps {
  onSignedIn: (username: string, identity: AdminIdentity) => void;
}

export const LoginForm = ({ onSignedIn }: LoginFormProps) => {
  const { t } = useLanguage();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<TranslationKey | null>(null);
  const [isLoading, setIsLoading] = useState(false);

  const handleLogin = async () => {
    if (isLoading) return;
    if (!API_BASE_URL) {
      setError('error_unavailable');
      return;
    }
    if (!username.trim() || !password) {
      setError('error_missing');
      return;
    }

    setError(null);
    setIsLoading(true);
    try {
      const identity = await signIn(API_BASE_URL, REALM, username.trim(), password);
      onSignedIn(username.trim(), identity);
    } catch (failure) {
      setError(failure instanceof SignInFailure ? failure.code : 'error_unexpected');
      setIsLoading(false);
    }
  };

  return (
    <View style={styles.card}>
      <InputField
        label={t('login_username_label')}
        placeholder={t('login_username_placeholder')}
        iconName="person-outline"
        value={username}
        onChangeText={setUsername}
        autoCapitalize="none"
        autoCorrect={false}
      />
      <InputField
        label={t('login_password_label')}
        placeholder={t('login_password_placeholder')}
        iconName="lock-closed-outline"
        isPassword
        value={password}
        onChangeText={setPassword}
        autoCapitalize="none"
        autoCorrect={false}
        onSubmitEditing={handleLogin}
      />

      {error && (
        <Typography variant="caption" color={colors.error} align="center">
          {t(error)}
        </Typography>
      )}

      <View style={styles.buttonContainer}>
        <Button title={t('login_button')} onPress={handleLogin} loading={isLoading} />
      </View>
    </View>
  );
};

const styles = StyleSheet.create({
  card: {
    backgroundColor: colors.white,
    borderRadius: 16,
    padding: 24,
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 4 },
    shadowOpacity: 0.1,
    shadowRadius: 12,
    elevation: 5,
    width: '100%',
    maxWidth: 420,
  },
  buttonContainer: {
    marginTop: 8,
  },
});
