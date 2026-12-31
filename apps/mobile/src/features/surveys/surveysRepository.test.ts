import { describe, expect, it } from 'vitest';
import { es } from '../../i18n/es';
import { ki } from '../../i18n/ki';
import { createInMemorySurveysRepository } from './surveysRepository';

describe('in-memory surveys repository (mock, SCRUM-432)', () => {
  it('lists three pending, one closed and three completed surveys', () => {
    const repo = createInMemorySurveysRepository();
    expect(repo.list('pending').map((s) => s.id)).toEqual(['festivities', 'garbage', 'park']);
    expect(repo.list('closed')).toHaveLength(1);
    expect(repo.list('completed')).toHaveLength(3);
    expect(repo.activeCount()).toBe(3);
  });

  it('has Spanish and Kichwa text for every survey, question and option', () => {
    const repo = createInMemorySurveysRepository();
    for (const survey of [...repo.list('pending'), ...repo.list('closed'), ...repo.list('completed')]) {
      const keys = [survey.tag, survey.title, ...(survey.description ? [survey.description] : [])];
      for (const q of survey.questions) keys.push(q.text, ...q.options.map((o) => o.label));
      for (const key of keys) {
        expect(es[key], key).toBeTruthy();
        expect(ki[key as keyof typeof ki], key).toBeTruthy();
      }
    }
  });

  it('gives every pending survey questions with at least two options', () => {
    for (const survey of createInMemorySurveysRepository().list('pending')) {
      expect(survey.questions.length).toBeGreaterThan(0);
      for (const q of survey.questions) expect(q.options.length).toBeGreaterThanOrEqual(2);
    }
  });

  it('moves a pending survey to completed once, keeping state in memory', () => {
    const repo = createInMemorySurveysRepository();
    expect(repo.submit('garbage', ['a', 'b'])).toBe(true);
    expect(repo.list('pending').map((s) => s.id)).toEqual(['festivities', 'park']);
    expect(repo.list('completed')).toHaveLength(4);
    expect(repo.activeCount()).toBe(2);
    expect(repo.submit('garbage', ['a', 'b'])).toBe(false);
    expect(repo.submit('nope', [])).toBe(false);
  });

  it('keeps separate state per repository instance', () => {
    createInMemorySurveysRepository().submit('park', ['a']);
    expect(createInMemorySurveysRepository().list('pending')).toHaveLength(3);
  });
});
