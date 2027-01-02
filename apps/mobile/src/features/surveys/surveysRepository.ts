import { log } from '../../api/log';
import type { TranslationKey } from '../../i18n/translate';

export type SurveyStatus = 'pending' | 'closed' | 'completed';

export interface SurveyOption {
  readonly id: string;
  readonly label: TranslationKey;
}

export interface SurveyQuestion {
  readonly text: TranslationKey;
  readonly options: ReadonlyArray<SurveyOption>;
}

export interface Survey {
  readonly id: string;
  readonly tag: TranslationKey;
  readonly title: TranslationKey;
  readonly description?: TranslationKey;
  /** Only pending surveys have days left. */
  readonly daysLeft?: number;
  readonly questions: ReadonlyArray<SurveyQuestion>;
}

/**
 * Port for citizen surveys. Only the in-memory mock below exists until the survey service does; a real
 * adapter replaces it without touching the screens. Synthetic content, no network call.
 */
export interface SurveysRepository {
  list(status: SurveyStatus): ReadonlyArray<Survey>;
  get(id: string): Survey | undefined;
  /** Number of pending surveys (the "2 Activas" chip). */
  activeCount(): number;
  /** Records the answers of a pending survey; false when it is unknown, not pending or incomplete. */
  submit(id: string, answers: ReadonlyArray<string | null>): boolean;
}

const options = (...labels: TranslationKey[]): SurveyOption[] => labels.map((label, i) => ({ id: String.fromCharCode(97 + i), label }));

const importance: SurveyQuestion = {
  text: 'survey_q_importance',
  options: options('survey_opt_high', 'survey_opt_medium', 'survey_opt_low'),
};

const PENDING: ReadonlyArray<Survey> = [
  {
    id: 'festivities', tag: 'survey_tag_urgent', title: 'survey_1_title', description: 'survey_1_desc', daysLeft: 3,
    questions: [{ text: 'survey_1_q1', options: options('survey_1_o1', 'survey_1_o2', 'survey_1_o3') }, importance],
  },
  {
    id: 'garbage', tag: 'survey_tag_services', title: 'survey_2_title', description: 'survey_2_desc', daysLeft: 5,
    questions: [{ text: 'survey_2_q1', options: options('survey_2_o1', 'survey_2_o2', 'survey_2_o3') }, importance],
  },
  {
    id: 'park', tag: 'survey_tag_infra', title: 'survey_3_title', description: 'survey_3_desc', daysLeft: 14,
    questions: [{ text: 'survey_3_q1', options: options('survey_3_o1', 'survey_3_o2', 'survey_3_o3') }, importance],
  },
];

const CLOSED: ReadonlyArray<Survey> = [
  { id: 'trails', tag: 'survey_tag_tourism', title: 'survey_4_title', description: 'survey_4_desc', questions: [] },
];

const COMPLETED: ReadonlyArray<Survey> = [
  { id: 'paving', tag: 'survey_tag_infra', title: 'survey_5_title', questions: [] },
  { id: 'water', tag: 'survey_tag_services', title: 'survey_6_title', questions: [] },
  { id: 'clinic', tag: 'survey_tag_services', title: 'survey_7_title', questions: [] },
];

/** Mock adapter: synthetic surveys; answered ones move to completed, kept in memory only. */
export function createInMemorySurveysRepository(): SurveysRepository {
  const answered: Survey[] = [];
  const pending = () => PENDING.filter((s) => !answered.some((a) => a.id === s.id));
  return {
    list(status) {
      if (status === 'pending') return pending();
      if (status === 'closed') return CLOSED;
      return [...answered, ...COMPLETED];
    },
    get: (id) => [...PENDING, ...CLOSED, ...COMPLETED].find((s) => s.id === id),
    activeCount: () => pending().length,
    submit(id, answers) {
      const survey = pending().find((s) => s.id === id);
      if (!survey) {
        log('WARN', { operation: 'survey_submit', error_code: 'not_pending', message: 'Mock survey is unknown or already answered' });
        return false;
      }
      if (answers.length !== survey.questions.length || answers.some((a) => a == null)) {
        log('WARN', { operation: 'survey_submit', error_code: 'incomplete', message: 'Mock survey answers are incomplete' });
        return false;
      }
      answered.unshift(survey);
      log('INFO', { operation: 'survey_submit', message: 'Mock survey answered, kept in memory only' });
      return true;
    },
  };
}
