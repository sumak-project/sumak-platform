import { useEffect, useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { fetchUsers, type UserSummary } from '../../session';
import { Chip, type Tone } from '../../ui/atoms/Chip';
import { Spinner } from '../../ui/atoms/Spinner';
import { Card } from '../../ui/molecules/Card';
import { Notice } from '../../ui/molecules/Notice';
import { SelectField } from '../../ui/molecules/SelectField';
import { DataTable, type Column } from '../../ui/organisms/DataTable';

const STATUSES = ['', 'PRE_REGISTERED', 'ACTIVE', 'SUSPENDED'] as const;
const STATUS_TONE: Record<string, Tone> = { ACTIVE: 'success', PRE_REGISTERED: 'warning', SUSPENDED: 'danger' };

export function UsersPage({ accessToken }: { accessToken: string }) {
  const { t, code } = useI18n();
  const [status, setStatus] = useState<string>('');
  const [users, setUsers] = useState<UserSummary[] | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let active = true;
    setUsers(null);
    setFailed(false);
    fetchUsers(accessToken, status || null)
      .then((result) => active && setUsers(result))
      .catch(() => active && setFailed(true));
    return () => {
      active = false;
    };
  }, [accessToken, status]);

  const columns: Column<UserSummary>[] = [
    { header: t('identity_account'), code: true, render: (user) => user.accountRef.slice(0, 8) },
    {
      header: t('users_status'),
      render: (user) => <Chip tone={STATUS_TONE[user.status] ?? 'neutral'}>{code('status', user.status)}</Chip>,
    },
    {
      header: t('identity_roles'),
      render: (user) => user.roles.map((r) => code('role', r.role)).join(', ') || t('identity_none'),
    },
  ];

  return (
    <Card
      title={users ? t('users_count', { count: users.length }) : undefined}
      actions={
        <SelectField
          label={t('users_status')}
          value={status}
          onChange={(event) => setStatus(event.target.value)}
          options={STATUSES.map((value) => ({ value, label: value ? code('status', value) : t('users_all') }))}
        />
      }
    >
      {failed && <Notice tone="danger" alert>{t('users_error')}</Notice>}
      {!users && !failed && <Spinner />}
      {users && users.length === 0 && <Notice>{t('users_empty')}</Notice>}
      {users && users.length > 0 && <DataTable columns={columns} rows={users} rowKey={(user) => user.accountRef} />}
    </Card>
  );
}
