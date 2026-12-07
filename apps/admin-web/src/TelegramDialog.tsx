import { useEffect, useRef, useState } from 'react';
import type { Translator } from './App';
import { createTelegramLink, firstNameFromToken } from './session';

interface TelegramDialogProps {
  t: Translator;
  accessToken: string;
  onClose: () => void;
  /** The link exists: the state is now PENDING and the window is not shown again. */
  onLinked: () => void;
}

export function TelegramDialog({ t, accessToken, onClose, onLinked }: TelegramDialogProps) {
  const primary = useRef<HTMLButtonElement>(null);
  const [busy, setBusy] = useState(false);
  const [opened, setOpened] = useState(false);
  const [failed, setFailed] = useState(false);
  const name = firstNameFromToken(accessToken);

  useEffect(() => {
    primary.current?.focus();
    const onKey = (event: KeyboardEvent) => event.key === 'Escape' && onClose();
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [onClose]);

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

  const greeting = name ? t('telegram_greeting_named').replace('{name}', name) : t('telegram_greeting');

  return (
    <div className="backdrop" onClick={opened ? undefined : onClose}>
      <div
        className="dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="telegram-title"
        aria-describedby="telegram-body"
        onClick={(e) => e.stopPropagation()}
      >
        <h2 id="telegram-title">{t('telegram_title')}</h2>
        <p id="telegram-body">
          {greeting} {t('telegram_body')}
        </p>
        {opened && <p role="status">{t('telegram_opened')}</p>}
        {failed && (
          <p className="error" role="alert">
            {t('telegram_error')}
          </p>
        )}
        {opened ? (
          <button type="button" className="primary" ref={primary} onClick={onClose}>
            OK
          </button>
        ) : (
          <>
            <button type="button" className="primary" ref={primary} disabled={busy} onClick={connect}>
              {t('telegram_connect')}
            </button>
            <button type="button" className="secondary" onClick={onClose}>
              {t('telegram_later')}
            </button>
          </>
        )}
      </div>
    </div>
  );
}
