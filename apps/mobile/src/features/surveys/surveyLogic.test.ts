import { describe, expect, it } from 'vitest';
import { canAdvance, initialSurveyState, isLastQuestion, isUrgent, surveyReducer, timeLeft } from './surveyLogic';

describe('survey answering logic (SCRUM-432)', () => {
  it('starts on the first question without answers', () => {
    expect(initialSurveyState(2)).toEqual({ index: 0, answers: [null, null] });
  });

  it('starts a fresh state for a survey with the given question count', () => {
    const used = surveyReducer(initialSurveyState(1), { type: 'select', optionId: 'a' });
    expect(surveyReducer(used, { type: 'start', questionCount: 3 })).toEqual({ index: 0, answers: [null, null, null] });
  });

  it('selects an option for the current question and can change it', () => {
    let state = surveyReducer(initialSurveyState(2), { type: 'select', optionId: 'a' });
    expect(state.answers).toEqual(['a', null]);
    state = surveyReducer(state, { type: 'select', optionId: 'b' });
    expect(state.answers).toEqual(['b', null]);
  });

  it('only advances once the current question is answered', () => {
    const empty = initialSurveyState(2);
    expect(canAdvance(empty)).toBe(false);
    expect(surveyReducer(empty, { type: 'next' })).toBe(empty);
    const answered = surveyReducer(empty, { type: 'select', optionId: 'a' });
    expect(canAdvance(answered)).toBe(true);
    expect(surveyReducer(answered, { type: 'next' }).index).toBe(1);
  });

  it('never moves past the last question or before the first', () => {
    let state = surveyReducer(initialSurveyState(1), { type: 'select', optionId: 'a' });
    expect(isLastQuestion(state)).toBe(true);
    expect(surveyReducer(state, { type: 'next' })).toBe(state);
    expect(surveyReducer(state, { type: 'prev' })).toBe(state);
    state = surveyReducer(initialSurveyState(2), { type: 'select', optionId: 'a' });
    state = surveyReducer(state, { type: 'next' });
    expect(surveyReducer(state, { type: 'prev' }).index).toBe(0);
  });

  it('formats the time left in days or weeks', () => {
    expect(timeLeft(1)).toEqual({ unit: 'day', count: 1 });
    expect(timeLeft(3)).toEqual({ unit: 'days', count: 3 });
    expect(timeLeft(14)).toEqual({ unit: 'weeks', count: 2 });
  });

  it('flags three days or fewer as urgent', () => {
    expect(isUrgent(3)).toBe(true);
    expect(isUrgent(5)).toBe(false);
  });
});
