import { describe, expect, it } from 'vitest';
import { es } from '../i18n/es';
import { backFrom, isMainRoute, routeForTab, titleKey, type Route } from './routes';

describe('routes (SCRUM-429)', () => {
  it('shows the bottom navigation only on home, news and profile', () => {
    expect(isMainRoute({ name: 'home' })).toBe(true);
    expect(isMainRoute({ name: 'news' })).toBe(true);
    expect(isMainRoute({ name: 'profile' })).toBe(true);
    expect(isMainRoute({ name: 'report' })).toBe(false);
    expect(isMainRoute({ name: 'list' })).toBe(false);
    expect(isMainRoute({ name: 'detail', incidentId: 'x', from: 'home' })).toBe(false);
  });

  it('goes back to home from inner screens and to the list from a listed detail', () => {
    expect(backFrom({ name: 'report' })).toEqual({ name: 'home' });
    expect(backFrom({ name: 'detail', incidentId: 'x', from: 'list' })).toEqual({ name: 'list' });
    expect(backFrom({ name: 'detail', incidentId: 'x', from: 'home' })).toEqual({ name: 'home' });
  });

  it('maps each tab to its route', () => {
    expect(routeForTab('news')).toEqual({ name: 'news' });
    expect(routeForTab('home')).toEqual({ name: 'home' });
    expect(routeForTab('profile')).toEqual({ name: 'profile' });
  });

  it('has a translated title for every route', () => {
    const routes: Route[] = [
      { name: 'home' }, { name: 'news' }, { name: 'profile' }, { name: 'report' }, { name: 'list' },
      { name: 'detail', incidentId: 'x', from: 'home' },
    ];
    for (const route of routes) expect(es[titleKey(route)]).toBeTruthy();
  });
});
