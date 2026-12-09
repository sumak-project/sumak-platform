import React, { useEffect, useState } from 'react';
import { View } from 'react-native';
import { API_BASE_URL } from '../../api/config';
import { fetchTelegramState, type AdminIdentity, type TelegramState } from '../../api/session';
import { Chip } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { DescriptionList } from '../../components/molecules/DescriptionList';
import { useI18n } from '../../i18n/I18nContext';
import { space } from '../../theme/tokens';
import { TelegramSheet } from '../telegram/TelegramSheet';

export function HomeScreen({ username, identity, accessToken }: { username: string; identity: AdminIdentity; accessToken: string }) {
  const { t, code } = useI18n();
  const [telegram, setTelegram] = useState<TelegramState | null>(null);
  const [sheetOpen, setSheetOpen] = useState(false);

  useEffect(() => {
    let active = true;
    // Failure or no notification backend yields null: nothing is shown.
    void fetchTelegramState(API_BASE_URL, accessToken).then((state) => {
      if (!active) return;
      setTelegram(state);
      setSheetOpen(state === 'NOT_LINKED');
    });
    return () => {
      active = false;
    };
  }, [accessToken]);

  const none = [{ text: t('identity_none') }];
  const list = (values: { text: string; code?: boolean }[]) => (values.length ? values : none);

  return (
    <>
      <View style={{ gap: space[2] }}>
        <Typography variant="title">{t('home_welcome', { name: username })}</Typography>
        <Typography tone="muted">{t('home_subtitle')}</Typography>
        {(telegram === 'LINKED' || telegram === 'PENDING') && (
          <Chip tone={telegram === 'LINKED' ? 'success' : 'warning'}>
            {t(telegram === 'LINKED' ? 'telegram_linked' : 'telegram_pending')}
          </Chip>
        )}
      </View>
      <Card title={t('identity_title')}>
        <DescriptionList
          items={[
            { label: t('identity_account'), values: [{ text: identity.accountRef, code: true }] },
            { label: t('identity_roles'), values: list(identity.roles.map((r) => ({ text: `${code('role', r.role)} (${code('scope', r.scope)})` }))) },
            { label: t('identity_scopes'), values: list(identity.scopes.map((s) => ({ text: code('scope', s) }))) },
            { label: t('identity_actions'), values: list(identity.effectiveActions.map((a) => ({ text: code('action', a) }))) },
            { label: t('identity_version'), values: [{ text: String(identity.version), code: true }] },
          ]}
        />
      </Card>
      {sheetOpen && (
        <TelegramSheet accessToken={accessToken} onClose={() => setSheetOpen(false)} onLinked={() => setTelegram('PENDING')} />
      )}
    </>
  );
}
