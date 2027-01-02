import React, { useCallback, useEffect, useState } from 'react';
import { View } from 'react-native';
import { fetchIncident, IncidentFailure, type Incident, type IncidentErrorCode } from '../../api/incidents';
import { Button } from '../../components/atoms/Button';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { FieldCard } from '../../components/molecules/FieldCard';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { isPreviewSession } from '../profile/identity';
import { previewIncident } from './previewIncidents';
import { categoryIcon, categoryKey, formatDate, parishName, reasonKey, statusKey, statusTone } from './presentation';
import { useConnection, useParishes } from './useIncidentApi';

export function IncidentDetailScreen({ accessToken, incidentId }: { accessToken: string; incidentId: string }) {
  const { t } = useI18n();
  const connection = useConnection(accessToken);
  const parishes = useParishes(connection);
  const [incident, setIncident] = useState<Incident | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<IncidentErrorCode | null>(null);

  const load = useCallback(async () => {
    setError(null);
    // Offline design preview: synthetic incident, no network call.
    if (isPreviewSession(accessToken)) {
      const found = previewIncident(incidentId);
      setIncident(found);
      if (!found) setError('error_incident_not_found');
      setLoading(false);
      return;
    }
    setLoading(true);
    try {
      setIncident(await fetchIncident(connection, incidentId));
    } catch (failure) {
      setError(failure instanceof IncidentFailure ? failure.code : 'error_unexpected');
    } finally {
      setLoading(false);
    }
  }, [connection, incidentId, accessToken]);

  useEffect(() => {
    void load();
  }, [load]);

  return (
    <>
      {incident && (
        <>
          <View style={{ gap: space[2], paddingVertical: space[2] }}>
            <Typography variant="display" accessibilityRole="header">{incident.summary}</Typography>
            <Chip tone={statusTone(incident.status)}>{t(statusKey(incident.status))}</Chip>
          </View>
          {incident.reasonCode && <Notice tone="warning">{t(reasonKey(incident.reasonCode))}</Notice>}
          <FieldCard label={t('report_description')} value={incident.description} />
          <FieldCard label={t('report_category')} value={t(categoryKey(incident.category))} icon={categoryIcon(incident.category)} />
          <FieldCard
            label={t('incident_parish')}
            icon="pin"
            value={incident.parishRef
              ? parishName(parishes, incident.parishRef) ?? t('incident_parish_unavailable')
              : t('incident_parish_pending')}
          />
          <FieldCard label={t('incident_created')} value={formatDate(incident.createdAt)} icon="calendar" />
          <FieldCard label={t('incident_updated')} value={formatDate(incident.updatedAt)} icon="clock" />
        </>
      )}
      {error && <Notice tone="danger">{t(error)}</Notice>}
      <Button title={t('refresh')} variant="ghost" loading={loading} onPress={() => void load()} />
    </>
  );
}
