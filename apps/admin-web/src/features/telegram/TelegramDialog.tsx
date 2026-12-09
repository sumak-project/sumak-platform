import { useState } from 'react';
import { useT } from '../../i18n/I18nContext';
import { createTelegramLink, firstNameFromToken } from '../../session';
import { Button } from '../../ui/atoms/Button';
import { Dialog } from '../../ui/molecules/Dialog';
import { Notice } from '../../ui/molecules/Notice';
import styles from './TelegramDialog.module.css';

interface TelegramDialogProps {
  accessToken: string;
  onClose: () => void;
  /** The link exists: the state is now PENDING and the window is not shown again. */
  onLinked: () => void;
}

export function TelegramDialog({ accessToken, onClose, onLinked }: TelegramDialogProps) {
  const t = useT();
  const [busy, setBusy] = useState(false);
  const [opened, setOpened] = useState(false);
  const [failed, setFailed] = useState(false);
  const name = firstNameFromToken(accessToken);

  const connect = async () => {
    setBusy(true);
    setFailed(false);
    try {
      const { deepLink } = await createTelegramLink(accessToken);
      // Only open Telegram links.
      if (/^(https:\/\/t\.me\/|tg:\/\/)/.test(deepLink)) {
        window.open(deepLink, '_blank', 'noopener,noreferrer');
      }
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
    <Dialog titleId="telegram-title" bodyId="telegram-body" onDismiss={opened ? undefined : onClose}>
      <h2 id="telegram-title" className={styles.title}>{t('telegram_title')}</h2>
      <p id="telegram-body">
        {greeting} {t('telegram_body')}
      </p>
      {opened && <Notice tone="success">{t('telegram_opened')}</Notice>}
      {failed && <Notice tone="danger" alert>{t('telegram_error')}</Notice>}
      <div className={styles.actions}>
        {opened ? (
          <Button autoFocus block onClick={onClose}>{t('ok')}</Button>
        ) : (
          <>
            <Button autoFocus block icon="send" disabled={busy} onClick={connect}>{t('telegram_connect')}</Button>
            <Button variant="ghost" block onClick={onClose}>{t('telegram_later')}</Button>
          </>
        )}
      </div>
    </Dialog>
  );
}
