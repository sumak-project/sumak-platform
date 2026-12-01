import React, { useEffect, useState } from 'react';
import { View, StyleSheet, ScrollView, Image, KeyboardAvoidingView, Platform, Keyboard } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { LanguageSelector } from '../components/molecules/LanguageSelector';
import { LoginForm } from '../components/organisms/LoginForm';
import { FooterLogos } from '../components/molecules/FooterLogos';
import { Typography } from '../components/atoms/Typography';
import { colors } from '../theme/colors';
import { useLanguage } from '../i18n/LanguageContext';
import { AdminIdentity } from '../api/session';
import { APP_ENV } from '../api/config';

interface LoginScreenProps {
  onSignedIn: (username: string, identity: AdminIdentity) => void;
}

export const LoginScreen = ({ onSignedIn }: LoginScreenProps) => {
  const { t } = useLanguage();
  const [isKeyboardVisible, setKeyboardVisible] = useState(false);

  useEffect(() => {
    const keyboardDidShowListener = Keyboard.addListener(
      Platform.OS === 'ios' ? 'keyboardWillShow' : 'keyboardDidShow',
      () => setKeyboardVisible(true)
    );
    const keyboardDidHideListener = Keyboard.addListener(
      Platform.OS === 'ios' ? 'keyboardWillHide' : 'keyboardDidHide',
      () => setKeyboardVisible(false)
    );

    return () => {
      keyboardDidHideListener.remove();
      keyboardDidShowListener.remove();
    };
  }, []);

  return (
    <SafeAreaView style={styles.container}>
      <View style={styles.header}>
        <Typography variant="caption" color={colors.textSecondary} weight="bold">
          {`${t('environment_label')}: ${APP_ENV ? APP_ENV.toUpperCase() : t('environment_local')}`}
        </Typography>
        <LanguageSelector />
      </View>

      <KeyboardAvoidingView
        style={{ flex: 1 }}
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
      >
        <ScrollView
          contentContainerStyle={styles.scrollContent}
          keyboardShouldPersistTaps="handled"
          showsVerticalScrollIndicator={false}
        >

          <View style={styles.logoContainer}>
            <Image
              source={require('../../assets/logoSumak.jpeg')}
              style={styles.logo}
              resizeMode="contain"
            />
          </View>

          <View style={styles.titleContainer}>
            <Typography variant="h2" color={colors.primary} align="center" style={styles.title}>
              {t('login_title')}
            </Typography>
            <Typography variant="body" color={colors.textSecondary} align="center" style={styles.subtitle}>
              {t('login_subtitle')}
            </Typography>
          </View>

          <View style={styles.formContainer}>
            <LoginForm onSignedIn={onSignedIn} />
          </View>

        </ScrollView>
      </KeyboardAvoidingView>

      {!isKeyboardVisible && (
        <View style={styles.footerContainer}>
          <FooterLogos />
        </View>
      )}
    </SafeAreaView>
  );
};

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: colors.background,
  },
  scrollContent: {
    flexGrow: 1,
    paddingHorizontal: 24,
    paddingBottom: 20,
  },
  header: {
    paddingTop: 16,
    paddingBottom: 8,
    paddingHorizontal: 24,
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    zIndex: 10,
  },
  logoContainer: {
    alignItems: 'center',
    marginBottom: 24,
  },
  logo: {
    width: 120,
    height: 120,
  },
  titleContainer: {
    marginBottom: 32,
    alignItems: 'center',
  },
  title: {
    marginBottom: 8,
  },
  subtitle: {
    fontSize: 14,
  },
  formContainer: {
    alignItems: 'center',
    width: '100%',
  },
  footerContainer: {
    paddingBottom: 20,
  },
});
