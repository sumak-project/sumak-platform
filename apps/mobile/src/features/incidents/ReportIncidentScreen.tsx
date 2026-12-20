import React, { useRef, useState } from 'react';
import { View } from 'react-native';
import { CATEGORIES, IncidentFailure, reportIncident, type IncidentErrorCode } from '../../api/incidents';
import { Button } from '../../components/atoms/Button';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { InputField } from '../../components/molecules/InputField';
import { Notice } from '../../components/molecules/Notice';
import { OptionList } from '../../components/molecules/OptionList';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { currentLocation, LocationFailure, type LocationError } from './location';
import { categoryKey } from './presentation';
import {
  EMPTY_FORM, MAX_DESCRIPTION, MAX_SUMMARY, prepareSubmission, validateReport,
  type ReportForm, type ReportFormError, type Submission,
} from './reportDraft';
import { newId, useConnection } from './useIncidentApi';

interface ReportIncidentScreenProps {
  accessToken: string;
  onOpenIncident: (incidentId: string) => void;
}

export function ReportIncidentScreen({ accessToken, onOpenIncident }: ReportIncidentScreenProps) {
  const { t } = useI18n();
  const connection = useConnection(accessToken);
  const [form, setForm] = useState<ReportForm>(EMPTY_FORM);
  const [locating, setLocating] = useState(false);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<ReportFormError | LocationError | IncidentErrorCode | null>(null);
  const [createdId, setCreatedId] = useState<string | null>(null);
  // Survives a failed attempt so that the retry repeats the same ids.
  const submission = useRef<Submission | null>(null);
  const update = (changes: Partial<ReportForm>) => setForm((current) => ({ ...current, ...changes }));

  const locate = async () => {
    setLocating(true);
    setError(null);
    try {
      update({ geo: await currentLocation() });
    } catch (failure) {
      setError(failure instanceof LocationFailure ? failure.code : 'error_location_unavailable');
    } finally {
      setLocating(false);
    }
  };

  const submit = async () => {
    const checked = validateReport(form);
    if ('error' in checked) {
      setError(checked.error);
      return;
    }
    submission.current = prepareSubmission(submission.current, checked.content, newId);
    setSending(true);
    setError(null);
    try {
      const { incidentId } = await reportIncident(connection, submission.current.input);
      setCreatedId(incidentId);
    } catch (failure) {
      const code = failure instanceof IncidentFailure ? failure.code : 'error_unexpected';
      // A conflicting id never succeeds again: the next attempt, after checking the list, is a new command.
      if (code === 'error_incident_conflict') submission.current = null;
      setError(code);
    } finally {
      setSending(false);
    }
  };

  if (createdId) {
    return (
      <Card title={t('report_sent_title')}>
        <Notice tone="success">{t('report_sent')}</Notice>
        <Button title={t('report_view')} onPress={() => onOpenIncident(createdId)} />
      </Card>
    );
  }

  return (
    <Card>
      <OptionList
        label={t('report_category')}
        value={form.category}
        options={CATEGORIES.map((value) => ({ value, label: t(categoryKey(value)) }))}
        onChange={(category) => update({ category })}
      />
      <InputField
        label={t('report_summary')}
        value={form.summary}
        onChangeText={(summary) => update({ summary })}
        maxLength={MAX_SUMMARY}
      />
      <InputField
        label={t('report_description')}
        value={form.description}
        onChangeText={(description) => update({ description })}
        maxLength={MAX_DESCRIPTION}
        multiline
        numberOfLines={4}
        textAlignVertical="top"
      />
      <View style={{ gap: space[2] }}>
        <Typography variant="label" tone="muted">{t('report_location')}</Typography>
        <Typography variant="caption" tone="muted">{t('report_location_hint')}</Typography>
        {form.geo && (
          <Notice tone="success">
            {t('report_location_ready', { meters: Math.round(form.geo.accuracyMeters) })}
          </Notice>
        )}
        <Button
          title={t(form.geo ? 'report_location_again' : 'report_location_use')}
          icon="location"
          variant="secondary"
          loading={locating}
          disabled={sending}
          onPress={locate}
        />
      </View>
      {error && <Notice tone="danger">{t(error)}</Notice>}
      <Button title={t('report_send')} icon="send" loading={sending} disabled={locating} onPress={submit} />
    </Card>
  );
}
