import React, { useCallback, useEffect, useRef, useState } from 'react';
import { BackHandler } from 'react-native';
import { SettingsSheet } from '../components/organisms/SettingsSheet';
import { HomeScreen } from '../features/home/HomeScreen';
import { IncidentDetailScreen } from '../features/incidents/IncidentDetailScreen';
import { IncidentListScreen } from '../features/incidents/IncidentListScreen';
import { ReportIncidentScreen } from '../features/incidents/ReportIncidentScreen';
import { useI18n } from '../i18n/I18nContext';
import { AppLayout } from '../templates/AppLayout';
import { backFrom, titleKey, type Route } from './routes';

interface MainScreenProps {
  accessToken: string;
  onLogout: () => void;
}

export function MainScreen({ accessToken, onLogout }: MainScreenProps) {
  const { t } = useI18n();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [route, setRoute] = useState<Route>({ name: 'home' });
  const telegramOffered = useRef(false);
  const atHome = route.name === 'home';
  const goBack = useCallback(() => setRoute(backFrom), []);
  const openIncident = (incidentId: string) =>
    setRoute((from) => ({ name: 'detail', incidentId, from: from.name === 'list' ? 'list' : 'home' }));

  // Android hardware back returns to the previous screen instead of leaving the app.
  useEffect(() => {
    if (atHome) return;
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      goBack();
      return true;
    });
    return () => subscription.remove();
  }, [atHome, goBack]);

  return (
    <AppLayout
      key={route.name}
      title={t(titleKey(route))}
      onBack={atHome ? undefined : goBack}
      onSettings={() => setSettingsOpen(true)}
      onLogout={onLogout}
    >
      {atHome && (
        <HomeScreen
          accessToken={accessToken}
          telegramOffered={telegramOffered}
          onReport={() => setRoute({ name: 'report' })}
          onMyIncidents={() => setRoute({ name: 'list' })}
        />
      )}
      {route.name === 'report' && <ReportIncidentScreen accessToken={accessToken} onOpenIncident={openIncident} />}
      {route.name === 'list' && <IncidentListScreen accessToken={accessToken} onOpenIncident={openIncident} />}
      {route.name === 'detail' && <IncidentDetailScreen accessToken={accessToken} incidentId={route.incidentId} />}
      {settingsOpen && <SettingsSheet onClose={() => setSettingsOpen(false)} />}
    </AppLayout>
  );
}
