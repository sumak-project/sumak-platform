import type { Translator } from '../../i18n';
import type { Bilingual } from '../../ui/molecules/BilingualField';
import type { FormError } from '../../ui/organisms/FormErrorSummary';
import type { BlockKind, ContentInput, LocalizedText, NewsArticle } from './newsApi';

/** Icons the citizen app can draw; the admin picks one per article. */
export const NEWS_ICONS = ['drop', 'leaf', 'pulse', 'book', 'basket', 'car', 'shield', 'megaphone', 'chart', 'calendar', 'people', 'news'] as const;
export const BLOCK_KINDS: BlockKind[] = ['PARAGRAPH', 'QUOTE', 'HEADING', 'BULLET'];

export const MAX_TAG = 60;
export const MAX_TITLE = 220;
export const MAX_EXCERPT = 500;
export const MAX_AUTHOR = 120;
export const MAX_BLOCK_TEXT = 4000;
export const MAX_BLOCKS = 60;

export interface BlockForm { kind: BlockKind; text: Bilingual }

export interface NewsForm {
  /** Null while the article has not been saved yet. */
  newsId: string | null;
  rowVersion: number;
  tag: Bilingual;
  icon: string;
  title: Bilingual;
  excerpt: Bilingual;
  author: Bilingual;
  blocks: BlockForm[];
}

const blank = (): Bilingual => ({ es: '', ki: '' });

export const emptyBlock = (): BlockForm => ({ kind: 'PARAGRAPH', text: blank() });

export const emptyForm = (): NewsForm => ({
  newsId: null, rowVersion: 0, tag: blank(), icon: NEWS_ICONS[0], title: blank(), excerpt: blank(), author: blank(), blocks: [],
});

const toForm = (text: LocalizedText): Bilingual => ({ es: text.es, ki: text.ki ?? '' });

export function fromArticle(article: NewsArticle): NewsForm {
  const { content } = article;
  return {
    newsId: article.newsId,
    rowVersion: article.rowVersion,
    tag: toForm(content.tag),
    icon: content.icon,
    title: toForm(content.title),
    excerpt: toForm(content.excerpt),
    author: toForm(content.author),
    blocks: content.blocks.map((block) => ({ kind: block.kind, text: toForm(block.text) })),
  };
}

const localized = (value: Bilingual) => ({ es: value.es.trim(), ki: value.ki.trim() === '' ? null : value.ki.trim() });

export const toContentInput = (form: NewsForm): ContentInput => ({
  tag: localized(form.tag),
  icon: form.icon,
  title: localized(form.title),
  excerpt: localized(form.excerpt),
  author: localized(form.author),
  blocks: form.blocks.map((block) => ({ kind: block.kind, text: localized(block.text) })),
});

export const fieldId = (path: string) => `nw-${path}`;

/**
 * Every rule is explained in plain language next to the field (Nielsen: error prevention and recovery).
 * A draft may be saved without blocks; publishing needs at least one, which the backend also enforces.
 */
export function validate(form: NewsForm, t: Translator, forPublish: boolean): FormError[] {
  const errors: FormError[] = [];
  const add = (path: string, message: string) => errors.push({ fieldId: fieldId(path), message });
  const long = (value: Bilingual, max: number) => value.es.trim().length > max || value.ki.trim().length > max;
  const text = (path: string, value: Bilingual, max: number, field: Parameters<Translator>[0]) => {
    if (!value.es.trim()) add(path, t('news_err_required', { field: t(field) }));
    else if (long(value, max)) add(path, t('news_err_too_long', { max }));
  };
  text('tag', form.tag, MAX_TAG, 'news_err_tag');
  text('title', form.title, MAX_TITLE, 'news_err_title');
  text('excerpt', form.excerpt, MAX_EXCERPT, 'news_err_excerpt');
  text('author', form.author, MAX_AUTHOR, 'news_err_author');
  if (form.blocks.length > MAX_BLOCKS) add('blocks', t('news_err_blocks_max', { max: MAX_BLOCKS }));
  else if (forPublish && form.blocks.length === 0) add('blocks', t('news_err_blocks_required'));
  form.blocks.forEach((block, i) => {
    if (!block.text.es.trim()) add(`block-${i}`, t('news_err_block_text', { n: i + 1 }));
    else if (long(block.text, MAX_BLOCK_TEXT)) add(`block-${i}`, t('news_err_too_long', { max: MAX_BLOCK_TEXT }));
  });
  return errors;
}

/** Message of the first error on a field path, for inline display. */
export const errorFor = (errors: FormError[], path: string): string | undefined =>
  errors.find((error) => error.fieldId === fieldId(path))?.message;
