import { graphql } from '../../session';

export type NewsStatus = 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
export type BlockKind = 'PARAGRAPH' | 'QUOTE' | 'HEADING' | 'BULLET';

export interface LocalizedText { es: string; ki: string | null }
export interface NewsBlock { kind: BlockKind; text: LocalizedText }

export interface NewsContent {
  tag: LocalizedText;
  icon: string;
  title: LocalizedText;
  excerpt: LocalizedText;
  author: LocalizedText;
  blocks: NewsBlock[];
}

export interface NewsArticle {
  newsId: string;
  status: NewsStatus;
  content: NewsContent;
  publishedAt: string | null;
  updatedAt: string;
  rowVersion: number;
}

export interface NewsPage { items: NewsArticle[]; nextPageToken: string | null }
export interface NewsCommand { newsId: string; status: NewsStatus; rowVersion: number }

export const PAGE_SIZE = 20;

const TEXT = '{ es ki }';
const FIELDS = `newsId status publishedAt updatedAt rowVersion
  content { tag ${TEXT} icon title ${TEXT} excerpt ${TEXT} author ${TEXT} blocks { kind text ${TEXT} } }`;
const COMMAND = 'newsId status rowVersion';

/** One page of the administration list, newest first; no status means every status. */
export async function fetchNews(accessToken: string, status: NewsStatus | null, pageToken: string | null): Promise<NewsPage> {
  const data = await graphql(
    accessToken,
    `query($status: NewsStatus, $pageSize: Int!, $pageToken: String) { managedNews(status: $status, pageSize: $pageSize, pageToken: $pageToken) { items { ${FIELDS} } nextPageToken } }`,
    { status, pageSize: PAGE_SIZE, pageToken },
  );
  if (!data?.managedNews) throw new Error('no_news');
  return data.managedNews;
}

export async function fetchArticle(accessToken: string, id: string): Promise<NewsArticle> {
  const data = await graphql(accessToken, `query($id: ID!) { managedNewsArticle(id: $id) { ${FIELDS} } }`, { id });
  if (!data?.managedNewsArticle) throw new Error('no_article');
  return data.managedNewsArticle;
}

export interface LocalizedInput { es: string; ki: string | null }
export interface ContentInput {
  tag: LocalizedInput;
  icon: string;
  title: LocalizedInput;
  excerpt: LocalizedInput;
  author: LocalizedInput;
  blocks: { kind: BlockKind; text: LocalizedInput }[];
}

export async function createNews(accessToken: string, content: ContentInput): Promise<NewsCommand> {
  const data = await graphql(
    accessToken,
    `mutation($input: CreateNewsInput!) { createNews(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), content } },
  );
  return data.createNews;
}

export async function updateNews(accessToken: string, newsId: string, expectedVersion: number, content: ContentInput): Promise<NewsCommand> {
  const data = await graphql(
    accessToken,
    `mutation($input: UpdateNewsInput!) { updateNews(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), newsId, expectedVersion, content } },
  );
  return data.updateNews;
}

export async function publishNews(accessToken: string, newsId: string, expectedVersion: number): Promise<NewsCommand> {
  const data = await graphql(
    accessToken,
    `mutation($input: NewsCommandInput!) { publishNews(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), newsId, expectedVersion } },
  );
  return data.publishNews;
}

export async function archiveNews(accessToken: string, newsId: string, expectedVersion: number): Promise<NewsCommand> {
  const data = await graphql(
    accessToken,
    `mutation($input: NewsCommandInput!) { archiveNews(input: $input) { ${COMMAND} } }`,
    { input: { commandId: crypto.randomUUID(), newsId, expectedVersion } },
  );
  return data.archiveNews;
}
