import React from 'react';
import { View, StyleSheet, ScrollView, Image } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { Button } from '../components/atoms/Button';
import { Typography } from '../components/atoms/Typography';
import { AdminIdentity } from '../api/session';
import { useLanguage } from '../i18n/LanguageContext';
import { colors } from '../theme/colors';
import { spacing } from '../theme/spacing';

interface IdentityScreenProps {
  username: string;
  identity: AdminIdentity;
  onLogout: () => void;
}

export const IdentityScreen = ({ username, identity, onLogout }: IdentityScreenProps) => {
  const { t } = useLanguage();
  const sections = [
    { label: t('identity_account'), values: [identity.accountRef] },
    { label: t('identity_roles'), values: identity.roles.map((r) => `${r.role} (${r.scope})`) },
    { label: t('identity_scopes'), values: identity.scopes },
    { label: t('identity_actions'), values: identity.effectiveActions },
    { label: t('identity_version'), values: [String(identity.version)] },
  ];

  return (
    <SafeAreaView style={styles.container}>
      <ScrollView contentContainerStyle={styles.content}>
        <Image source={require('../../assets/logoSumak.jpeg')} style={styles.logo} resizeMode="contain" />
        <Typography variant="h2" color={colors.primary} align="center">
          {t('identity_title')}
        </Typography>
        <Typography variant="subtitle" align="center" style={styles.username}>
          {username}
        </Typography>

        <View style={styles.card}>
          {sections.map(({ label, values }) => (
            <View key={label} style={styles.section}>
              <Typography variant="caption" color={colors.textSecondary}>
                {label}
              </Typography>
              {(values.length ? values : [t('identity_none')]).map((value) => (
                <Typography key={value} selectable>
                  {value}
                </Typography>
              ))}
            </View>
          ))}
          <Button title={t('logout')} onPress={onLogout} />
        </View>
      </ScrollView>
    </SafeAreaView>
  );
};

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: colors.background,
  },
  content: {
    padding: spacing.l,
    alignItems: 'center',
  },
  logo: {
    width: 96,
    height: 96,
    marginBottom: spacing.m,
  },
  username: {
    marginTop: spacing.xs,
    marginBottom: spacing.l,
  },
  card: {
    backgroundColor: colors.white,
    borderRadius: 16,
    padding: spacing.l,
    width: '100%',
    maxWidth: 420,
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 4 },
    shadowOpacity: 0.1,
    shadowRadius: 12,
    elevation: 5,
  },
  section: {
    marginBottom: spacing.m,
  },
});
