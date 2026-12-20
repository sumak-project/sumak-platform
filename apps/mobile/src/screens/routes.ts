import type { TranslationKey } from '../i18n/translate';

export type Route =
  | { name: 'home' }
  | { name: 'report' }
  | { name: 'list' }
  | { name: 'detail'; incidentId: string; from: 'home' | 'list' };

export const backFrom = (route: Route): Route =>
  route.name === 'detail' && route.from === 'list' ? { name: 'list' } : { name: 'home' };

const TITLES: Record<Route['name'], TranslationKey> = {
  home: 'nav_home',
  report: 'nav_report',
  list: 'nav_my_incidents',
  detail: 'nav_incident',
};

export const titleKey = (route: Route): TranslationKey => TITLES[route.name];
