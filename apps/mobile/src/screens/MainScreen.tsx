import React, { useState } from 'react';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { useI18n } from '../i18n/I18nContext';
import { HomeScreen } from '../features/home/HomeScreen';
import { AppLayout } from '../templates/AppLayout';

interface MainScreenProps {
  username: string;
  accessToken: string;
  onLogout: () => void;
}

export function MainScreen({ username, accessToken, onLogout }: MainScreenProps) {
  const { t } = useI18n();
  const [settingsOpen, setSettingsOpen] = useState(false);

  return (
    <AppLayout
      title={t('nav_home')}
      onSettings={() => setSettingsOpen(true)}
      onLogout={onLogout}
    >
      <HomeScreen username={username} accessToken={accessToken} />
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </AppLayout>
  );
}
