import React, { useEffect, useState } from 'react';
import { View } from 'react-native';
import { getBaseUrl } from '../../api/baseUrl';
import { fetchTelegramState, type TelegramState } from '../../api/session';
import { Button } from '../../components/atoms/Button';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { ActionCard } from '../../components/molecules/ActionCard';
import { FeaturedCard } from '../../components/molecules/FeaturedCard';
import { Notice } from '../../components/molecules/Notice';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { identityOf, isPreviewSession } from '../profile/identity';
import { TelegramSheet } from '../telegram/TelegramSheet';

interface HomeScreenProps {
  accessToken: string;
  onReport: () => void;
  onMyIncidents: () => void;
  /** The citizen already voted: the card button is grey and disabled. */
  voted: boolean;
  onVote: () => void;
  onVotes: () => void;
  onInformed: () => void;
  /** Held by the session: Telegram is offered once, not on every return to Home. */
  telegramOffered: React.MutableRefObject<boolean>;
}

export function HomeScreen({ accessToken, onReport, onMyIncidents, voted, onVote, onVotes, onInformed, telegramOffered }: HomeScreenProps) {
  const { t } = useI18n();
  const preview = isPreviewSession(accessToken);
  const { name } = identityOf(accessToken);
  const [telegram, setTelegram] = useState<TelegramState | null>(null);
  const [sheetOpen, setSheetOpen] = useState(false);
  const [soon, setSoon] = useState(false);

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

  const comingSoon = () => setSoon(true);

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
      <FeaturedCard
        chip={t('home_vote_chip')}
        title={t('home_vote_title')}
        description={t('home_vote_desc')}
        actionLabel={t(voted ? 'vote_already' : 'home_vote_cta')}
        onAction={onVote}
        disabled={voted}
      />
      {soon && <Notice tone="warning">{t('home_soon')}</Notice>}
      <Typography variant="title" accessibilityRole="header">{t('home_menu_title')}</Typography>
      <ActionCard title={t('home_menu_vote')} subtitle={t('home_menu_vote_desc')} icon="ballot" tint="blue" onPress={onVotes} />
      <ActionCard title={t('home_menu_tracking')} subtitle={t('home_menu_tracking_desc')} icon="chart" tint="lilac" onPress={comingSoon} />
      <ActionCard title={t('home_menu_damage')} subtitle={t('home_menu_damage_desc')} icon="wrench" tint="pink" onPress={onReport} />
      <ActionCard title={t('home_menu_informed')} subtitle={t('home_menu_informed_desc')} icon="megaphone" tint="grey" onPress={onInformed} />
      <Button title={t('nav_my_incidents')} variant="link" onPress={onMyIncidents} />
      {sheetOpen && (
        <TelegramSheet accessToken={accessToken} onClose={() => setSheetOpen(false)} onLinked={() => setTelegram('PENDING')} />
      )}
    </>
  );
}
