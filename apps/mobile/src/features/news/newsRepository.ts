import { fetchNewsPage, type RawBlockKind, type RawNewsArticle, type RawNewsPage } from '../../api/news';
import type { Connection } from '../../api/incidents';
import type { IconName } from '../../components/atoms/Icon';
import { localize, type Localized } from '../voting/votingRepository';

export { localize, type Localized };

export type NewsBlockKind = 'paragraph' | 'quote' | 'heading' | 'bullet';

export interface NewsBlock {
  readonly kind: NewsBlockKind;
  readonly text: Localized;
}

export interface NewsArticle {
  readonly id: string;
  readonly tag: Localized;
  readonly tagIcon: IconName;
  readonly title: Localized;
  readonly excerpt: Localized;
  readonly author: Localized;
  /** ISO instant of the publication; null when the service did not give one. */
  readonly publishedAt: string | null;
  readonly blocks: ReadonlyArray<NewsBlock>;
}

/** Port for the community news. The GraphQL adapter below implements it; the screens do not know the transport. */
export interface NewsRepository {
  /** Newest first; the first article is the featured one. Rejects with the API failure so screens can show an error state. */
  load(): Promise<ReadonlyArray<NewsArticle>>;
}

/** Icons the administrators can pick in the admin web; anything else falls back to the news icon. */
const ICONS: ReadonlyArray<IconName> = ['drop', 'leaf', 'pulse', 'book', 'basket', 'car', 'shield', 'megaphone', 'chart', 'calendar', 'people', 'news'];

const KINDS: Record<RawBlockKind, NewsBlockKind> = { PARAGRAPH: 'paragraph', QUOTE: 'quote', HEADING: 'heading', BULLET: 'bullet' };

/** Safety net so a malformed feed cannot loop forever; 5 pages of 20 is far above the expected volume. */
const MAX_PAGES = 5;

export function toArticle(raw: RawNewsArticle): NewsArticle {
  const { content } = raw;
  const icon = content.icon as IconName;
  return {
    id: raw.newsId,
    tag: content.tag,
    tagIcon: ICONS.includes(icon) ? icon : 'news',
    title: content.title,
    excerpt: content.excerpt,
    author: content.author,
    publishedAt: raw.publishedAt,
    blocks: content.blocks.map((block) => ({ kind: KINDS[block.kind] ?? 'paragraph', text: block.text })),
  };
}

const two = (value: number) => String(value).padStart(2, '0');

/** dd/mm/yyyy of the UTC day; no Intl dependency so it behaves the same on every device. */
export function formatPublished(iso: string | null): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  return `${two(date.getUTCDate())}/${two(date.getUTCMonth() + 1)}/${date.getUTCFullYear()}`;
}

export function createGraphqlNewsRepository(
  connection: Connection,
  fetchPage: (connection: Connection, pageToken: string | null) => Promise<RawNewsPage> = fetchNewsPage,
): NewsRepository {
  return {
    async load() {
      const articles: NewsArticle[] = [];
      let token: string | null = null;
      for (let page = 0; page < MAX_PAGES; page += 1) {
        const result: RawNewsPage = await fetchPage(connection, token);
        articles.push(...result.items.map(toArticle));
        if (!result.nextPageToken) break;
        token = result.nextPageToken;
      }
      return articles;
    },
  };
}
