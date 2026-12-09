import { describe, expect, it } from 'vitest';
import { visibleSections } from './sections';

const ids = (roles: string[], actions: string[]) =>
  visibleSections({ roles: roles.map((role) => ({ role, scope: 'GLOBAL' })), effectiveActions: actions }).map((s) => s.id);

describe('visibleSections', () => {
  it('shows only home without roles or actions', () => {
    expect(ids([], [])).toEqual(['home']);
  });

  it('shows users only with identity.users.read', () => {
    expect(ids([], ['identity.users.read'])).toEqual(['home', 'users']);
  });

  it('shows a role section to its role', () => {
    expect(ids(['WORKS_AND_FINANCE_ADMINISTRATOR'], [])).toEqual(['home', 'works']);
  });

  it('shows every section to the super administrator', () => {
    expect(ids(['SUPER_ADMINISTRATOR'], ['identity.users.read'])).toHaveLength(5);
  });
});
