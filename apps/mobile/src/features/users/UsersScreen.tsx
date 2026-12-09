import React, { useEffect, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { API_BASE_URL } from '../../api/config';
import { fetchUsers, type UserSummary } from '../../api/session';
import { Chip, type Tone } from '../../components/atoms/Chip';
import { Typography } from '../../components/atoms/Typography';
import { Card } from '../../components/molecules/Card';
import { Notice } from '../../components/molecules/Notice';
import { SegmentedControl } from '../../components/molecules/SegmentedControl';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { space } from '../../theme/tokens';

const STATUSES = ['', 'PRE_REGISTERED', 'ACTIVE', 'SUSPENDED'] as const;
const STATUS_TONE: Record<string, Tone> = { ACTIVE: 'success', PRE_REGISTERED: 'warning', SUSPENDED: 'danger' };

export function UsersScreen({ accessToken }: { accessToken: string }) {
  const { t, code } = useI18n();
  const { colors } = useTheme();
  const [status, setStatus] = useState<(typeof STATUSES)[number]>('');
  const [users, setUsers] = useState<UserSummary[] | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let active = true;
    setUsers(null);
    setFailed(false);
    fetchUsers(API_BASE_URL, accessToken, status || null)
      .then((result) => active && setUsers(result))
      .catch(() => active && setFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken, status]);

  return (
    <>
      <SegmentedControl
        label={t('users_status')}
        value={status}
        onChange={setStatus}
        options={STATUSES.map((value) => ({ value, label: value ? code('status', value) : t('users_all') }))}
      />
      {failed && <Notice tone="danger">{t('users_error')}</Notice>}
      {!users && !failed && <ActivityIndicator color={colors.primary} accessibilityLabel={t('loading')} />}
      {users && users.length === 0 && <Notice>{t('users_empty')}</Notice>}
      {users && users.length > 0 && (
        <Card title={t('users_count', { count: users.length })}>
          {users.map((user, index) => (
            <View
              key={user.accountRef}
              style={{ gap: space[1], paddingTop: index ? space[3] : 0, borderTopWidth: index ? 1 : 0, borderTopColor: colors.border }}
            >
              <Typography code selectable>{user.accountRef.slice(0, 8)}</Typography>
              <Chip tone={STATUS_TONE[user.status] ?? 'neutral'}>{code('status', user.status)}</Chip>
              <Typography variant="caption" tone="muted">
                {user.roles.map((r) => code('role', r.role)).join(', ') || t('identity_none')}
              </Typography>
            </View>
          ))}
        </Card>
      )}
    </>
  );
}
