import { log } from '../../api/log';
import type { IconName } from '../../components/atoms/Icon';
import type { TranslationKey } from '../../i18n/translate';

export type NewsBlockKind = 'paragraph' | 'quote' | 'heading' | 'bullet';

export interface NewsBlock {
  readonly kind: NewsBlockKind;
  readonly text: TranslationKey;
}

export interface NewsArticle {
  readonly id: string;
  readonly tag: TranslationKey;
  readonly tagIcon: IconName;
  readonly title: TranslationKey;
  readonly excerpt: TranslationKey;
  readonly time: TranslationKey;
  readonly author: TranslationKey;
  readonly blocks: ReadonlyArray<NewsBlock>;
}

/**
 * Port for the community news. Only the in-memory mock below exists until the news service does; a real
 * adapter replaces it without touching the screens. Synthetic content, no network call.
 */
export interface NewsRepository {
  /** Newest first; the first article is the featured one. */
  list(): ReadonlyArray<NewsArticle>;
  get(id: string): NewsArticle | undefined;
}

const paragraph = (text: TranslationKey): NewsBlock => ({ kind: 'paragraph', text });

const ARTICLES: ReadonlyArray<NewsArticle> = [
  {
    id: 'water', tag: 'news_tag_works', tagIcon: 'drop', title: 'news_1_title', excerpt: 'news_1_excerpt', time: 'news_1_time', author: 'news_author',
    blocks: [
      paragraph('news_1_p1'),
      { kind: 'quote', text: 'news_1_quote' },
      { kind: 'heading', text: 'news_1_details' },
      { kind: 'bullet', text: 'news_1_b1' },
      { kind: 'bullet', text: 'news_1_b2' },
      { kind: 'bullet', text: 'news_1_b3' },
      paragraph('news_1_p2'),
    ],
  },
  { id: 'fair', tag: 'news_tag_agriculture', tagIcon: 'leaf', title: 'news_2_title', excerpt: 'news_2_excerpt', time: 'news_2_time', author: 'news_author', blocks: [paragraph('news_2_p1')] },
  { id: 'vaccine', tag: 'news_tag_health', tagIcon: 'pulse', title: 'news_3_title', excerpt: 'news_3_excerpt', time: 'news_3_time', author: 'news_author', blocks: [paragraph('news_3_p1')] },
  { id: 'education', tag: 'news_tag_education', tagIcon: 'book', title: 'news_4_title', excerpt: 'news_4_excerpt', time: 'news_4_time', author: 'news_author', blocks: [paragraph('news_4_p1')] },
  { id: 'workshops', tag: 'news_tag_development', tagIcon: 'basket', title: 'news_5_title', excerpt: 'news_5_excerpt', time: 'news_5_time', author: 'news_author', blocks: [paragraph('news_5_p1')] },
];

/** Mock adapter: synthetic articles kept in memory. */
export function createInMemoryNewsRepository(): NewsRepository {
  return {
    list: () => ARTICLES,
    get(id) {
      const article = ARTICLES.find((item) => item.id === id);
      if (!article) log('WARN', { operation: 'news_get', error_code: 'not_found', message: 'Mock news article not found' });
      return article;
    },
  };
}
