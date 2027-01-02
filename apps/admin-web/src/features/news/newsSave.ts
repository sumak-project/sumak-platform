import { createNews, updateNews } from './newsApi';
import { toContentInput, type NewsForm } from './newsForm';

export interface Saved { newsId: string; rowVersion: number }

/**
 * Saves the article: one create for a new one, otherwise one update that replaces the whole content,
 * presenting the version the author loaded (optimistic concurrency).
 */
export async function saveArticle(accessToken: string, form: NewsForm): Promise<Saved> {
  const content = toContentInput(form);
  if (form.newsId === null) {
    const created = await createNews(accessToken, content);
    return { newsId: created.newsId, rowVersion: created.rowVersion };
  }
  const updated = await updateNews(accessToken, form.newsId, form.rowVersion, content);
  return { newsId: updated.newsId, rowVersion: updated.rowVersion };
}
