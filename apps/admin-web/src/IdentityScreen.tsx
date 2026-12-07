import type { Translator } from './App';
import { useCallback, useEffect, useState } from 'react';
import { TelegramDialog } from './TelegramDialog';
import { fetchTelegramState, type AdminIdentity, type TelegramState } from './session';

interface IdentityScreenProps {
  t: Translator;
  username: string;
  identity: AdminIdentity;
  accessToken: string;
  onLogout: () => void;
}

export function IdentityScreen({ t, username, identity, accessToken, onLogout }: IdentityScreenProps) {
  const [telegram, setTelegram] = useState<TelegramState | null>(null);
  const [dialogOpen, setDialogOpen] = useState(false);
  const closeDialog = useCallback(() => setDialogOpen(false), []);

  useEffect(() => {
    let active = true;
    // Failure or no notification backend yields null: nothing is shown.
    void fetchTelegramState(accessToken).then((state) => {
      if (!active) return;
      setTelegram(state);
      setDialogOpen(state === 'NOT_LINKED');
    });
    return () => {
      active = false;
    };
  }, [accessToken]);

  const sections = [
    { label: t('identity_account'), values: [identity.accountRef] },
    { label: t('identity_roles'), values: identity.roles.map((r) => `${r.role} (${r.scope})`) },
    { label: t('identity_scopes'), values: identity.scopes },
    { label: t('identity_actions'), values: identity.effectiveActions },
    { label: t('identity_version'), values: [String(identity.version)] },
  ];

  return (
    <>
      <h1>{t('identity_title')}</h1>
      <p className="username">{username}</p>
      {(telegram === 'LINKED' || telegram === 'PENDING') && (
        <p className={`chip chip-${telegram.toLowerCase()}`} role="status">
          {t(telegram === 'LINKED' ? 'telegram_linked' : 'telegram_pending')}
        </p>
      )}
      {dialogOpen && (
        <TelegramDialog
          t={t}
          accessToken={accessToken}
          onClose={closeDialog}
          onLinked={() => setTelegram('PENDING')}
        />
      )}

      <section className="card">
        <dl>
          {sections.map(({ label, values }) => (
            <div key={label}>
              <dt>{label}</dt>
              {(values.length ? values : [t('identity_none')]).map((value) => (
                <dd key={value}>{value}</dd>
              ))}
            </div>
          ))}
        </dl>
        <button type="button" className="primary" onClick={onLogout}>
          {t('logout')}
        </button>
      </section>
    </>
  );
}
