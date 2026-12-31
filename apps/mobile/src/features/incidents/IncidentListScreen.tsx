import React, { useCallback, useEffect, useState } from 'react';
import { View } from 'react-native';
import { fetchMyIncidents, IncidentFailure, type Incident, type IncidentErrorCode } from '../../api/incidents';
import { Button } from '../../components/atoms/Button';
import { Typography } from '../../components/atoms/Typography';
import { IncidentCard } from '../../components/molecules/IncidentCard';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { isPreviewSession } from '../profile/identity';
import { previewIncidents } from './previewIncidents';
import { categoryIcon, categoryKey, formatDate, parishName, statusKey, statusTone } from './presentation';
import { useConnection, useParishes } from './useIncidentApi';

interface IncidentListScreenProps {
  accessToken: string;
  onOpenIncident: (incidentId: string) => void;
}

export function IncidentListScreen({ accessToken, onOpenIncident }: IncidentListScreenProps) {
  const { t } = useI18n();
  const connection = useConnection(accessToken);
  const parishes = useParishes(connection);
  const [items, setItems] = useState<Incident[]>([]);
  const [cursor, setCursor] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<IncidentErrorCode | null>(null);

  // A null cursor reloads from the start; otherwise the next page is appended.
  const load = useCallback(async (after: string | null) => {
    // Offline design preview: synthetic incidents, no network call.
    if (isPreviewSession(accessToken)) {
      setItems(previewIncidents());
      setCursor(null);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const page = await fetchMyIncidents(connection, after);
      setItems((current) => (after ? [...current, ...page.items] : page.items));
      setCursor(page.nextCursor);
    } catch (failure) {
      setError(failure instanceof IncidentFailure ? failure.code : 'error_unexpected');
    } finally {
      setLoading(false);
    }
  }, [connection, accessToken]);

  useEffect(() => {
    void load(null);
  }, [load]);

  return (
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" accessibilityRole="header">{t('incidents_title')}</Typography>
        <Typography tone="muted">{t('incidents_subtitle')}</Typography>
      </View>
      {items.map((incident) => (
        <IncidentCard
          key={incident.incidentId}
          title={incident.summary}
          meta={[t(categoryKey(incident.category)), parishName(parishes, incident.parishRef), formatDate(incident.createdAt)]
            .filter(Boolean)
            .join(' · ')}
          icon={categoryIcon(incident.category)}
          status={t(statusKey(incident.status))}
          tone={statusTone(incident.status)}
          onPress={() => onOpenIncident(incident.incidentId)}
        />
      ))}
      {!loading && !error && items.length === 0 && <Notice>{t('incidents_empty')}</Notice>}
      {error && <Notice tone="danger">{t(error)}</Notice>}
      {cursor && !error && (
        <Button title={t('incidents_more')} variant="secondary" loading={loading} onPress={() => void load(cursor)} />
      )}
      <Button title={t('refresh')} variant="ghost" loading={loading} onPress={() => void load(null)} />
    </>
  );
}
