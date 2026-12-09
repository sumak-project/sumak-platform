import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { fetchTelegramState, type AdminIdentity, type TelegramState } from '../../session';
import { Chip } from '../../ui/atoms/Chip';
import { Card } from '../../ui/molecules/Card';
import { DescriptionList } from '../../ui/molecules/DescriptionList';
import { TelegramDialog } from '../telegram/TelegramDialog';
import styles from './HomePage.module.css';

interface HomePageProps {
  username: string;
  identity: AdminIdentity;
  accessToken: string;
  /** Push opt-in control, composed by the shell so this page does not depend on the push feature. */
  pushSlot: ReactNode;
}

export function HomePage({ username, identity, accessToken, pushSlot }: HomePageProps) {
  const { t, code } = useI18n();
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

  const none = t('identity_none');

  return (
    <>
      <header className={styles.hero}>
        <div>
          <h2 className={styles.welcome}>{t('home_welcome', { name: username })}</h2>
          <p className={styles.subtitle}>{t('home_subtitle')}</p>
        </div>
        <div className={styles.status}>
          {(telegram === 'LINKED' || telegram === 'PENDING') && (
            <Chip tone={telegram === 'LINKED' ? 'success' : 'warning'}>
              {t(telegram === 'LINKED' ? 'telegram_linked' : 'telegram_pending')}
            </Chip>
          )}
          {pushSlot}
        </div>
      </header>

      {dialogOpen && (
        <TelegramDialog accessToken={accessToken} onClose={closeDialog} onLinked={() => setTelegram('PENDING')} />
      )}

      <div className={styles.grid}>
        <Card title={t('identity_title')}>
          <DescriptionList
            items={[
              { label: t('identity_account'), values: [{ text: identity.accountRef }], code: true, empty: none },
              { label: t('identity_version'), values: [{ text: String(identity.version) }], empty: none },
              { label: t('identity_scopes'), values: identity.scopes.map((s) => ({ text: code('scope', s) })), empty: none },
            ]}
          />
        </Card>
        <Card title={t('identity_roles')}>
          <DescriptionList
            items={[
              {
                label: t('identity_roles'),
                values: identity.roles.map((r) => ({ text: code('role', r.role), hint: code('scope', r.scope) })),
                empty: none,
              },
            ]}
          />
        </Card>
        <div className={styles.wide}>
          <Card title={t('identity_actions')}>
            <DescriptionList
              items={identity.effectiveActions.map((action) => ({
                label: code('action', action),
                values: [{ text: action }],
                code: true,
                empty: none,
              }))}
            />
          </Card>
        </div>
      </div>
    </>
  );
}
