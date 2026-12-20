import React, { useCallback, useEffect, useState } from 'react';
import { View } from 'react-native';
import { fetchIncident, IncidentFailure, type Incident, type IncidentErrorCode } from '../../api/incidents';
import { Button } from '../../components/atoms/Button';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { categoryKey, formatDate, parishName, reasonKey, statusKey, statusTone } from './presentation';
import { useConnection, useParishes } from './useIncidentApi';

export function IncidentDetailScreen({ accessToken, incidentId }: { accessToken: string; incidentId: string }) {
  const { t } = useI18n();
  const connection = useConnection(accessToken);
  const parishes = useParishes(connection);
  const [incident, setIncident] = useState<Incident | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<IncidentErrorCode | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setIncident(await fetchIncident(connection, incidentId));
    } catch (failure) {
      setError(failure instanceof IncidentFailure ? failure.code : 'error_unexpected');
    } finally {
      setLoading(false);
    }
  }, [connection, incidentId]);

  useEffect(() => {
    void load();
  }, [load]);

  const field = (label: string, value: string) => (
    <View style={{ gap: space[1] }}>
      <Typography variant="label" tone="muted">{label}</Typography>
      <Typography>{value}</Typography>
    </View>
  );

  return (
    <>
      {incident && (
        <Card title={incident.summary}>
          <Chip tone={statusTone(incident.status)}>{t(statusKey(incident.status))}</Chip>
          {incident.reasonCode && <Notice tone="warning">{t(reasonKey(incident.reasonCode))}</Notice>}
          {field(t('report_category'), t(categoryKey(incident.category)))}
          {field(t('incident_parish'), incident.parishRef
            ? parishName(parishes, incident.parishRef) ?? t('incident_parish_unavailable')
            : t('incident_parish_pending'))}
          {field(t('report_description'), incident.description)}
          {field(t('incident_created'), formatDate(incident.createdAt))}
          {field(t('incident_updated'), formatDate(incident.updatedAt))}
        </Card>
      )}
      {error && <Notice tone="danger">{t(error)}</Notice>}
      <Button title={t('refresh')} variant="ghost" loading={loading} onPress={() => void load()} />
    </>
  );
}
