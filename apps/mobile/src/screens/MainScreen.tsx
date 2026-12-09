import React, { useEffect, useMemo, useState } from 'react';
import type { AdminIdentity } from '../api/session';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { useI18n } from '../i18n/I18nContext';
import { HomeScreen } from '../features/home/HomeScreen';
import { SectionPlaceholder } from '../features/sections/SectionPlaceholder';
import { UsersScreen } from '../features/users/UsersScreen';
import { visibleSections } from '../sections/sections';
import { AppLayout } from '../templates/AppLayout';

interface MainScreenProps {
  username: string;
  identity: AdminIdentity;
  accessToken: string;
  onLogout: () => void;
}

/** Signed-in shell: role-based sections, one screen per section. */
export function MainScreen({ username, identity, accessToken, onLogout }: MainScreenProps) {
  const { t } = useI18n();
  const sections = useMemo(() => visibleSections(identity), [identity]);
  const [active, setActive] = useState('home');
  const [settingsOpen, setSettingsOpen] = useState(false);
  const current = sections.find((s) => s.id === active) ?? sections[0];

  useEffect(() => {
    if (!sections.some((s) => s.id === active)) setActive(sections[0].id);
  }, [sections, active]);

  return (
    <AppLayout
      title={t(current.label)}
      sections={sections}
      active={current.id}
      onSelect={setActive}
      onSettings={() => setSettingsOpen(true)}
      onLogout={onLogout}
    >
      {current.id === 'home' && <HomeScreen username={username} identity={identity} accessToken={accessToken} />}
      {current.id === 'users' && <UsersScreen accessToken={accessToken} />}
      {!current.built && <SectionPlaceholder />}
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </AppLayout>
  );
}
