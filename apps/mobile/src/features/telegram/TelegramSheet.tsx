import * as Crypto from 'expo-crypto';
import React, { useState } from 'react';
import { Linking } from 'react-native';
import { API_BASE_URL } from '../../api/config';
import { createTelegramLink, firstNameFromToken } from '../../api/session';
import { Button } from '../../components/atoms/Button';
import { Typography } from '../../components/atoms/Typography';
import { Notice } from '../../components/molecules/Notice';
import { Sheet } from '../../components/molecules/Sheet';
import { useI18n } from '../../i18n/I18nContext';
import { isTelegramLink } from './telegramLink';

interface TelegramSheetProps {
  accessToken: string;
  onClose: () => void;
  /** The link exists: the state is now PENDING and the sheet is not offered again. */
  onLinked: () => void;
}

export function TelegramSheet({ accessToken, onClose, onLinked }: TelegramSheetProps) {
  const { t } = useI18n();
  const [busy, setBusy] = useState(false);
  const [opened, setOpened] = useState(false);
  const [failed, setFailed] = useState(false);
  const name = firstNameFromToken(accessToken);

  const connect = async () => {
    setBusy(true);
    setFailed(false);
    try {
      const { deepLink } = await createTelegramLink(API_BASE_URL, accessToken, Crypto.randomUUID());
      if (isTelegramLink(deepLink)) await Linking.openURL(deepLink);
      setOpened(true);
      onLinked();
    } catch {
      setFailed(true);
    } finally {
      setBusy(false);
    }
  };

  const greeting = name ? t('telegram_greeting_named', { name }) : t('telegram_greeting');
  return (
    <Sheet onDismiss={opened ? undefined : onClose}>
      <Typography variant="title">{t('telegram_title')}</Typography>
      <Typography>{`${greeting} ${t('telegram_body')}`}</Typography>
      {opened && <Notice tone="success">{t('telegram_opened')}</Notice>}
      {failed && <Notice tone="danger">{t('telegram_error')}</Notice>}
      {opened ? (
        <Button title={t('ok')} onPress={onClose} />
      ) : (
        <>
          <Button title={t('telegram_connect')} icon="send" loading={busy} onPress={connect} />
          <Button title={t('telegram_later')} variant="ghost" onPress={onClose} />
        </>
      )}
    </Sheet>
  );
}
