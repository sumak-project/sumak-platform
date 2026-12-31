import React from 'react';
import { View } from 'react-native';
import { Button } from '../../components/atoms/Button';
import { Typography } from '../../components/atoms/Typography';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import type { TrackingState } from './useTrackingData';

/** Loading and error states of the tracking screens; the error offers a retry. */
export function TrackingStatus({ state, onRetry }: { state: Exclude<TrackingState, { status: 'ready' }>; onRetry: () => void }) {
  const { t } = useI18n();
  return (
    <>
      <View style={{ paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{t('tracking_title')}</Typography>
      </View>
      {state.status === 'loading' && <Notice>{t('tracking_loading')}</Notice>}
      {state.status === 'error' && (
        <>
          <Notice tone="danger">{t(state.code)}</Notice>
          <Button title={t('refresh')} variant="secondary" onPress={onRetry} />
        </>
      )}
    </>
  );
}
