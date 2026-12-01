import type { Translator } from './App';
import type { AdminIdentity } from './session';

interface IdentityScreenProps {
  t: Translator;
  username: string;
  identity: AdminIdentity;
  onLogout: () => void;
}

export function IdentityScreen({ t, username, identity, onLogout }: IdentityScreenProps) {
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
