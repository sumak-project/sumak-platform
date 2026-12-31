import type { IconName } from '../atoms/Icon';
import type { TranslationKey } from '../../i18n/translate';

export type NavTab = 'news' | 'home' | 'profile';

/** Left to right as in the reference design. */
export const NAV_TABS: ReadonlyArray<{ tab: NavTab; icon: IconName; label: TranslationKey }> = [
  { tab: 'news', icon: 'news', label: 'nav_news' },
  { tab: 'home', icon: 'home', label: 'nav_home' },
  { tab: 'profile', icon: 'person', label: 'nav_profile' },
];
