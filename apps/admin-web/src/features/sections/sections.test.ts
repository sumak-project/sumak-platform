import { describe, expect, it } from 'vitest';
import type { AdminIdentity } from '../../session';
import { visibleSections } from './sections';

const identity = (roles: string[], actions: string[] = []): AdminIdentity => ({
  accountRef: 'acc-1',
  roles: roles.map((role) => ({ role, scope: 'GLOBAL' })),
  effectiveActions: actions,
  scopes: [],
  version: 1,
});
const ids = (i: AdminIdentity) => visibleSections(i).map((s) => s.id);

describe('visibleSections', () => {
  it('super admin with every action sees all sections', () => {
    expect(ids(identity(['SUPER_ADMINISTRATOR'], ['identity.users.read']))).toEqual(['home', 'users', 'works', 'budget', 'voting', 'news', 'incidents', 'communication']);
  });

  it('super admin without the users action does not see users (actions are authoritative)', () => {
    expect(ids(identity(['SUPER_ADMINISTRATOR']))).toEqual(['home', 'works', 'budget', 'voting', 'news', 'incidents', 'communication']);
  });

  it('a user with only identity.users.read sees home and users', () => {
    expect(ids(identity([], ['identity.users.read']))).toEqual(['home', 'users']);
  });

  it('a user with no roles and no actions sees only home', () => {
    expect(ids(identity([]))).toEqual(['home']);
  });

  it('WORKS role sees works but not other role sections', () => {
    expect(ids(identity(['WORKS_AND_FINANCE_ADMINISTRATOR']))).toEqual(['home', 'works', 'budget']);
  });

  it('the participation role sees voting', () => {
    expect(ids(identity(['SOCIAL_COMMUNICATION_AND_CITIZEN_PARTICIPATION']))).toEqual(['home', 'voting', 'news', 'communication']);
  });

  it('an unrelated action does not unlock the users section', () => {
    expect(ids(identity([], ['identity.users.write']))).toEqual(['home']);
  });
});
