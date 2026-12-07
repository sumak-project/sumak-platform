import { useEffect, useState } from 'react';
import type { Translator } from './App';
import { fetchUsers, type UserSummary } from './session';

const STATUSES = ['', 'PRE_REGISTERED', 'ACTIVE', 'SUSPENDED'] as const;

export function UsersScreen({ t, accessToken }: { t: Translator; accessToken: string }) {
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

  return (
    <section className="card">
      <h1>{t('nav_users')}</h1>
      <label htmlFor="status">{t('users_status')}</label>
      <select id="status" value={status} onChange={(e) => setStatus(e.target.value)}>
        {STATUSES.map((value) => (
          <option key={value} value={value}>
            {value || t('users_all')}
          </option>
        ))}
      </select>
      {failed && (
        <p className="error" role="alert">
          {t('users_error')}
        </p>
      )}
      {users && users.length === 0 && <p className="subtitle">{t('users_empty')}</p>}
      {users && users.length > 0 && (
        <table className="users">
          <thead>
            <tr>
              <th>{t('identity_account')}</th>
              <th>{t('users_status')}</th>
              <th>{t('identity_roles')}</th>
            </tr>
          </thead>
          <tbody>
            {users.map((user) => (
              <tr key={user.accountRef}>
                <td>{user.accountRef.slice(0, 8)}</td>
                <td>{user.status}</td>
                <td>{user.roles.map((r) => r.role).join(', ') || t('identity_none')}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
