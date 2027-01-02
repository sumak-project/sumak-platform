import type { TranslationKey } from '../../i18n';
import type { AdminIdentity } from '../../session';
import type { IconName } from '../../ui/atoms/Icon';

export interface Section {
  id: string;
  label: TranslationKey;
  icon: IconName;
  /** Roles that see the section; SUPER_ADMINISTRATOR sees every section. */
  roles?: string[];
  action?: string;
  built: boolean;
}

/** Add a section here (and its page in Shell.tsx); the sidebar and the title follow. */
export const SECTIONS: Section[] = [
  { id: 'home', label: 'nav_home', icon: 'home', built: true },
  { id: 'users', label: 'nav_users', icon: 'users', action: 'identity.users.read', built: true },
  { id: 'works', label: 'nav_works', icon: 'works', roles: ['WORKS_AND_FINANCE_ADMINISTRATOR'], built: true },
  {
    id: 'budget',
    label: 'nav_budget',
    icon: 'budget',
    roles: ['WORKS_AND_FINANCE_ADMINISTRATOR'],
    built: true,
  },
  {
    id: 'voting',
    label: 'nav_voting',
    icon: 'voting',
    roles: ['SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION'],
    built: true,
  },
  {
    id: 'news',
    label: 'nav_news',
    icon: 'news',
    roles: ['SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION'],
    built: true,
  },
  { id: 'incidents', label: 'nav_incidents', icon: 'incidents', roles: ['INCIDENTS_AND_COMPLAINTS_OPERATOR'], built: false },
  {
    id: 'communication',
    label: 'nav_communication',
    icon: 'communication',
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
