import { describe, expect, it } from 'vitest';
import { translate } from '../../i18n';
import type { NewsArticle } from './newsApi';
import { emptyBlock, emptyForm, errorFor, fromArticle, toContentInput, validate } from './newsForm';

const t = (key: Parameters<typeof translate>[1], params?: Parameters<typeof translate>[2]) => translate('es', key, params);

const article: NewsArticle = {
  newsId: 'n1', status: 'DRAFT', publishedAt: null, updatedAt: '2027-01-01T00:00:00Z', rowVersion: 3,
  content: {
    tag: { es: 'SALUD', ki: null }, icon: 'pulse',
    title: { es: 'Titulo', ki: 'Sutik' }, excerpt: { es: 'Resumen', ki: null }, author: { es: 'Comunicacion', ki: null },
    blocks: [{ kind: 'PARAGRAPH', text: { es: 'Hola', ki: null } }, { kind: 'QUOTE', text: { es: 'Cita', ki: 'Ki' } }],
  },
};

const valid = () => {
  const form = fromArticle(article);
  return form;
};

describe('newsForm', () => {
  it('maps an article to the form and back keeping order, blanks as null', () => {
    const form = fromArticle(article);
    expect(form.rowVersion).toBe(3);
    expect(form.title).toEqual({ es: 'Titulo', ki: 'Sutik' });
    expect(form.tag).toEqual({ es: 'SALUD', ki: '' });
    const input = toContentInput(form);
    expect(input.tag).toEqual({ es: 'SALUD', ki: null });
    expect(input.blocks.map((b) => b.kind)).toEqual(['PARAGRAPH', 'QUOTE']);
    expect(input.blocks[1].text).toEqual({ es: 'Cita', ki: 'Ki' });
  });

  it('accepts a complete draft', () => {
    expect(validate(valid(), t, false)).toEqual([]);
  });

  it('requires Spanish text for tag, title, excerpt and author', () => {
    const errors = validate(emptyForm(), t, false);
    for (const path of ['tag', 'title', 'excerpt', 'author']) expect(errorFor(errors, path), path).toBeTruthy();
  });

  it('requires at least one block only to publish', () => {
    const form = { ...valid(), blocks: [] };
    expect(validate(form, t, false)).toEqual([]);
    expect(errorFor(validate(form, t, true), 'blocks')).toBeTruthy();
  });

  it('flags an empty block and limits lengths and block count', () => {
    const form = valid();
    form.blocks = [emptyBlock()];
    expect(errorFor(validate(form, t, false), 'block-0')).toBeTruthy();
    form.blocks = [];
    form.title.es = 'x'.repeat(221);
    expect(errorFor(validate(form, t, false), 'title')).toMatch(/220/);
    form.title.es = 'ok';
    form.blocks = Array.from({ length: 61 }, () => ({ kind: 'PARAGRAPH' as const, text: { es: 'a', ki: '' } }));
    expect(errorFor(validate(form, t, false), 'blocks')).toMatch(/60/);
  });
});
