// Published news of the BFF (contracts/graphql/engagement-v1.graphqls): PUBLISHED articles, newest first, written by administrators.
import { execute, type Connection } from './incidents';

export interface RawLocalized {
  es: string;
  ki: string | null;
}

export type RawBlockKind = 'PARAGRAPH' | 'QUOTE' | 'HEADING' | 'BULLET';

export interface RawNewsArticle {
  newsId: string;
  publishedAt: string | null;
  content: {
    tag: RawLocalized;
    icon: string;
    title: RawLocalized;
    excerpt: RawLocalized;
    author: RawLocalized;
    blocks: { kind: RawBlockKind; text: RawLocalized }[];
  };
}

export interface RawNewsPage {
  items: RawNewsArticle[];
  /** Empty on the last page. */
  nextPageToken: string | null;
}

const TEXT = '{ es ki }';
const QUERY = `query($pageToken: String) { news(pageSize: 20, pageToken: $pageToken) {
  items { newsId publishedAt content { tag ${TEXT} icon title ${TEXT} excerpt ${TEXT} author ${TEXT} blocks { kind text ${TEXT} } } }
  nextPageToken
} }`;

export function fetchNewsPage(connection: Connection, pageToken: string | null): Promise<RawNewsPage> {
  return execute(connection, 'news', 'news', QUERY, { pageToken });
}
