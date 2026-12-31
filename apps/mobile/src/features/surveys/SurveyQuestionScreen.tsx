import React from 'react';
import { Typography } from '../../components/atoms/Typography';
import { Button } from '../../components/atoms/Button';
import { OptionRadio } from '../../components/molecules/OptionRadio';
import { useI18n } from '../../i18n/I18nContext';
import type { SurveyState } from './surveyLogic';
import type { Survey } from './surveysRepository';

interface SurveyQuestionScreenProps {
  survey: Survey;
  state: SurveyState;
  onSelect: (optionId: string) => void;
  onPrevious: () => void;
}

/** One question at a time; the Next/Submit bar lives in the layout footer. */
export function SurveyQuestionScreen({ survey, state, onSelect, onPrevious }: SurveyQuestionScreenProps) {
  const { t } = useI18n();
  const question = survey.questions[state.index];
  if (!question) return null;
  const chosen = state.answers[state.index];
  return (
    <>
      <Typography variant="display" tone="primary" accessibilityRole="header">{t(survey.title)}</Typography>
      <Typography variant="caption" tone="muted">{t('survey_progress', { n: state.index + 1, total: survey.questions.length })}</Typography>
      <Typography variant="heading">{t(question.text)}</Typography>
      {question.options.map((option) => (
        <OptionRadio key={option.id} label={t(option.label)} selected={chosen === option.id} onPress={() => onSelect(option.id)} />
      ))}
      {state.index > 0 && <Button title={t('survey_back')} variant="link" onPress={onPrevious} />}
    </>
  );
}
