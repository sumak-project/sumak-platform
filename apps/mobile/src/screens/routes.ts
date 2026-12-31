import type { TranslationKey } from '../i18n/translate';

export type Route =
  | { name: 'home' }
  | { name: 'news' }
  | { name: 'profile' }
  | { name: 'newsDetail'; articleId: string }
  | { name: 'report' }
  | { name: 'list' }
  | { name: 'detail'; incidentId: string; from: 'home' | 'list' }
  | { name: 'votes' }
  | { name: 'vote'; from: 'home' | 'votes' }
  | { name: 'program'; programId: string }
  | { name: 'confirm' }
  | { name: 'underConstruction' }
  | { name: 'informed' }
  | { name: 'surveys' }
  | { name: 'survey'; surveyId: string }
  | { name: 'surveyThanks' }
  | { name: 'tracking' }
  | { name: 'trackingCategory'; categoryId: string; year: number }
  | { name: 'carryover' }
  | { name: 'project'; projectId: string; categoryId?: string; year?: number }
  | { name: 'assemblies' };

/** Main screens show the bottom navigation; inner screens show a back button instead. */
export const MAIN_ROUTES: ReadonlyArray<Route['name']> = ['news', 'home', 'profile'];

export const isMainRoute = (route: Route): route is Extract<Route, { name: 'home' | 'news' | 'profile' }> =>
  MAIN_ROUTES.includes(route.name);

/** Mantente Informado and Encuestas show the bottom bar (no tab highlighted) and keep the back button. */
export const showsNav = (route: Route): boolean => isMainRoute(route) || route.name === 'informed' || route.name === 'surveys' || route.name === 'tracking' || route.name === 'assemblies';

export const routeForTab = (tab: 'news' | 'home' | 'profile'): Route =>
  tab === 'news' ? { name: 'news' } : tab === 'profile' ? { name: 'profile' } : { name: 'home' };

export const backFrom = (route: Route): Route => {
  switch (route.name) {
    case 'detail':
      return route.from === 'list' ? { name: 'list' } : { name: 'home' };
    case 'vote':
      return route.from === 'votes' ? { name: 'votes' } : { name: 'home' };
    case 'newsDetail':
      return { name: 'news' };
    case 'surveys':
      return { name: 'informed' };
    case 'survey':
      return { name: 'surveys' };
    case 'assemblies':
      return { name: 'informed' };
    case 'trackingCategory':
    case 'carryover':
      return { name: 'tracking' };
    case 'project':
      return route.categoryId && route.year !== undefined ? { name: 'trackingCategory', categoryId: route.categoryId, year: route.year } : { name: 'carryover' };
    case 'program':
    case 'confirm':
      return { name: 'vote', from: 'home' };
    default:
      return { name: 'home' };
  }
};

const TITLES: Record<Route['name'], TranslationKey> = {
  home: 'nav_home',
  news: 'nav_news',
  profile: 'nav_profile',
  newsDetail: 'news_detail_title',
  report: 'nav_report',
  list: 'nav_my_incidents',
  detail: 'nav_incident',
  votes: 'votes_title',
  vote: 'vote_title',
  program: 'vote_program_title',
  confirm: 'vote_confirm_title',
  underConstruction: 'under_construction_title',
  informed: 'informed_title',
  surveys: 'surveys_title',
  survey: 'survey_title',
  surveyThanks: 'vote_thanks_title',
  tracking: 'tracking_title',
  trackingCategory: 'tracking_title',
  carryover: 'carryover_title',
  project: 'tracking_detail_title',
  assemblies: 'assemblies_title',
};

export const titleKey = (route: Route): TranslationKey => TITLES[route.name];
