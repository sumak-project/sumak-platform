import React, { useEffect, useState } from 'react';
import { View } from 'react-native';
import { getBaseUrl } from '../../api/baseUrl';
import { fetchTelegramState, type TelegramState } from '../../api/session';
import { Button } from '../../components/atoms/Button';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { ActionCard } from '../../components/molecules/ActionCard';
import { FeaturedCard } from '../../components/molecules/FeaturedCard';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { identityOf, isPreviewSession } from '../profile/identity';
import { TelegramSheet } from '../telegram/TelegramSheet';
import { VoteUnavailable } from '../voting/components/VoteUnavailable';
import type { VotingState } from '../voting/useVoting';
import { localize } from '../voting/votingRepository';

interface HomeScreenProps {
  accessToken: string;
  onReport: () => void;
  onMyIncidents: () => void;
  /** Real vote content: the card shows the active process, or a loading, empty or error state. */
  voting: VotingState;
  onRetryVoting: () => void;
  onVote: () => void;
  onVotes: () => void;
  onInformed: () => void;
  onTracking: () => void;
  /** Held by the session: Telegram is offered once, not on every return to Home. */
  telegramOffered: React.MutableRefObject<boolean>;
}

export function HomeScreen({ accessToken, onReport, onMyIncidents, voting, onRetryVoting, onVote, onVotes, onInformed, onTracking, telegramOffered }: HomeScreenProps) {
  const { t, language } = useI18n();
  const preview = isPreviewSession(accessToken);
  const { name } = identityOf(accessToken);
  const [telegram, setTelegram] = useState<TelegramState | null>(null);
  const [sheetOpen, setSheetOpen] = useState(false);

  useEffect(() => {
    // The offline design preview has no backend: no network call, mock data only.
    if (preview) return;
    let active = true;
    // Failure or no notification backend yields null: nothing is shown.
    void fetchTelegramState(getBaseUrl(), accessToken).then((state) => {
      if (!active) return;
      setTelegram(state);
      setSheetOpen(state === 'NOT_LINKED' && !telegramOffered.current);
      if (state) telegramOffered.current = true;
    });
    return () => {
      active = false;
    };
  }, [accessToken, preview, telegramOffered]);

  return (
    <>
      <View style={{ gap: space[1], paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">
          {name ? t('home_greeting', { name }) : t('nav_home')}
        </Typography>
        <Typography tone="muted">{t('home_subtitle')}</Typography>
        {(telegram === 'LINKED' || telegram === 'PENDING') && (
          <View style={{ alignSelf: 'flex-start', paddingTop: space[1] }}>
            <Chip tone={telegram === 'LINKED' ? 'success' : 'warning'}>
              {t(telegram === 'LINKED' ? 'telegram_linked' : 'telegram_pending')}
            </Chip>
          </View>
        )}
      </View>
      {voting.status === 'ready' && voting.snapshot.active ? (
        <FeaturedCard
          chip={t('home_vote_chip')}
          title={localize(voting.snapshot.active.title, language)}
          description={localize(voting.snapshot.active.description, language)}
          actionLabel={t('home_vote_cta')}
          onAction={onVote}
        />
      ) : (
        <VoteUnavailable state={voting} onRetry={onRetryVoting} />
      )}
      <Typography variant="title" accessibilityRole="header">{t('home_menu_title')}</Typography>
      <ActionCard title={t('home_menu_vote')} subtitle={t('home_menu_vote_desc')} icon="ballot" tint="blue" onPress={onVotes} />
      <ActionCard title={t('home_menu_tracking')} subtitle={t('home_menu_tracking_desc')} icon="chart" tint="lilac" onPress={onTracking} />
      <ActionCard title={t('home_menu_damage')} subtitle={t('home_menu_damage_desc')} icon="wrench" tint="pink" onPress={onReport} />
      <ActionCard title={t('home_menu_informed')} subtitle={t('home_menu_informed_desc')} icon="megaphone" tint="grey" onPress={onInformed} />
      <Button title={t('nav_my_incidents')} variant="link" onPress={onMyIncidents} />
      {sheetOpen && (
        <TelegramSheet accessToken={accessToken} onClose={() => setSheetOpen(false)} onLinked={() => setTelegram('PENDING')} />
      )}
    </>
  );
}
