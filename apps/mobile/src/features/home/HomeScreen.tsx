import React, { useEffect, useState } from 'react';
import { getBaseUrl } from '../../api/baseUrl';
import { fetchTelegramState, firstNameFromToken, type TelegramState } from '../../api/session';
import { Button } from '../../components/atoms/Button';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { useI18n } from '../../i18n/I18nContext';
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
      <Card>
        <Typography variant="title">{name && !/\d/.test(name) ? t('home_welcome', { name }) : t('nav_home')}</Typography>
        {(telegram === 'LINKED' || telegram === 'PENDING') && (
          <Chip tone={telegram === 'LINKED' ? 'success' : 'warning'}>
            {t(telegram === 'LINKED' ? 'telegram_linked' : 'telegram_pending')}
          </Chip>
        )}
      </Card>
      <Card title={t('home_incidents_title')}>
        <Typography>{t('home_incidents_body')}</Typography>
        <Button title={t('nav_report')} icon="add" onPress={onReport} />
        <Button title={t('nav_my_incidents')} icon="list" variant="secondary" onPress={onMyIncidents} />
      </Card>
      {sheetOpen && (
        <TelegramSheet accessToken={accessToken} onClose={() => setSheetOpen(false)} onLinked={() => setTelegram('PENDING')} />
      )}
    </>
  );
}
