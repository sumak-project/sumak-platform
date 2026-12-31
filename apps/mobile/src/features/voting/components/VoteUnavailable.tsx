import React from 'react';
import { ActivityIndicator, View } from 'react-native';
import { Button } from '../../../components/atoms/Button';
import { Notice } from '../../../components/molecules/Notice';
import { useI18n } from '../../../i18n/I18nContext';
import { useTheme } from '../../../preferences/PreferencesContext';
import { space } from '../../../theme/tokens';
import type { VotingState } from '../useVoting';

/** What to show while the vote content is loading, failed, or there is no active vote (system status, recovery). */
export function VoteUnavailable({ state, onRetry }: { state: VotingState; onRetry: () => void }) {
  const { t } = useI18n();
  const { colors } = useTheme();
  if (state.status === 'loading') {
    return (
      <View accessibilityLabel={t('vote_loading')} style={{ paddingVertical: space[5] }}>
        <ActivityIndicator color={colors.brand} />
      </View>
    );
  }
  if (state.status === 'error') {
    return (
      <View style={{ gap: space[2] }}>
        <Notice tone="danger">{t('vote_load_error')}</Notice>
        <Button title={t('vote_retry')} variant="secondary" onPress={onRetry} />
      </View>
    );
  }
  return <Notice>{t('vote_none_active')}</Notice>;
}
