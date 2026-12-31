import type { TranslationKey } from '../../i18n/translate';

export interface MockNews {
  id: string;
  tag: TranslationKey;
  title: TranslationKey;
  excerpt: TranslationKey;
  time: TranslationKey;
}

/** Mock content from the reference design until the news service exists. */
export const MOCK_NEWS: ReadonlyArray<MockNews> = [
  { id: 'water', tag: 'news_tag_works', title: 'news_1_title', excerpt: 'news_1_excerpt', time: 'news_1_time' },
  { id: 'fair', tag: 'news_tag_agriculture', title: 'news_2_title', excerpt: 'news_2_excerpt', time: 'news_2_time' },
  { id: 'vaccine', tag: 'news_tag_health', title: 'news_3_title', excerpt: 'news_3_excerpt', time: 'news_3_time' },
];
