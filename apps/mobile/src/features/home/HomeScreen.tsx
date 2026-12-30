import React, { useEffect, useState } from 'react';
import { getBaseUrl } from '../../api/baseUrl';
import { fetchTelegramState, firstNameFromToken, type TelegramState } from '../../api/session';
import { View } from 'react-native';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { ActionCard } from '../../components/molecules/ActionCard';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { TelegramSheet } from '../telegram/TelegramSheet';

interface HomeScreenProps {
  accessToken: string;
  onReport: () => void;
  onMyIncidents: () => void;
  /** Held by the session: Telegram is offered once, not on every return to Home. */
  telegramOffered: React.MutableRefObject<boolean>;
}

export function HomeScreen({ accessToken, onReport, onMyIncidents, telegramOffered }: HomeScreenProps) {
  const { t } = useI18n();
  const name = firstNameFromToken(accessToken);
  const [telegram, setTelegram] = useState<TelegramState | null>(null);
  const [sheetOpen, setSheetOpen] = useState(false);

  useEffect(() => {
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
  }, [accessToken, telegramOffered]);

  return (
    <>
      <View style={{ gap: space[1], paddingVertical: space[2] }}>
        <Typography variant="title" tone="primary" accessibilityRole="header">
          {name && !/\d/.test(name) ? t('home_welcome', { name }) : t('nav_home')}
        </Typography>
        <Typography tone="muted">{t('login_subtitle')}</Typography>
        {(telegram === 'LINKED' || telegram === 'PENDING') && (
          <View style={{ alignSelf: 'flex-start', paddingTop: space[1] }}>
            <Chip tone={telegram === 'LINKED' ? 'success' : 'warning'}>
              {t(telegram === 'LINKED' ? 'telegram_linked' : 'telegram_pending')}
            </Chip>
          </View>
        )}
      </View>
      <Typography variant="heading" accessibilityRole="header">{t('home_incidents_title')}</Typography>
      <ActionCard title={t('nav_report')} subtitle={t('home_report_desc')} icon="add" onPress={onReport} />
      <ActionCard title={t('nav_my_incidents')} subtitle={t('home_my_incidents_desc')} icon="list" onPress={onMyIncidents} />
      {sheetOpen && (
        <TelegramSheet accessToken={accessToken} onClose={() => setSheetOpen(false)} onLinked={() => setTelegram('PENDING')} />
      )}
    </>
  );
}
