/** Pure survey-answering logic: one question at a time, an answer is required before moving on. */

export interface SurveyState {
  readonly index: number;
  /** Chosen option id per question, null while unanswered. */
  readonly answers: ReadonlyArray<string | null>;
}

export type SurveyEvent = { type: 'start'; questionCount: number } | { type: 'select'; optionId: string } | { type: 'next' } | { type: 'prev' };

export const initialSurveyState = (questionCount: number): SurveyState => ({
  index: 0,
  answers: Array.from({ length: questionCount }, () => null),
});

export const canAdvance = (state: SurveyState): boolean => state.answers[state.index] != null;

export const isLastQuestion = (state: SurveyState): boolean => state.index >= state.answers.length - 1;

/** Invalid transitions return the same state object, so callers can detect a no-op by identity. */
export function surveyReducer(state: SurveyState, event: SurveyEvent): SurveyState {
  switch (event.type) {
    case 'start':
      return initialSurveyState(event.questionCount);
    case 'select':
      return { ...state, answers: state.answers.map((answer, i) => (i === state.index ? event.optionId : answer)) };
    case 'next':
      return canAdvance(state) && !isLastQuestion(state) ? { ...state, index: state.index + 1 } : state;
    case 'prev':
      return state.index > 0 ? { ...state, index: state.index - 1 } : state;
  }
}

export type TimeLeftUnit = 'day' | 'days' | 'weeks';

/** Two weeks or more are shown in weeks (2 semanas), less in days (3 días). */
export function timeLeft(days: number): { unit: TimeLeftUnit; count: number } {
  if (days >= 14) return { unit: 'weeks', count: Math.round(days / 7) };
  return { unit: days === 1 ? 'day' : 'days', count: days };
}

/** Surveys closing within three days use the alert colour. */
export const isUrgent = (days: number): boolean => days <= 3;
