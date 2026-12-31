import React from 'react';
import { View } from 'react-native';
import { Button } from '../../components/atoms/Button';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { identityOf } from './identity';

interface ProfileScreenProps {
  accessToken: string;
  onSettings: () => void;
  onLogout: () => void;
}

/** Profile: name, masked cedula, and access to preferences (theme, language) and logout. */
export function ProfileScreen({ accessToken, onSettings, onLogout }: ProfileScreenProps) {
  const { t } = useI18n();
  const { name, maskedCedula } = identityOf(accessToken);
  return (
    <>
      <Typography variant="display" tone="primary" accessibilityRole="header">{t('profile_title')}</Typography>
      <Card>
        <View style={{ gap: space[1] }}>
          <Typography variant="heading" tone="primary">{name ?? t('profile_name_unknown')}</Typography>
          <Typography variant="label" tone="muted">{t('cedula')}</Typography>
          <Typography>{maskedCedula}</Typography>
        </View>
      </Card>
      <Button title={t('settings')} variant="secondary" icon="settings" onPress={onSettings} />
      <Button title={t('logout')} variant="secondary" icon="logout" onPress={onLogout} />
    </>
  );
}
