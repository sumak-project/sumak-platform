import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { ki } from '../../i18n/ki';
import { MOCK_NEWS } from './newsMock';

describe('mock news (SCRUM-429)', () => {
  it('has three cards with Spanish and Kichwa text', () => {
    expect(MOCK_NEWS).toHaveLength(3);
    for (const item of MOCK_NEWS) {
      for (const key of [item.tag, item.title, item.excerpt, item.time]) {
        expect(es[key]).toBeTruthy();
        expect(ki[key as keyof typeof ki]).toBeTruthy();
      }
    }
  });
});
