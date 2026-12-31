import { describe, expect, it } from 'vitest';
import { es } from '../i18n/es';
import { backFrom, isMainRoute, routeForTab, showsNav, titleKey, type Route } from './routes';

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

  it('walks back through the vote flow (SCRUM-430)', () => {
    expect(backFrom({ name: 'program', programId: 'roads' })).toEqual({ name: 'vote', from: 'home' });
    expect(backFrom({ name: 'confirm' })).toEqual({ name: 'vote', from: 'home' });
    expect(backFrom({ name: 'vote', from: 'votes' })).toEqual({ name: 'votes' });
    expect(backFrom({ name: 'vote', from: 'home' })).toEqual({ name: 'home' });
    expect(backFrom({ name: 'votes' })).toEqual({ name: 'home' });
    expect(backFrom({ name: 'underConstruction' })).toEqual({ name: 'home' });
  });

  it('keeps the vote flow screens off the bottom navigation', () => {
    for (const name of ['votes', 'confirm', 'underConstruction'] as const) expect(isMainRoute({ name })).toBe(false);
    expect(isMainRoute({ name: 'vote', from: 'home' })).toBe(false);
    expect(isMainRoute({ name: 'program', programId: 'roads' })).toBe(false);
  });

  it('opens a news article from the list and returns to it (SCRUM-431)', () => {
    expect(backFrom({ name: 'newsDetail', articleId: 'water' })).toEqual({ name: 'news' });
    expect(isMainRoute({ name: 'newsDetail', articleId: 'water' })).toBe(false);
  });

  it('maps each tab to its route', () => {
    expect(routeForTab('news')).toEqual({ name: 'news' });
    expect(routeForTab('home')).toEqual({ name: 'home' });
    expect(routeForTab('profile')).toEqual({ name: 'profile' });
  });

  it('has a translated title for every route', () => {
    const routes: Route[] = [
      { name: 'home' }, { name: 'news' }, { name: 'profile' }, { name: 'newsDetail', articleId: 'water' }, { name: 'report' }, { name: 'list' },
      { name: 'detail', incidentId: 'x', from: 'home' },
      { name: 'votes' }, { name: 'vote', from: 'home' }, { name: 'program', programId: 'roads' }, { name: 'confirm' }, { name: 'underConstruction' },
    ];
    for (const route of routes) expect(es[titleKey(route)]).toBeTruthy();
  });

  it('walks the project tracking flow back (SCRUM-433)', () => {
    expect(backFrom({ name: 'tracking' })).toEqual({ name: 'home' });
    expect(backFrom({ name: 'trackingCategory', categoryId: 'roads', year: 2026 })).toEqual({ name: 'tracking' });
    expect(backFrom({ name: 'carryover' })).toEqual({ name: 'tracking' });
    expect(backFrom({ name: 'project', projectId: 'sucre', categoryId: 'roads', year: 2026 })).toEqual({ name: 'trackingCategory', categoryId: 'roads', year: 2026 });
    expect(backFrom({ name: 'project', projectId: 'labs' })).toEqual({ name: 'carryover' });
    expect(backFrom({ name: 'assemblies' })).toEqual({ name: 'informed' });
  });

  it('shows the bottom bar on tracking and assemblies but not on project screens', () => {
    expect(showsNav({ name: 'tracking' })).toBe(true);
    expect(showsNav({ name: 'assemblies' })).toBe(true);
    expect(showsNav({ name: 'project', projectId: 'sucre' })).toBe(false);
    expect(isMainRoute({ name: 'tracking' })).toBe(false);
  });

  it('has a translated title for the tracking routes', () => {
    for (const route of [{ name: 'tracking' }, { name: 'trackingCategory', categoryId: 'roads', year: 2026 }, { name: 'carryover' }, { name: 'project', projectId: 'sucre' }, { name: 'assemblies' }] as Route[])
      expect(es[titleKey(route)]).toBeTruthy();
  });
});
