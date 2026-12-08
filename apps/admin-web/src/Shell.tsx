import { useState } from 'react';
import type { Translator } from './App';
import { IdentityScreen } from './IdentityScreen';
import type { TranslationKey } from './i18n';
import type { AdminIdentity } from './session';
import { PushControl } from './PushControl';
import type { FirebaseWebConfig } from './runtimeConfig';
import { UsersScreen } from './UsersScreen';

interface ShellProps {
  t: Translator;
  username: string;
  identity: AdminIdentity;
  accessToken: string;
  firebase: FirebaseWebConfig | null;
  onLogout: () => void;
}

interface Section {
  id: string;
  label: TranslationKey;
  /** Roles that see the section; SUPER_ADMINISTRATOR sees every section. */
  roles?: string[];
  action?: string;
  built: boolean;
}

const SECTIONS: Section[] = [
  { id: 'home', label: 'nav_home', built: true },
  { id: 'users', label: 'nav_users', action: 'identity.users.read', built: true },
  { id: 'works', label: 'nav_works', roles: ['WORKS_AND_FINANCE_ADMINISTRATOR'], built: false },
  { id: 'incidents', label: 'nav_incidents', roles: ['INCIDENTS_AND_COMPLAINTS_OPERATOR'], built: false },
  {
    id: 'communication',
    label: 'nav_communication',
    roles: ['SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION'],
    built: false,
  },
];

export function visibleSections(identity: AdminIdentity): Section[] {
  const roles = identity.roles.map((r) => r.role);
  const superAdmin = roles.includes('SUPER_ADMINISTRATOR');
  return SECTIONS.filter((section) => {
    if (section.action) return identity.effectiveActions.includes(section.action);
    if (section.roles) return superAdmin || section.roles.some((role) => roles.includes(role));
    return true;
  });
}

export function Shell({ t, username, identity, accessToken, firebase, onLogout }: ShellProps) {
  const sections = visibleSections(identity);
  const [current, setCurrent] = useState('home');
  const active = sections.find((s) => s.id === current) ?? sections[0];

  return (
    <>
      <nav className="nav" aria-label={t('nav_label')}>
        {sections.map((section) => (
          <button
            key={section.id}
            type="button"
            className={section.id === active.id ? 'nav-item nav-active' : 'nav-item'}
            aria-current={section.id === active.id ? 'page' : undefined}
            onClick={() => setCurrent(section.id)}
          >
            {t(section.label)}
          </button>
        ))}
      </nav>
      <PushControl t={t} firebase={firebase} accessToken={accessToken} />
      {active.id === 'home' && (
        <IdentityScreen t={t} username={username} identity={identity} accessToken={accessToken} onLogout={onLogout} />
      )}
      {active.id === 'users' && <UsersScreen t={t} accessToken={accessToken} />}
      {!active.built && (
        <section className="card" role="status">
          <h1>{t(active.label)}</h1>
          <p className="subtitle">{t('under_construction')}</p>
        </section>
      )}
    </>
  );
}
