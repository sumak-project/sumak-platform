import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { ki } from '../../i18n/ki';
import { createInMemoryNewsRepository } from './newsRepository';

describe('in-memory news repository (SCRUM-431)', () => {
  const repository = createInMemoryNewsRepository();

  it('lists the five reference articles, the featured one first', () => {
    const list = repository.list();
    expect(list).toHaveLength(5);
    expect(list[0]?.id).toBe('water');
    expect(new Set(list.map((item) => item.id)).size).toBe(5);
  });

  it('finds an article by id and returns undefined for an unknown id', () => {
    expect(repository.get('water')?.blocks.length).toBeGreaterThan(3);
    expect(repository.get('nope')).toBeUndefined();
  });

  it('has Spanish and Kichwa text for every key of every article', () => {
    for (const item of repository.list()) {
      const keys = [item.tag, item.title, item.excerpt, item.time, item.author, ...item.blocks.map((block) => block.text)];
      for (const key of keys) {
        expect(es[key], key).toBeTruthy();
        expect(ki[key as keyof typeof ki], key).toBeTruthy();
      }
    }
  });

  it('gives every article at least one paragraph', () => {
    for (const item of repository.list()) expect(item.blocks.some((block) => block.kind === 'paragraph')).toBe(true);
  });
});
