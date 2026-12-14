import { describe, expect, it } from 'vitest';
import { DEFAULT_PREFERENCES, parsePreferences } from './parse';

describe('parsePreferences', () => {
  it('returns defaults for nothing, garbage or invalid values', () => {
    expect(parsePreferences(null)).toEqual(DEFAULT_PREFERENCES);
    expect(parsePreferences('not json')).toEqual(DEFAULT_PREFERENCES);
    expect(parsePreferences('{"theme":"neon","language":"fr","textSize":"huge"}')).toEqual(DEFAULT_PREFERENCES);
  });

  it('keeps valid values', () => {
    expect(parsePreferences('{"theme":"dark","language":"ki","textSize":"xl"}')).toEqual({
      theme: 'dark',
      language: 'ki',
      textSize: 'xl',
    });
  });
});
