import React from 'react';
import { View } from 'react-native';
import { Icon } from '../../components/atoms/Icon';
import { Typography } from '../../components/atoms/Typography';
import { SectionHeading } from '../../components/molecules/SectionHeading';
import { SurveyCard } from '../../components/molecules/SurveyCard';
import { useI18n } from '../../i18n/I18nContext';
import { useTheme } from '../../preferences/PreferencesContext';
import { radius, space } from '../../theme/tokens';
import type { TranslationKey } from '../../i18n/translate';
import { isUrgent, timeLeft, type TimeLeftUnit } from './surveyLogic';

const LEFT_KEYS: Record<TimeLeftUnit, TranslationKey> = { day: 'survey_day_left', days: 'survey_days_left', weeks: 'survey_weeks_left' };
import type { SurveysRepository } from './surveysRepository';

interface SurveysScreenProps {
  repository: SurveysRepository;
  onStart: (surveyId: string) => void;
}

/** Surveys list: pending (urgent in crimson), closed without answer, and already completed. */
export function SurveysScreen({ repository, onStart }: SurveysScreenProps) {
  const { t } = useI18n();
  const { colors } = useTheme();
  const pending = repository.list('pending');
  const closed = repository.list('closed');
  const completed = repository.list('completed');
  return (
    <>
      <View style={{ gap: space[2], paddingVertical: space[2] }}>
        <Typography variant="display" tone="primary" accessibilityRole="header">{t('surveys_title')}</Typography>
        <Typography tone="muted">{t('surveys_subtitle')}</Typography>
      </View>
      <SectionHeading icon="list" title={t('surveys_pending')} />
      {pending.length === 0 && <Typography tone="muted">{t('surveys_pending_empty')}</Typography>}
      {pending.map((survey) => {
        const days = survey.daysLeft ?? 0;
        const left = timeLeft(days);
        return (
          <SurveyCard
            key={survey.id}
            tag={t(survey.tag)}
            status={t(LEFT_KEYS[left.unit], { n: left.count })}
            title={t(survey.title)}
            description={survey.description ? t(survey.description) : undefined}
            actionLabel={t('survey_do_now')}
            urgent={isUrgent(days)}
            onAction={() => onStart(survey.id)}
          />
        );
      })}
      {closed.length > 0 && <SectionHeading icon="close" title={t('surveys_closed')} tone="muted" />}
      {closed.map((survey) => (
        <SurveyCard
          key={survey.id}
          closed
          tag={t(survey.tag)}
          status={t('survey_finished')}
          title={t(survey.title)}
          description={survey.description ? t(survey.description) : undefined}
          actionLabel={t('survey_closed_bar')}
        />
      ))}
      <SectionHeading icon="checkAll" title={t('surveys_done')} tone="positive" />
      {completed.map((survey) => (
        <View
          key={survey.id}
          accessible
          accessibilityLabel={`${t(survey.title)}. ${t('survey_completed')}`}
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: space[3],
            padding: space[3],
            backgroundColor: colors.surface,
            borderColor: colors.border,
            borderWidth: 1,
            borderRadius: radius.xl,
          }}
        >
          <Icon name="check" color={colors.textMuted} />
          <View style={{ flex: 1 }}>
            <Typography style={{ fontWeight: '600' }}>{t(survey.title)}</Typography>
            <Typography variant="caption" tone="muted">{t('survey_completed')}</Typography>
          </View>
        </View>
      ))}
    </>
  );
}
