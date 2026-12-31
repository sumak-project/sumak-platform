import React, { useRef, useState } from 'react';
import { Image, View } from 'react-native';
import { CATEGORIES, IncidentFailure, reportIncident, type IncidentErrorCode } from '../../api/incidents';
import { Button } from '../../components/atoms/Button';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { LocationCard } from '../../components/molecules/LocationCard';
import { UploadBox } from '../../components/molecules/UploadBox';
import { InputField } from '../../components/molecules/InputField';
import { Notice } from '../../components/molecules/Notice';
import { OptionList } from '../../components/molecules/OptionList';
import { useI18n } from '../../i18n/I18nContext';
import { controlHeight, radius, space } from '../../theme/tokens';
import { useTheme } from '../../preferences/PreferencesContext';
import { log } from '../../api/log';
import { isPreviewSession } from '../profile/identity';
import { PREVIEW_GEO, PREVIEW_INCIDENT_ID } from './previewIncidents';
import { currentLocation, LocationFailure, type LocationError } from './location';
import { categoryKey } from './presentation';
import {
  EMPTY_FORM, MAX_DESCRIPTION, MAX_SUMMARY, prepareSubmission, validateReport,
  type ReportForm, type ReportFormError, type Submission,
} from './reportDraft';
import { MAX_PHOTOS, type Photo } from './photos';
import { newId, useConnection } from './useIncidentApi';
import { usePhotoUploads } from './usePhotoUploads';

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
  const photoUploads = usePhotoUploads(connection, newId);
  const [error, setError] = useState<ReportFormError | LocationError | IncidentErrorCode | null>(null);
  const [createdId, setCreatedId] = useState<string | null>(null);
  // Survives a failed attempt so that the retry repeats the same ids.
  const submission = useRef<Submission | null>(null);
  const update = (changes: Partial<ReportForm>) => setForm((current) => ({ ...current, ...changes }));

  const preview = isPreviewSession(accessToken);

  const locate = async () => {
    setLocating(true);
    setError(null);
    try {
      update({ geo: preview ? PREVIEW_GEO : await currentLocation() });
    } catch (failure) {
      setError(failure instanceof LocationFailure ? failure.code : 'error_location_unavailable');
    } finally {
      setLocating(false);
    }
  };

  const submit = async () => {
    const checked = validateReport({ ...form, mediaIds: photoUploads.mediaIds });
    if ('error' in checked) {
      setError(checked.error);
      return;
    }
    if (preview) {
      // Offline design preview: nothing is sent.
      log('INFO', { operation: 'report_incident', message: 'Preview report accepted locally' });
      setCreatedId(PREVIEW_INCIDENT_ID);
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
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" accessibilityRole="header">{t('report_title')}</Typography>
        <Typography tone="muted">{t('report_subtitle')}</Typography>
      </View>
      <OptionList
        reference
        label={t('report_category')}
        value={form.category}
        options={CATEGORIES.map((value) => ({ value, label: t(categoryKey(value)) }))}
        onChange={(category) => update({ category })}
      />
      <InputField
        reference
        label={t('report_summary')}
        placeholder={t('report_summary_placeholder')}
        value={form.summary}
        onChangeText={(summary) => update({ summary })}
        maxLength={MAX_SUMMARY}
      />
      <InputField
        reference
        label={t('report_description')}
        placeholder={t('report_description_placeholder')}
        value={form.description}
        onChangeText={(description) => update({ description })}
        maxLength={MAX_DESCRIPTION}
        multiline
        numberOfLines={5}
        textAlignVertical="top"
      />
      <View style={{ gap: space[2] }}>
        <Typography style={{ fontWeight: '700' }}>{t('report_location')}</Typography>
        <Typography variant="caption" tone="muted">{t('report_location_hint')}</Typography>
        <LocationCard
          status={form.geo ? t('report_location_ready', { meters: Math.round(form.geo.accuracyMeters) }) : undefined}
          actionLabel={t(form.geo ? 'report_location_again' : 'report_location_use')}
          loading={locating}
          disabled={sending}
          onAction={locate}
        />
      </View>
      <PhotoSection uploads={photoUploads} disabled={sending} />
      {error && <Notice tone="danger">{t(error)}</Notice>}
      <Button brand title={t('report_send')} loading={sending} disabled={locating || photoUploads.inFlight} onPress={submit} />
    </>
  );
}

const STATUS_TEXT = {
  selected: 'photo_status_waiting', hashing: 'photo_status_preparing', intent: 'photo_status_preparing',
  uploading: 'photo_status_uploading', confirming: 'photo_status_checking', ready: 'photo_status_ready',
  failed: 'photo_status_failed',
} as const;

function PhotoSection({ uploads, disabled }: { uploads: ReturnType<typeof usePhotoUploads>; disabled: boolean }) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const { photos } = uploads;
  return (
    <View style={{ gap: space[2] }}>
      <Typography style={{ fontWeight: '700' }}>{t('photos_title')}</Typography>
      {photos.map((photo: Photo) => (
        <View key={photo.localId} style={{ flexDirection: 'row', alignItems: 'center', gap: space[3] }}>
          <Image
            source={{ uri: photo.uri }}
            accessibilityLabel={t('photo_thumbnail')}
            style={{ width: controlHeight, height: controlHeight, borderRadius: radius.md, backgroundColor: colors.surfaceSunken }}
          />
          <View style={{ flex: 1 }}>
            <Typography variant="caption">{t(STATUS_TEXT[photo.status])}</Typography>
            {photo.status === 'failed' && photo.reason && (
              <Typography variant="caption" tone="muted">{t(photo.reason)}</Typography>
            )}
          </View>
          {photo.status === 'failed' && photo.retryable && (
            <Button title={t('photo_retry')} variant="ghost" onPress={() => uploads.retry(photo.localId)} />
          )}
          <Button title={t('photo_remove')} variant="ghost" icon="close" onPress={() => uploads.remove(photo.localId)} />
        </View>
      ))}
      {uploads.problem && <Notice tone="warning">{t(uploads.problem)}</Notice>}
      {uploads.failedCount > 0 && <Notice tone="warning">{t('photos_failed_note')}</Notice>}
      <UploadBox
        title={t('photos_upload')}
        hint={t('photos_upload_hint')}
        disabled={disabled || photos.length >= MAX_PHOTOS}
        onPress={uploads.pick}
      />
    </View>
  );
}
