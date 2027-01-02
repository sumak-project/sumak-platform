import { describe, expect, it, vi } from 'vitest';
import type { Connection } from '../../api/incidents';
import type { RawNewsArticle, RawNewsPage } from '../../api/news';
import { createGraphqlNewsRepository, formatPublished, toArticle } from './newsRepository';

const raw = (over: Partial<RawNewsArticle> = {}): RawNewsArticle => ({
  newsId: 'n1',
  publishedAt: '2026-12-31T10:00:00Z',
  content: {
    tag: { es: 'OBRAS', ki: 'RURAYKUNA' },
    icon: 'drop',
    title: { es: 'Agua potable', ki: null },
    excerpt: { es: 'Resumen', ki: null },
    author: { es: 'Comunicación', ki: null },
    blocks: [
      { kind: 'PARAGRAPH', text: { es: 'Uno', ki: null } },
      { kind: 'QUOTE', text: { es: 'Dos', ki: 'Iskay' } },
      { kind: 'HEADING', text: { es: 'Tres', ki: null } },
      { kind: 'BULLET', text: { es: 'Cuatro', ki: null } },
    ],
  },
  ...over,
});

describe('toArticle (SCRUM-441)', () => {
  it('maps the administrator content keeping the Kichwa text and the block order', () => {
    const article = toArticle(raw());
    expect(article).toMatchObject({ id: 'n1', tagIcon: 'drop', tag: { es: 'OBRAS', ki: 'RURAYKUNA' }, title: { es: 'Agua potable', ki: null } });
    expect(article.blocks.map((block) => block.kind)).toEqual(['paragraph', 'quote', 'heading', 'bullet']);
    expect(article.blocks[1]?.text).toEqual({ es: 'Dos', ki: 'Iskay' });
  });

  it('falls back to the news icon for an icon the app does not know', () => {
    expect(toArticle(raw({ content: { ...raw().content, icon: 'sparkle' } })).tagIcon).toBe('news');
  });

  it('has no publication date when none was assigned', () => {
    expect(toArticle(raw({ publishedAt: null })).publishedAt).toBeNull();
  });
});

describe('formatPublished', () => {
  it('formats the UTC day as dd/mm/yyyy and tolerates a missing date', () => {
    expect(formatPublished('2026-12-31T23:30:00Z')).toBe('31/12/2026');
    expect(formatPublished(null)).toBe('');
  });
});

describe('createGraphqlNewsRepository', () => {
  const connection = { newId: () => 'c1' } as unknown as Connection;

  it('follows the page tokens and returns every published article, newest first as served', async () => {
    const pages: RawNewsPage[] = [
      { items: [raw({ newsId: 'a' })], nextPageToken: '20' },
      { items: [raw({ newsId: 'b' })], nextPageToken: '' },
    ];
    const fetchPage = vi.fn(async (_c: Connection, token: string | null) => (token ? pages[1]! : pages[0]!));
    const list = await createGraphqlNewsRepository(connection, fetchPage).load();
    expect(list.map((article) => article.id)).toEqual(['a', 'b']);
    expect(fetchPage).toHaveBeenCalledTimes(2);
    expect(fetchPage.mock.calls[1]?.[1]).toBe('20');
  });

  it('rejects when the service fails so the screen can show an error', async () => {
    const fetchPage = vi.fn(async () => {
      throw new Error('error_network');
    });
    await expect(createGraphqlNewsRepository(connection, fetchPage).load()).rejects.toThrow('error_network');
  });
});
